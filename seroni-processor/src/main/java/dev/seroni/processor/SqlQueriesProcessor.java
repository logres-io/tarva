package dev.seroni.processor;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

/// Annotation processor for `@SqlQueries` interfaces: validates SQL `:param` bindings (and
/// optional schema table names) at compile time and generates `<Interface>_` plus zero-reflection
/// DTO row mappers.
public final class SqlQueriesProcessor extends AbstractProcessor {

  private final List<String> nativeTypes = new ArrayList<>();

  public SqlQueriesProcessor() {}

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Names.SQL_QUERIES);
  }

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    if (round.processingOver()) {
      NativeMetadataWriter.writeReflectConfig(
          processingEnv,
          "META-INF/native-image/seroni-sql/reflect-config.json",
          nativeTypes);
      return false;
    }
    TypeElement ann = processingEnv.getElementUtils().getTypeElement(Names.SQL_QUERIES);
    if (ann == null) {
      return false;
    }
    for (Element element : round.getElementsAnnotatedWith(ann)) {
      processInterface(element);
    }
    return true;
  }

  private void processInterface(Element element) {
    if (element.getKind() != ElementKind.INTERFACE) {
      error(element, "@SqlQueries goes on a top-level interface");
      return;
    }
    TypeElement iface = (TypeElement) element;
    if (iface.getNestingKind() != NestingKind.TOP_LEVEL) {
      error(iface, "@SqlQueries interface " + iface.getSimpleName() + " must be top-level");
      return;
    }
    if (!iface.getTypeParameters().isEmpty()) {
      error(iface, "@SqlQueries interface " + iface.getSimpleName() + " cannot be generic");
      return;
    }

    Elements elements = processingEnv.getElementUtils();
    Types types = processingEnv.getTypeUtils();
    String packageName = packageOf(elements, iface);

    Set<String> schemaTables = null;
    AnnotationMirror qAnn = Mirrors.find(iface, Names.SQL_QUERIES);
    String schemaResource = Mirrors.string(elements, qAnn, "schema");
    if (!schemaResource.isEmpty()) {
      String schemaSql = loadResource(iface, schemaResource);
      if (schemaSql == null) {
        return;
      }
      schemaTables = SqlParser.parseSchemaTables(schemaSql);
    }

    List<SqlMethodSpec> methods = new ArrayList<>();
    Map<String, TypeElement> dtoMappers = new LinkedHashMap<>();
    boolean failed = false;

    for (Element enclosed : iface.getEnclosedElements()) {
      if (enclosed.getKind() != ElementKind.METHOD) {
        continue;
      }
      ExecutableElement method = (ExecutableElement) enclosed;
      if (method.getModifiers().contains(Modifier.DEFAULT)
          || method.getModifiers().contains(Modifier.STATIC)) {
        continue;
      }
      AnnotationMirror sqlAnn = Mirrors.find(method, Names.SQL);
      AnnotationMirror fileAnn = Mirrors.find(method, Names.SQL_FILE);
      if (sqlAnn == null && fileAnn == null) {
        error(method, "every abstract method on @SqlQueries must declare @Sql or @SqlFile");
        failed = true;
        continue;
      }
      if (sqlAnn != null && fileAnn != null) {
        error(method, "declare either @Sql or @SqlFile on '" + method.getSimpleName() + "', not both");
        failed = true;
        continue;
      }
      String rawSql;
      if (sqlAnn != null) {
        rawSql = Mirrors.string(elements, sqlAnn, "value");
      } else {
        String resPath = Mirrors.string(elements, fileAnn, "value");
        rawSql = loadResource(method, resPath);
        if (rawSql == null) {
          failed = true;
          continue;
        }
      }
      if (rawSql.isBlank()) {
        error(method, "@Sql statement on '" + method.getSimpleName() + "' cannot be blank");
        failed = true;
        continue;
      }

      ParsedSql parsed = SqlParser.parse(rawSql);

      // Validate named parameters against method parameters
      List<SqlParamSpec> paramSpecs = new ArrayList<>();
      Set<String> declaredParamNames = new LinkedHashSet<>();
      TypeElement collectionType = elements.getTypeElement(Names.COLLECTION);
      for (VariableElement param : method.getParameters()) {
        String pName = param.getSimpleName().toString();
        declaredParamNames.add(pName);
        boolean isCol = collectionType != null
            && param.asType().getKind() == TypeKind.DECLARED
            && types.isAssignable(types.erasure(param.asType()), types.erasure(collectionType.asType()));
        boolean isNull = Mirrors.has(param.asType(), Names.NULLABLE) || Mirrors.has(param, Names.NULLABLE);
        paramSpecs.add(new SqlParamSpec(pName, param.asType(), isCol, isNull));
      }

      Set<String> usedParams = new LinkedHashSet<>(parsed.paramNames);
      for (String sqlParam : usedParams) {
        if (!declaredParamNames.contains(sqlParam)) {
          error(method, "SQL parameter ':" + sqlParam + "' has no matching parameter on "
              + method.getSimpleName() + "(...)");
          failed = true;
        }
      }
      for (String javaParam : declaredParamNames) {
        if (!usedParams.contains(javaParam)) {
          error(method, "method parameter '" + javaParam + "' is not referenced in SQL (use :"
              + javaParam + ")");
          failed = true;
        }
      }

      if (schemaTables != null) {
        for (String table : parsed.referencedTables) {
          if (!schemaTables.contains(table)) {
            error(method, "table '" + table + "' referenced in SQL was not found in schema '"
                + schemaResource + "'");
            failed = true;
          }
        }
      }

      SqlMethodSpec spec = buildMethodSpec(iface, method, paramSpecs, parsed, dtoMappers);
      if (spec == null) {
        failed = true;
        continue;
      }
      methods.add(spec);
    }

    if (failed) {
      return;
    }

    // Emit DTO row mappers (top-level classes, zero nested classes)
    for (Map.Entry<String, TypeElement> entry : dtoMappers.entrySet()) {
      String mapperSimple = entry.getKey();
      String rowsSimple = mapperSimple + "_Rows";
      TypeElement recordType = entry.getValue();
      writeSource(
          iface,
          SqlQueriesWriter.qualified(packageName, mapperSimple),
          SqlRecordMapperWriter.writeMapper(packageName, mapperSimple, rowsSimple, recordType));
      writeSource(
          iface,
          SqlQueriesWriter.qualified(packageName, rowsSimple),
          SqlRecordMapperWriter.writeRows(elements, packageName, rowsSimple, recordType));
      nativeTypes.add(recordType.getQualifiedName().toString());
    }

    String implQualified = SqlQueriesWriter.qualified(packageName, SqlQueriesWriter.className(iface));
    writeSource(iface, implQualified, SqlQueriesWriter.write(packageName, iface, methods));
    nativeTypes.add(implQualified);
  }

  private SqlMethodSpec buildMethodSpec(
      TypeElement iface,
      ExecutableElement method,
      List<SqlParamSpec> params,
      ParsedSql parsed,
      Map<String, TypeElement> dtoMappers) {
    TypeMirror ret = method.getReturnType();
    String name = method.getSimpleName().toString();

    if (parsed.mutation) {
      String kind = switch (ret.getKind()) {
        case VOID -> "VOID";
        case LONG -> "LONG_COUNT";
        case INT -> "INT_COUNT";
        default -> {
          error(method, "mutation SQL on '" + name + "' must return void, int, or long (add RETURNING to map rows)");
          yield null;
        }
      };
      if (kind == null) {
        return null;
      }
      return new SqlMethodSpec(
          name, params, parsed.rewrittenSql, parsed.paramNames, true,
          kind, ret, ret, null, false, null);
    }

    if (ret.getKind() == TypeKind.VOID) {
      error(method, "SELECT/RETURNING query '" + name + "' cannot return void");
      return null;
    }

    String returnKind;
    TypeMirror elementType;
    if (isDeclared(ret, Names.LIST)) {
      elementType = singleTypeArg(method, ret, "List");
      if (elementType == null) {
        return null;
      }
      returnKind = "LIST";
    } else if (isDeclared(ret, Names.OPTIONAL)) {
      elementType = singleTypeArg(method, ret, "Optional");
      if (elementType == null) {
        return null;
      }
      returnKind = "OPTIONAL";
    } else if (isDeclared(ret, Names.STREAM)) {
      elementType = singleTypeArg(method, ret, "Stream");
      if (elementType == null) {
        return null;
      }
      returnKind = "STREAM";
    } else {
      elementType = ret;
      boolean nullableReturn = Mirrors.has(ret, Names.NULLABLE) || Mirrors.has(method, Names.NULLABLE);
      returnKind = nullableReturn ? "NULLABLE_ONE" : "ONE";
    }

    TypeElement recordEl = null;
    boolean modelRecord = false;
    String dtoMapperSimple = null;

    if (elementType.getKind() == TypeKind.DECLARED) {
      TypeElement el = (TypeElement) ((DeclaredType) elementType).asElement();
      if (el.getKind() == ElementKind.RECORD) {
        recordEl = el;
        modelRecord = Mirrors.has(el, Names.MODEL);
        if (!modelRecord) {
          for (RecordComponentElement comp : el.getRecordComponents()) {
            if (!SqlRecordMapperWriter.isSupportedComponentType(comp.asType())) {
              error(method, "DTO record " + el.getSimpleName() + " component '"
                  + comp.getSimpleName() + "' has unsupported SQL column type " + comp.asType());
              return null;
            }
          }
          dtoMapperSimple = iface.getSimpleName() + "_" + el.getSimpleName() + "_RowMapper";
          dtoMappers.putIfAbsent(dtoMapperSimple, el);
        }
      } else if (!isSupportedScalarOrRow(elementType)) {
        error(method, "unsupported SQL return element type " + elementType + " on '" + name + "'");
        return null;
      }
    } else if (!isSupportedScalarOrRow(elementType)) {
      error(method, "unsupported SQL return element type " + elementType + " on '" + name + "'");
      return null;
    }

    return new SqlMethodSpec(
        name, params, parsed.rewrittenSql, parsed.paramNames, false,
        returnKind, ret, elementType, recordEl, modelRecord, dtoMapperSimple);
  }

  private boolean isSupportedScalarOrRow(TypeMirror type) {
    return switch (type.getKind()) {
      case LONG, INT, DOUBLE, BOOLEAN -> true;
      case ARRAY -> ((ArrayType) type).getComponentType().getKind() == TypeKind.BYTE;
      case DECLARED -> {
        TypeElement el = (TypeElement) ((DeclaredType) type).asElement();
        if (el.getKind() == ElementKind.ENUM) {
          yield true;
        }
        String qn = el.getQualifiedName().toString();
        yield switch (qn) {
          case "dev.seroni.database.Row",
              "java.lang.Long",
              "java.lang.Integer",
              "java.lang.Double",
              "java.lang.Boolean",
              "java.lang.String",
              "java.math.BigDecimal",
              "java.time.Instant",
              "java.time.LocalDate",
              "java.time.LocalDateTime",
              "java.util.UUID" -> true;
          default -> false;
        };
      }
      default -> false;
    };
  }

  private TypeMirror singleTypeArg(ExecutableElement method, TypeMirror type, String wrapper) {
    List<? extends TypeMirror> args = ((DeclaredType) type).getTypeArguments();
    if (args.size() != 1) {
      error(method, wrapper + " return type on '" + method.getSimpleName() + "' needs a concrete type argument");
      return null;
    }
    return args.get(0);
  }

  private static boolean isDeclared(TypeMirror type, String qualifiedName) {
    return type.getKind() == TypeKind.DECLARED
        && ((TypeElement) ((DeclaredType) type).asElement())
            .getQualifiedName().contentEquals(qualifiedName);
  }

  private String loadResource(Element target, String resourcePath) {
    String clean = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
    for (StandardLocation loc : List.of(StandardLocation.CLASS_OUTPUT, StandardLocation.CLASS_PATH, StandardLocation.SOURCE_PATH)) {
      try {
        FileObject fo = processingEnv.getFiler().getResource(loc, "", clean);
        return fo.getCharContent(false).toString();
      } catch (IOException ignored) {
        // Try next location.
      }
    }
    // Derive the module directory from CLASS_OUTPUT (works for Gradle multi-project & Maven builds).
    try {
      FileObject marker = processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", "__seroni_probe__");
      Path outPath = Path.of(marker.toUri()).getParent();
      Path cursor = outPath;
      for (int depth = 0; depth < 6 && cursor != null; depth++) {
        for (String rel : List.of(
            "build/resources/main",
            "build/resources/test",
            "src/main/resources",
            "src/test/resources",
            "target/classes",
            "target/test-classes")) {
          Path candidate = cursor.resolve(rel).resolve(clean);
          if (Files.isRegularFile(candidate)) {
            return Files.readString(candidate, StandardCharsets.UTF_8);
          }
        }
        cursor = cursor.getParent();
      }
    } catch (Exception ignored) {
      // Fall through to cwd lookup.
    }
    for (String prefix : List.of("src/main/resources", "src/test/resources", "")) {
      Path candidate = prefix.isEmpty() ? Path.of(clean) : Path.of(prefix, clean);
      if (Files.isRegularFile(candidate)) {
        try {
          return Files.readString(candidate, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
      }
    }
    error(target, "could not read SQL resource '" + resourcePath + "'");
    return null;
  }

  private void writeSource(TypeElement originating, String qualifiedName, String source) {
    try (Writer w = processingEnv.getFiler().createSourceFile(qualifiedName, originating).openWriter()) {
      w.write(source);
    } catch (IOException e) {
      error(originating, "cannot write " + qualifiedName + ": " + e.getMessage());
    }
  }

  private static String packageOf(Elements elements, TypeElement type) {
    PackageElement p = elements.getPackageOf(type);
    return p.isUnnamed() ? "" : p.getQualifiedName().toString();
  }

  private void error(Element element, String message) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
