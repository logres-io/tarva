package io.belac.larajava.processor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

/// Reads an `@Input` record into an [InputSpec], reporting each problem as a compile error on
/// the offending component (or on the record when no component is to blame).
///
/// A record passed to `Validate.input` must implement `FormRequest`; javac checks that at the
/// call. A record used only nested in another input may be a plain record, so the processor
/// accepts both; it only refuses a record that declares `rules()` or `authorize()` without
/// implementing `FormRequest`, which is always a mistake.
final class InputReader {

  private static final String SUPPORTED_TYPES = "use String, long, int, double, boolean, their "
      + "boxes, BigDecimal, Instant, LocalDate, UUID, an enum, an @Input record, a List of "
      + "these, or a Sometimes of any of them";

  private final Elements elements;
  private final Types types;
  private final Messager messager;
  private boolean failed;

  InputReader(ProcessingEnvironment env) {
    this.elements = env.getElementUtils();
    this.types = env.getTypeUtils();
    this.messager = env.getMessager();
  }

  /// The checked input, or null when an error was reported.
  InputSpec read(Element element) {
    failed = false;
    boolean hasInput = Mirrors.has(element, Names.INPUT);
    boolean hasQuery = Mirrors.has(element, Names.QUERY_INPUT);
    String annName = hasQuery && !hasInput ? "@QueryInput" : "@Input";
    if (element.getKind() != ElementKind.RECORD) {
      error(element, annName + " goes on a record: declare " + element.getSimpleName()
          + " as a record");
      return null;
    }
    TypeElement type = (TypeElement) element;
    String simpleName = type.getSimpleName().toString();
    if (hasInput && hasQuery) {
      error(type, simpleName + " cannot have both @Input and @QueryInput: choose one");
    }
    if (type.getNestingKind() != NestingKind.TOP_LEVEL) {
      error(type, annName + " record " + simpleName + " must be top-level: move it to its own file");
    }
    if (!type.getTypeParameters().isEmpty()) {
      error(type, annName + " record " + simpleName
          + " cannot be generic: remove its type parameters");
    }
    boolean queryInput = hasQuery && !hasInput;
    if (!queryInput) {
      checkFormRequest(type);
    }
    TypeElement fillsModel = null;
    Set<String> modelColumns = null;
    if (hasInput) {
      AnnotationMirror inputMirror = Mirrors.find(type, Names.INPUT);
      TypeMirror fillsMirror = inputMirror == null ? null
          : Mirrors.type(elements, inputMirror, "fills");
      if (fillsMirror != null && fillsMirror.getKind() != TypeKind.VOID) {
        if (fillsMirror.getKind() != TypeKind.DECLARED
            || !Mirrors.has(((DeclaredType) fillsMirror).asElement(), Names.MODEL)) {
          error(type, "fills = " + typeName(fillsMirror)
              + " is not a @Model record: annotate it with @Model");
        } else {
          fillsModel = (TypeElement) ((DeclaredType) fillsMirror).asElement();
          modelColumns = modelColumnsOf(fillsModel);
        }
      }
    }
    List<InputFieldSpec> fields = new ArrayList<>();
    Map<String, String> fieldOwners = new HashMap<>();
    Map<String, String> constantOwners = new HashMap<>();
    for (RecordComponentElement c : type.getRecordComponents()) {
      InputFieldSpec spec = field(c, queryInput, fillsModel, modelColumns);
      if (spec == null) {
        continue;
      }
      fields.add(spec);
      String owner = fieldOwners.putIfAbsent(spec.field, spec.name);
      if (owner != null) {
        error(c, "field '" + spec.field + "' is already bound by '" + owner
            + "': give one of them another @Field");
      } else if (spec.constant.equals("META")) {
        error(c, "field '" + spec.field + "' would be the constant META, which the generated "
            + "class cannot have: rename it with @Field");
      } else {
        String clash = constantOwners.putIfAbsent(spec.constant, spec.field);
        if (clash != null) {
          error(c, "fields '" + clash + "' and '" + spec.field + "' both make the constant "
              + spec.constant + ": rename one with @Field");
        }
      }
    }
    return failed ? null : new InputSpec(type, packageOf(type), fields, queryInput, fillsModel);
  }

  /// A record that declares `rules()` or `authorize()` means to be a form request.
  private void checkFormRequest(TypeElement type) {
    TypeElement formRequest = elements.getTypeElement(Names.FORM_REQUEST);
    if (formRequest != null
        && types.isAssignable(types.erasure(type.asType()), types.erasure(formRequest.asType()))) {
      return;
    }
    for (Element member : type.getEnclosedElements()) {
      if (member.getKind() == ElementKind.METHOD
          && ((ExecutableElement) member).getParameters().isEmpty()
          && (member.getSimpleName().contentEquals("rules")
              || member.getSimpleName().contentEquals("authorize"))) {
        error(member, type.getSimpleName() + " declares " + member.getSimpleName()
            + "() but does not implement FormRequest: add `implements FormRequest`");
        return;
      }
    }
  }

  private InputFieldSpec field(
      RecordComponentElement c,
      boolean queryInput,
      TypeElement fillsModel,
      Set<String> modelColumns) {
    String name = c.getSimpleName().toString();
    AnnotationMirror fieldAnnotation = Mirrors.find(c, Names.FIELD);
    String field = fieldAnnotation != null
        ? Mirrors.string(elements, fieldAnnotation, "value")
        : Inflector.snake(name);
    if (!isFieldName(field)) {
      error(c, "'" + field + "' is not a valid field name: leave out dots, brackets, * and spaces");
      return null;
    }
    TypeMirror type = c.asType();
    boolean nullable = isNullable(c);
    boolean sometimes = false;
    boolean list = false;
    if (isType(type, Names.SOMETIMES)) {
      if (queryInput) {
        error(c, "'" + name + "' cannot use Sometimes in @QueryInput: use @Nullable or @Default");
        return null;
      }
      if (nullable) {
        error(c, "'" + name + "' is a Sometimes, which is never null: drop @Nullable "
            + "(write Sometimes<@Nullable T> to allow a null value)");
        return null;
      }
      type = typeArgument(type);
      if (type == null) {
        return unsupported(c);
      }
      sometimes = true;
      nullable = Mirrors.has(type, Names.NULLABLE);
    }
    if (isType(type, Names.LIST)) {
      type = typeArgument(type);
      if (type == null) {
        return unsupported(c);
      }
      if (Mirrors.has(type, Names.NULLABLE)) {
        error(c, "the items of '" + name + "' cannot be null: drop @Nullable from the item type");
        return null;
      }
      list = true;
    }
    if (isType(type, Names.SOMETIMES) || isType(type, Names.LIST)) {
      return unsupported(c);
    }
    boolean primitive = type.getKind().isPrimitive();
    InputKind kind = kindOf(type);
    if (kind == null) {
      if (type.getKind() == TypeKind.DECLARED
          && ((DeclaredType) type).asElement().getKind() == ElementKind.RECORD) {
        error(c, typeName(type) + " is not an @Input record: annotate it with @Input");
        return null;
      }
      return unsupported(c);
    }
    if (queryInput && kind == InputKind.INPUT) {
      error(c, "'" + name + "' cannot be a nested @Input in @QueryInput");
      return null;
    }
    if (primitive && nullable) {
      error(c, "'" + name + "' cannot be @Nullable because " + typeName(type)
          + " is primitive: use " + kind.boxed.substring("java.lang.".length()));
      return null;
    }
    TypeElement element = kind == InputKind.ENUM || kind == InputKind.INPUT
        ? (TypeElement) ((DeclaredType) type).asElement()
        : null;
    String firstConstant = null;
    if (kind == InputKind.ENUM) {
      firstConstant = firstConstant(element);
      if (firstConstant == null) {
        error(c, "enum " + element.getSimpleName() + " has no constants, so '" + name
            + "' cannot be bound");
        return null;
      }
    }
    List<String> transforms = readTransforms(c, kind);
    String fillColumn = readFillColumn(c, name, field, fillsModel, modelColumns);
    String defaultValue = readDefault(c, queryInput, kind, list, element);
    return new InputFieldSpec(
        name, field, kind, list, sometimes, nullable, primitive, element, firstConstant,
        transforms, fillColumn, defaultValue);
  }

  private List<String> readTransforms(RecordComponentElement c, InputKind kind) {
    AnnotationMirror mirror = Mirrors.find(c, Names.TRANSFORM);
    if (mirror == null) {
      return List.of();
    }
    if (kind != InputKind.STRING) {
      error(c, "@Transform applies to String fields only, not '" + c.getSimpleName() + "'");
      return List.of();
    }
    return Mirrors.enumNames(elements, mirror, "value");
  }

  private String readFillColumn(
      RecordComponentElement c,
      String name,
      String field,
      TypeElement fillsModel,
      Set<String> modelColumns) {
    AnnotationMirror fillMirror = Mirrors.find(c, Names.FILL);
    if (fillsModel == null) {
      if (fillMirror != null) {
        error(c, "@Fill requires @Input(fills = Model.class) on the record");
      }
      return null;
    }
    boolean skip = fillMirror != null && Mirrors.bool(elements, fillMirror, "skip");
    if (skip) {
      return null;
    }
    String explicit = fillMirror == null ? "" : Mirrors.string(elements, fillMirror, "column");
    String col = explicit.isEmpty() ? field : explicit;
    if (modelColumns != null && !modelColumns.contains(col)) {
      error(c, "'" + name + "' maps to column '" + col + "', which is not a column of "
          + fillsModel.getSimpleName()
          + ": map it with @Fill(column = \"...\") or exclude it with @Fill(skip = true)");
      return null;
    }
    return col;
  }

  private String readDefault(
      RecordComponentElement c,
      boolean queryInput,
      InputKind kind,
      boolean list,
      TypeElement enumElement) {
    AnnotationMirror defMirror = Mirrors.find(c, Names.DEFAULT);
    if (defMirror == null) {
      return null;
    }
    if (!queryInput) {
      error(c, "@Default is only supported on @QueryInput records");
      return null;
    }
    if (list) {
      error(c, "@Default is not needed on List components in @QueryInput (lists default to empty)");
      return null;
    }
    String raw = Mirrors.string(elements, defMirror, "value");
    try {
      switch (kind) {
        case STRING -> {
          return raw;
        }
        case INT -> {
          Integer.parseInt(raw);
          return raw;
        }
        case LONG -> {
          Long.parseLong(raw);
          return raw;
        }
        case DOUBLE -> {
          Double.parseDouble(raw);
          return raw;
        }
        case BOOLEAN -> {
          if (!raw.equalsIgnoreCase("true") && !raw.equalsIgnoreCase("false")) {
            error(c, "@Default(\"" + raw + "\") is not a boolean: use \"true\" or \"false\"");
            return null;
          }
          return raw.toLowerCase(Locale.ROOT);
        }
        case DECIMAL -> {
          new BigDecimal(raw);
          return raw;
        }
        case INSTANT -> {
          Instant.parse(raw);
          return raw;
        }
        case LOCAL_DATE -> {
          LocalDate.parse(raw);
          return raw;
        }
        case UUID -> {
          UUID.fromString(raw);
          return raw;
        }
        case ENUM -> {
          String matched = matchEnumConstant(enumElement, raw);
          if (matched == null) {
            error(c, "@Default(\"" + raw + "\") is not a constant of "
                + enumElement.getSimpleName());
            return null;
          }
          return matched;
        }
        default -> {
          error(c, "@Default is not supported for this type");
          return null;
        }
      }
    } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
      error(c, "@Default(\"" + raw + "\") is not a valid " + kind.name().toLowerCase(Locale.ROOT));
      return null;
    }
  }

  private static String matchEnumConstant(TypeElement enumType, String raw) {
    for (Element e : enumType.getEnclosedElements()) {
      if (e.getKind() == ElementKind.ENUM_CONSTANT && e.getSimpleName().contentEquals(raw)) {
        return e.getSimpleName().toString();
      }
    }
    for (Element e : enumType.getEnclosedElements()) {
      if (e.getKind() == ElementKind.ENUM_CONSTANT
          && e.getSimpleName().toString().equalsIgnoreCase(raw)) {
        return e.getSimpleName().toString();
      }
    }
    return null;
  }

  private Set<String> modelColumnsOf(TypeElement modelType) {
    Set<String> cols = new HashSet<>();
    for (RecordComponentElement c : modelType.getRecordComponents()) {
      if (Mirrors.has(c, Names.COUNT)
          || Mirrors.has(c, Names.BELONGS_TO)
          || Mirrors.has(c, Names.HAS_ONE)
          || Mirrors.has(c, Names.HAS_MANY)
          || Mirrors.has(c, Names.BELONGS_TO_MANY)) {
        continue;
      }
      AnnotationMirror colAnn = Mirrors.find(c, Names.COLUMN);
      String col = colAnn != null
          ? Mirrors.string(elements, colAnn, "value")
          : Inflector.snake(c.getSimpleName().toString());
      cols.add(col);
    }
    return cols;
  }

  private InputFieldSpec unsupported(RecordComponentElement c) {
    error(c, "unsupported input type " + typeName(c.asType()) + " for '" + c.getSimpleName()
        + "': " + SUPPORTED_TYPES);
    return null;
  }

  private static InputKind kindOf(TypeMirror type) {
    switch (type.getKind()) {
      case LONG:
        return InputKind.LONG;
      case INT:
        return InputKind.INT;
      case DOUBLE:
        return InputKind.DOUBLE;
      case BOOLEAN:
        return InputKind.BOOLEAN;
      case DECLARED:
        Element element = ((DeclaredType) type).asElement();
        if (element.getKind() == ElementKind.ENUM) {
          return InputKind.ENUM;
        }
        if (element.getKind() == ElementKind.RECORD && Mirrors.has(element, Names.INPUT)) {
          return InputKind.INPUT;
        }
        String name = ((TypeElement) element).getQualifiedName().toString();
        for (InputKind k : InputKind.values()) {
          if (name.equals(k.boxed)) {
            return k;
          }
        }
        return null;
      default:
        return null;
    }
  }

  private static String firstConstant(TypeElement enumType) {
    for (Element e : enumType.getEnclosedElements()) {
      if (e.getKind() == ElementKind.ENUM_CONSTANT) {
        return e.getSimpleName().toString();
      }
    }
    return null;
  }

  /// The one type argument of a declared type, or null when it is raw.
  private static TypeMirror typeArgument(TypeMirror type) {
    List<? extends TypeMirror> args = ((DeclaredType) type).getTypeArguments();
    return args.size() == 1 && args.get(0).getKind() == TypeKind.DECLARED ? args.get(0) : null;
  }

  private static boolean isType(TypeMirror type, String qualifiedName) {
    return type.getKind() == TypeKind.DECLARED
        && ((TypeElement) ((DeclaredType) type).asElement())
            .getQualifiedName().contentEquals(qualifiedName);
  }

  /// A type as written, without annotations or packages: `int`, `List<Object>`.
  private static String typeName(TypeMirror type) {
    if (type.getKind() == TypeKind.DECLARED) {
      DeclaredType declared = (DeclaredType) type;
      StringBuilder sb = new StringBuilder(declared.asElement().getSimpleName());
      List<? extends TypeMirror> args = declared.getTypeArguments();
      if (!args.isEmpty()) {
        sb.append('<');
        for (int i = 0; i < args.size(); i++) {
          sb.append(i > 0 ? ", " : "").append(typeName(args.get(i)));
        }
        sb.append('>');
      }
      return sb.toString();
    }
    if (type.getKind().isPrimitive()) {
      return type.getKind().name().toLowerCase(Locale.ROOT);
    }
    if (type.getKind() == TypeKind.ARRAY) {
      return typeName(((ArrayType) type).getComponentType()) + "[]";
    }
    return type.toString();
  }

  /// jspecify's `@Nullable` on the component's type, or (as a fallback) on the component.
  private static boolean isNullable(RecordComponentElement c) {
    return Mirrors.has(c.asType(), Names.NULLABLE)
        || Mirrors.has(c, Names.NULLABLE)
        || (c.getAccessor() != null && Mirrors.has(c.getAccessor().getReturnType(), Names.NULLABLE));
  }

  /// Not empty, and free of the characters that mark paths: `.`, `[`, `]`, `*` and spaces.
  private static boolean isFieldName(String name) {
    if (name.isEmpty()) {
      return false;
    }
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (c == '.' || c == '[' || c == ']' || c == '*' || Character.isWhitespace(c)) {
        return false;
      }
    }
    return true;
  }

  private String packageOf(TypeElement type) {
    PackageElement p = elements.getPackageOf(type);
    return p.isUnnamed() ? "" : p.getQualifiedName().toString();
  }

  private void error(Element element, String message) {
    failed = true;
    messager.printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
