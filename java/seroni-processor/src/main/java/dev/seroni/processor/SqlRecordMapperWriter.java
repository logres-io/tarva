package dev.seroni.processor;

import java.util.List;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;

/// Generates a zero-reflection, positional [dev.seroni.database.RowMapper] pair (`<Name>` and
/// `<Name>_Rows`) for a plain DTO record returned by a `@SqlQueries` method.
final class SqlRecordMapperWriter {

  private SqlRecordMapperWriter() {}

  static String writeMapper(
      String packageName, String mapperSimpleName, String rowsSimpleName, TypeElement recordType) {
    Imports imports = new Imports(packageName);
    String recordName = imports.use(recordType);
    String row = imports.use(Names.ROW);
    String rowMapper = imports.use(Names.ROW_MAPPER);
    String nullMarked = imports.use(Names.NULL_MARKED);

    StringBuilder body = new StringBuilder(512);
    body.append("@").append(nullMarked).append("\n");
    body.append("final class ").append(mapperSimpleName)
        .append(" implements ").append(rowMapper).append("<").append(recordName).append("> {\n\n");
    body.append("  static final ").append(mapperSimpleName)
        .append(" INSTANCE = new ").append(mapperSimpleName).append("();\n\n");
    body.append("  private ").append(mapperSimpleName).append("() {}\n\n");
    body.append("  @Override\n");
    body.append("  public ").append(recordName).append(" map(").append(row).append(" row) {\n");
    body.append("    return bind(row).map(row);\n");
    body.append("  }\n\n");
    body.append("  @Override\n");
    body.append("  public ").append(rowMapper).append("<").append(recordName)
        .append("> bind(").append(row).append(" first) {\n");
    body.append("    return new ").append(rowsSimpleName).append("(first);\n");
    body.append("  }\n");
    body.append("}\n");

    return assemble(packageName, imports, body.toString());
  }

  static String writeRows(
      Elements elements,
      String packageName,
      String rowsSimpleName,
      TypeElement recordType) {
    Imports imports = new Imports(packageName);
    String recordName = imports.use(recordType);
    String row = imports.use(Names.ROW);
    String rowMapper = imports.use(Names.ROW_MAPPER);
    String sqlSupport = imports.use(Names.SQL_SUPPORT);
    String nullMarked = imports.use(Names.NULL_MARKED);

    List<? extends RecordComponentElement> components = recordType.getRecordComponents();
    String[] columnNames = new String[components.size()];
    String[] readExprs = new String[components.size()];

    for (int i = 0; i < components.size(); i++) {
      RecordComponentElement c = components.get(i);
      columnNames[i] = columnName(elements, c);
      readExprs[i] = readExpression(imports, c, "c" + i);
    }

    StringBuilder body = new StringBuilder(1024);
    body.append("@").append(nullMarked).append("\n");
    body.append("final class ").append(rowsSimpleName)
        .append(" implements ").append(rowMapper).append("<").append(recordName).append("> {\n\n");
    for (int i = 0; i < components.size(); i++) {
      body.append("  private final int c").append(i).append(";\n");
    }
    body.append("\n");
    body.append("  ").append(rowsSimpleName).append("(").append(row).append(" first) {\n");
    for (int i = 0; i < components.size(); i++) {
      body.append("    this.c").append(i).append(" = ").append(sqlSupport)
          .append(".requireIndex(first, \"").append(columnNames[i])
          .append("\", \"").append(recordType.getSimpleName()).append("\");\n");
    }
    body.append("  }\n\n");
    body.append("  @Override\n");
    body.append("  public ").append(recordName).append(" map(").append(row).append(" row) {\n");
    body.append("    return new ").append(recordName).append("(");
    for (int i = 0; i < components.size(); i++) {
      if (i > 0) {
        body.append(",\n        ");
      } else {
        body.append("\n        ");
      }
      body.append(readExprs[i]);
    }
    body.append(");\n");
    body.append("  }\n");
    body.append("}\n");

    return assemble(packageName, imports, body.toString());
  }

  static boolean isSupportedComponentType(TypeMirror type) {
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
          case "java.lang.Long",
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

  private static String readExpression(Imports imports, RecordComponentElement c, String idx) {
    TypeMirror type = c.asType();
    boolean nullable = isNullable(c);
    return switch (type.getKind()) {
      case LONG -> "row.longValue(" + idx + ")";
      case INT -> "row.intValue(" + idx + ")";
      case DOUBLE -> "row.doubleValue(" + idx + ")";
      case BOOLEAN -> "row.bool(" + idx + ")";
      case ARRAY -> nullable ? "row.bytesOrNull(" + idx + ")" : "row.bytes(" + idx + ")";
      case DECLARED -> {
        TypeElement el = (TypeElement) ((DeclaredType) type).asElement();
        if (el.getKind() == ElementKind.ENUM) {
          String enumName = imports.use(el);
          yield nullable
              ? "row.enumOrNull(" + idx + ", " + enumName + ".class)"
              : "row.enumValue(" + idx + ", " + enumName + ".class)";
        }
        String qn = el.getQualifiedName().toString();
        yield switch (qn) {
          case "java.lang.Long" -> nullable ? "row.longOrNull(" + idx + ")" : "row.longValue(" + idx + ")";
          case "java.lang.Integer" -> nullable ? "row.intOrNull(" + idx + ")" : "row.intValue(" + idx + ")";
          case "java.lang.Double" -> nullable ? "row.doubleOrNull(" + idx + ")" : "row.doubleValue(" + idx + ")";
          case "java.lang.Boolean" -> nullable ? "row.boolOrNull(" + idx + ")" : "row.bool(" + idx + ")";
          case "java.lang.String" -> nullable ? "row.stringOrNull(" + idx + ")" : "row.string(" + idx + ")";
          case "java.math.BigDecimal" -> nullable ? "row.decimalOrNull(" + idx + ")" : "row.decimal(" + idx + ")";
          case "java.time.Instant" -> nullable ? "row.instantOrNull(" + idx + ")" : "row.instant(" + idx + ")";
          case "java.time.LocalDate" -> nullable ? "row.localDateOrNull(" + idx + ")" : "row.localDate(" + idx + ")";
          case "java.time.LocalDateTime" -> nullable ? "row.localDateTimeOrNull(" + idx + ")" : "row.localDateTime(" + idx + ")";
          case "java.util.UUID" -> nullable ? "row.uuidOrNull(" + idx + ")" : "row.uuid(" + idx + ")";
          default -> throw new IllegalStateException("Unsupported column type: " + qn);
        };
      }
      default -> throw new IllegalStateException("Unsupported column kind: " + type.getKind());
    };
  }

  private static String columnName(Elements elements, RecordComponentElement c) {
    AnnotationMirror col = Mirrors.find(c, Names.COLUMN);
    if (col != null) {
      String explicit = Mirrors.string(elements, col, "value");
      if (!explicit.isEmpty()) {
        return explicit;
      }
    }
    return Inflector.snake(c.getSimpleName().toString());
  }

  private static boolean isNullable(RecordComponentElement c) {
    return Mirrors.has(c.asType(), Names.NULLABLE)
        || Mirrors.has(c, Names.NULLABLE)
        || (c.getAccessor() != null && Mirrors.has(c.getAccessor().getReturnType(), Names.NULLABLE));
  }

  private static String assemble(String packageName, Imports imports, String body) {
    StringBuilder out = new StringBuilder(body.length() + 256);
    if (!packageName.isEmpty()) {
      out.append("package ").append(packageName).append(";\n\n");
    }
    List<String> impLines = imports.lines();
    if (!impLines.isEmpty()) {
      for (String imp : impLines) {
        out.append(imp).append("\n");
      }
      out.append("\n");
    }
    out.append(body);
    return out.toString();
  }
}
