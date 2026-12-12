package io.belac.larajava.processor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.TypeElement;

/// Writes the source of an input's generated class `<Name>_`: its field-name constants, its
/// field types, and its binder as straight-line calls a debugger can step through.
final class InputWriter {

  private static final int WIDTH = 100;

  private final InputSpec input;
  private final Imports imports;
  private final StringBuilder out = new StringBuilder(4096);
  private final String self;
  private final String metaName;
  /// The static converter field of each enum, by its qualified name.
  private final Map<String, String> enumConverters = new HashMap<>();
  /// The static list converter field of each `Sometimes<List<…>>`, by component name.
  private final Map<String, String> listConverters = new HashMap<>();
  private final Set<String> converterNames = new HashSet<>();

  private InputWriter(InputSpec input) {
    this.input = input;
    this.imports = new Imports(input.packageName);
    this.self = imports.use(input.type);
    this.metaName = imports.use(qualified(input, className(input)));
  }

  /// The generated class's simple name for an input.
  static String className(InputSpec input) {
    return input.simpleName + "_";
  }

  /// A generated class's qualified name.
  static String qualified(InputSpec input, String simpleName) {
    return input.packageName.isEmpty() ? simpleName : input.packageName + "." + simpleName;
  }

  /// The complete source file of `<Name>_`.
  static String write(InputSpec input) {
    return new InputWriter(input).source();
  }

  private String source() {
    for (InputFieldSpec f : input.fields) {
      if (f.type != null) {
        imports.use(f.type);
      }
    }
    String inputMeta = imports.use(Names.INPUT_META);
    String inputData = imports.use(Names.INPUT_DATA);
    String inputField = imports.use(Names.INPUT_FIELD);
    String errors = imports.use(Names.VALIDATION_ERRORS);
    String list = imports.use(Names.LIST);
    String nullMarked = imports.use(Names.NULL_MARKED);
    String nullable = imports.use(Names.NULLABLE);

    line("/// The input metadata of [" + self + "]: its field names, their types and its binder.");
    line("@" + nullMarked);
    line("public final class " + metaName + " implements " + inputMeta + "<" + self + "> {");
    line("");
    for (InputFieldSpec f : input.fields) {
      line("  public static final String " + f.constant + " = \"" + f.field + "\";");
    }
    if (!input.fields.isEmpty()) {
      line("");
    }
    boolean converters = false;
    for (InputFieldSpec f : input.fields) {
      if (f.kind == InputKind.ENUM && !enumConverters.containsKey(qualifiedName(f.type))) {
        String type = imports.use(f.type);
        String name = converterName(decapitalize(f.type.getSimpleName().toString()));
        enumConverters.put(qualifiedName(f.type), name);
        declaration("  private static final " + imports.use(Names.CONVERTER) + "<" + type + "> "
            + name + " =", imports.use(Names.CONVERT) + ".enumOf(" + type + ".values());");
        converters = true;
      }
    }
    for (InputFieldSpec f : input.fields) {
      if (f.sometimes && f.list) {
        String name = converterName(f.name);
        listConverters.put(f.name, name);
        declaration("  private static final " + imports.use(Names.CONVERTER) + "<" + list + "<"
            + valueType(f) + ">> " + name + " =",
            imports.use(Names.CONVERT) + ".listOf(" + converterOf(f) + ");");
        converters = true;
      }
    }
    if (converters) {
      line("");
    }
    line("  /// The one instance; `InputMeta.of(" + self + ".class)` returns it.");
    line("  public static final " + metaName + " META = new " + metaName + "();");
    line("");
    List<String> fieldTypes = new ArrayList<>();
    for (InputFieldSpec f : input.fields) {
      fieldTypes.add(fieldType(f, inputField));
    }
    lines("  private final " + list + "<" + inputField + "> fields = " + list + ".of(", fieldTypes,
        ");");
    line("");
    line("  private " + metaName + "() {}");

    method("Class<" + self + "> type()", "return " + self + ".class;");
    method(list + "<" + inputField + "> fields()", "return fields;");
    override("@" + nullable + " " + inputField + " field(String name)");
    line("    return switch (name) {");
    for (int i = 0; i < input.fields.size(); i++) {
      line("      case " + input.fields.get(i).constant + " -> fields.get(" + i + ");");
    }
    line("      default -> null;");
    line("    };");
    line("  }");

    override(self + " bind(" + inputData + " data, String prefix, " + errors + " errors)");
    List<String> reads = new ArrayList<>();
    for (InputFieldSpec f : input.fields) {
      reads.add(input.queryInput ? readQuery(f) : read(f));
    }
    arguments("    return new " + self + "(", reads, ");");
    line("  }");
    if (input.hasTransforms()) {
      String transforms = imports.use(Names.TRANSFORMS);
      String kind = imports.use(Names.TRANSFORM_KIND);
      method("boolean hasTransforms()", "return true;");
      override(inputData + " transform(" + inputData + " data)");
      line("    " + inputData + " out = data;");
      for (InputFieldSpec f : input.fields) {
        if (!f.transforms.isEmpty()) {
          StringBuilder args = new StringBuilder();
          for (String t : f.transforms) {
            args.append(", ").append(kind).append('.').append(t);
          }
          line("    out = " + transforms + ".transformData(out, " + f.constant + args + ");");
        }
      }
      line("    return out;");
      line("  }");
    }
    if (input.fillsModel != null) {
      String map = imports.use(Names.MAP);
      String linked = imports.use(Names.LINKED_HASH_MAP);
      String collections = imports.use(Names.COLLECTIONS);
      override(map + "<String, @" + nullable + " Object> fillValues(" + self + " input)");
      line("    " + map + "<String, @" + nullable + " Object> map = new " + linked + "<>();");
      for (InputFieldSpec f : input.fields) {
        if (f.fillColumn == null) {
          continue;
        }
        if (f.sometimes) {
          line("    if (input." + f.name + "().present()) {");
          line("      map.put(\"" + f.fillColumn + "\", input." + f.name + "().value());");
          line("    }");
        } else {
          line("    map.put(\"" + f.fillColumn + "\", input." + f.name + "());");
        }
      }
      line("    return " + collections + ".unmodifiableMap(map);");
      line("  }");
    }
    line("}");
    return file();
  }

  /// Lenient `QueryBind` or strict `Bind` call for a `@QueryInput` component.
  private String readQuery(InputFieldSpec f) {
    String qb = imports.use(Names.QUERY_BIND);
    if (f.list) {
      return qb + ".lenientList(data, " + f.constant + ", " + converterOf(f) + ")";
    }
    if (f.defaultValue != null) {
      if (f.primitive) {
        return switch (f.kind) {
          case INT -> qb + ".lenientInt(data, " + f.constant + ", " + f.defaultValue + ")";
          case LONG -> qb + ".lenientLong(data, " + f.constant + ", " + f.defaultValue + "L)";
          case DOUBLE -> qb + ".lenientDouble(data, " + f.constant + ", " + f.defaultValue + ")";
          case BOOLEAN -> qb + ".lenientBool(data, " + f.constant + ", " + f.defaultValue + ")";
          default -> throw new IllegalStateException("unexpected primitive " + f.kind);
        };
      }
      return qb + ".lenientDefault(data, " + f.constant + ", " + converterOf(f) + ", "
          + defaultExpression(f) + ")";
    }
    if (f.nullable) {
      return qb + ".lenientNullable(data, " + f.constant + ", " + converterOf(f) + ")";
    }
    return read(f);
  }

  private String defaultExpression(InputFieldSpec f) {
    return switch (f.kind) {
      case STRING -> "\"" + escape(f.defaultValue) + "\"";
      case INT -> f.defaultValue;
      case LONG -> f.defaultValue + "L";
      case DOUBLE -> Double.toString(Double.parseDouble(f.defaultValue));
      case BOOLEAN -> f.defaultValue;
      case DECIMAL -> "new " + imports.use(f.kind.boxed) + "(\"" + f.defaultValue + "\")";
      case INSTANT, LOCAL_DATE -> imports.use(f.kind.boxed) + ".parse(\"" + f.defaultValue + "\")";
      case UUID -> imports.use(f.kind.boxed) + ".fromString(\"" + f.defaultValue + "\")";
      case ENUM -> imports.use(f.type) + "." + f.defaultValue;
      case INPUT -> throw new IllegalStateException("nested input cannot have @Default");
    };
  }

  private static String escape(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
  }

  /// The `Bind` call reading one component.
  private String read(InputFieldSpec f) {
    String bind = imports.use(Names.BIND);
    String args = "(data, prefix, " + f.constant + ", ";
    if (f.sometimes) {
      String type = f.list ? listConverters.get(f.name) : converterOf(f);
      return bind + (f.nullable ? ".sometimesNullable" : ".sometimes") + args + type + ", errors)";
    }
    if (f.list) {
      return bind + (f.nullable ? ".listOrNull" : ".list") + args + converterOf(f) + ", errors)";
    }
    if (f.primitive) {
      return bind + "." + f.kind.primitive.replace("boolean", "bool") + "Value(data, prefix, "
          + f.constant + ", errors)";
    }
    if (f.nullable) {
      return bind + ".nullable" + args + converterOf(f) + ", errors)";
    }
    if (f.kind == InputKind.INPUT) {
      return bind + ".input" + args + converterOf(f) + ", errors)";
    }
    return bind + ".required" + args + converterOf(f) + ", " + placeholder(f) + ", errors)";
  }

  /// The converter of one value (or list item) of a field.
  private String converterOf(InputFieldSpec f) {
    return switch (f.kind) {
      case ENUM -> enumConverters.get(qualifiedName(f.type));
      case INPUT -> imports.use(qualifiedName(f.type) + "_") + ".META";
      default -> imports.use(Names.CONVERT) + "." + f.kind.converter;
    };
  }

  /// The type of one value (or list item) of a field, as written in the source.
  private String valueType(InputFieldSpec f) {
    return f.type != null ? imports.use(f.type) : imports.use(f.kind.boxed);
  }

  /// The value a missing non-nullable component gets.
  private String placeholder(InputFieldSpec f) {
    return switch (f.kind) {
      case STRING -> "\"\"";
      case LONG -> "0L";
      case INT -> "0";
      case DOUBLE -> "0.0";
      case BOOLEAN -> "false";
      case DECIMAL, INSTANT, LOCAL_DATE -> imports.use(f.kind.boxed)
          + (f.kind == InputKind.DECIMAL ? ".ZERO" : ".EPOCH");
      case UUID -> imports.use(Names.BIND) + ".NIL_UUID";
      case ENUM -> imports.use(f.type) + "." + f.firstConstant;
      case INPUT -> throw new IllegalStateException("an input has no placeholder expression");
    };
  }

  /// The `InputField` describing a field.
  private String fieldType(InputFieldSpec f, String inputField) {
    String of = inputField + (f.list ? ".listOf(" : ".of(") + f.constant + ", ";
    String what = f.kind == InputKind.INPUT
        ? imports.use(f.type) + ".class"
        : imports.use(Names.FIELD_TYPE) + "." + f.kind.fieldType;
    return of + what + ")" + (f.nullable ? ".asNullable()" : "")
        + (f.sometimes ? ".asSometimes()" : "");
  }

  /// A field name for a static converter, unique in this class: `statusConverter`.
  private String converterName(String base) {
    String name = base + "Converter";
    for (int n = 2; !converterNames.add(name); n++) {
      name = base + "Converter" + n;
    }
    return name;
  }

  private static String decapitalize(String s) {
    return s.substring(0, 1).toLowerCase(Locale.ROOT) + s.substring(1);
  }

  private static String qualifiedName(TypeElement type) {
    return type.getQualifiedName().toString();
  }

  /// The header, package, imports and the class written to [#out].
  private String file() {
    StringBuilder file = new StringBuilder(out.length() + 1024);
    file.append("// Generated by larajava-processor from ")
        .append(input.type.getQualifiedName()).append(".\n");
    file.append("// Do not edit: change the record and recompile.\n");
    if (!input.packageName.isEmpty()) {
      file.append("package ").append(input.packageName).append(";\n");
    }
    List<String> importLines = imports.lines();
    if (!importLines.isEmpty()) {
      file.append('\n');
      for (String i : importLines) {
        file.append(i).append('\n');
      }
    }
    file.append('\n').append(out);
    return file.toString();
  }

  private void override(String signature) {
    line("");
    line("  @Override");
    line("  public " + signature + " {");
  }

  private void method(String signature, String body) {
    override(signature);
    line("    " + body);
    line("  }");
  }

  /// `start`, then one item per line (indented by four more spaces), then `end`; or all on
  /// one line when there are no items.
  private void lines(String start, List<String> items, String end) {
    if (items.isEmpty()) {
      line(start + end);
      return;
    }
    line(start);
    int indent = 0;
    while (indent < start.length() && start.charAt(indent) == ' ') {
      indent++;
    }
    String pad = " ".repeat(indent + 4);
    for (int i = 0; i < items.size(); i++) {
      line(pad + items.get(i) + (i + 1 < items.size() ? "," : end));
    }
  }

  /// Constructor arguments: on one line when they fit, else one per line.
  private void arguments(String start, List<String> items, String end) {
    String oneLine = start + String.join(", ", items) + end;
    if (oneLine.length() <= WIDTH) {
      line(oneLine);
    } else {
      lines(start, items, end);
    }
  }

  /// `left value` on one line when it fits, else `value` on the next line.
  private void declaration(String left, String value) {
    if (left.length() + 1 + value.length() <= WIDTH) {
      line(left + " " + value);
    } else {
      line(left);
      line("      " + value);
    }
  }

  private void line(String s) {
    out.append(s).append('\n');
  }
}
