package dev.seroni.processor;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/// Generates `<Interface>_` implementing a `@SqlQueries` interface with zero runtime reflection.
final class SqlQueriesWriter {

  private SqlQueriesWriter() {}

  static String className(TypeElement iface) {
    return iface.getSimpleName().toString() + "_";
  }

  static String qualified(String packageName, String simpleName) {
    return packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
  }

  static String write(String packageName, TypeElement iface, List<SqlMethodSpec> methods) {
    Imports imports = new Imports(packageName);
    String ifaceName = imports.use(iface);
    String implName = className(iface);
    String db = imports.use(Names.DB);
    String database = imports.use(Names.DATABASE);
    String sqlSupport = imports.use(Names.SQL_SUPPORT);
    String nullMarked = imports.use(Names.NULL_MARKED);
    String nullable = imports.use(Names.NULLABLE);

    StringBuilder body = new StringBuilder(2048);
    body.append("/// Generated zero-reflection implementation of [").append(ifaceName).append("].\n");
    body.append("@").append(nullMarked).append("\n");
    body.append("public final class ").append(implName).append(" implements ").append(ifaceName).append(" {\n\n");

    for (int i = 0; i < methods.size(); i++) {
      SqlMethodSpec m = methods.get(i);
      body.append("  private static final String SQL_").append(i).append(" = \"")
          .append(escapeJava(m.rewrittenSql)).append("\";\n");
    }
    body.append("\n");
    body.append("  private static final ").append(implName)
        .append(" CURRENT = new ").append(implName).append("(null);\n\n");
    body.append("  private final @").append(nullable).append(" ").append(database).append(" db;\n\n");
    body.append("  private ").append(implName).append("(@").append(nullable).append(" ").append(database).append(" db) {\n");
    body.append("    this.db = db;\n");
    body.append("  }\n\n");
    body.append("  /// Returns an implementation bound to the current [").append(db).append("#connection()].\n");
    body.append("  public static ").append(ifaceName).append(" current() {\n");
    body.append("    return CURRENT;\n");
    body.append("  }\n\n");
    body.append("  /// Returns an implementation bound to an explicit [").append(database).append("].\n");
    body.append("  public static ").append(ifaceName).append(" of(").append(database).append(" db) {\n");
    body.append("    return new ").append(implName).append("(db);\n");
    body.append("  }\n\n");
    body.append("  private ").append(database).append(" conn() {\n");
    body.append("    return db != null ? db : ").append(db).append(".connection();\n");
    body.append("  }\n");

    for (int i = 0; i < methods.size(); i++) {
      SqlMethodSpec m = methods.get(i);
      body.append("\n  @Override\n  public ");
      if ("NULLABLE_ONE".equals(m.returnKind)) {
        body.append("@").append(nullable).append(" ");
      }
      body.append(renderType(imports, m.returnType)).append(" ").append(m.name).append("(");
      Map<String, SqlParamSpec> paramByName = new HashMap<>();
      for (int p = 0; p < m.params.size(); p++) {
        SqlParamSpec param = m.params.get(p);
        paramByName.put(param.name, param);
        if (p > 0) {
          body.append(", ");
        }
        if (param.nullable) {
          body.append("@").append(nullable).append(" ");
        }
        body.append(renderType(imports, param.type)).append(" ").append(param.name);
      }
      body.append(") {\n");

      String argsSuffix = buildArgs(sqlSupport, m.boundParamNames, paramByName);
      String sqlConst = "SQL_" + i;

      switch (m.returnKind) {
        case "VOID" -> body.append("    ").append(sqlSupport)
            .append(".execute(conn(), ").append(sqlConst).append(argsSuffix).append(");\n");
        case "LONG_COUNT" -> body.append("    return ").append(sqlSupport)
            .append(".execute(conn(), ").append(sqlConst).append(argsSuffix).append(");\n");
        case "INT_COUNT" -> body.append("    return ").append(sqlSupport)
            .append(".executeInt(conn(), ").append(sqlConst).append(argsSuffix).append(");\n");
        case "LIST" -> body.append("    return ").append(sqlSupport)
            .append(".selectList(conn(), ").append(mapperExpr(imports, sqlSupport, m))
            .append(", ").append(sqlConst).append(argsSuffix).append(");\n");
        case "OPTIONAL" -> body.append("    return ").append(sqlSupport)
            .append(".selectOptional(conn(), ").append(mapperExpr(imports, sqlSupport, m))
            .append(", ").append(sqlConst).append(argsSuffix).append(");\n");
        case "STREAM" -> body.append("    return ").append(sqlSupport)
            .append(".selectStream(conn(), ").append(mapperExpr(imports, sqlSupport, m))
            .append(", ").append(sqlConst).append(argsSuffix).append(");\n");
        case "NULLABLE_ONE" -> body.append("    return ").append(sqlSupport)
            .append(".selectNullable(conn(), ").append(mapperExpr(imports, sqlSupport, m))
            .append(", ").append(sqlConst).append(argsSuffix).append(");\n");
        case "ONE" -> body.append("    return ").append(sqlSupport)
            .append(".selectOne(conn(), ").append(mapperExpr(imports, sqlSupport, m))
            .append(", ").append(sqlConst).append(argsSuffix).append(");\n");
        default -> throw new IllegalStateException("Unexpected return kind: " + m.returnKind);
      }
      body.append("  }\n");
    }

    body.append("}\n");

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

  private static String buildArgs(
      String sqlSupport, List<String> boundNames, Map<String, SqlParamSpec> params) {
    if (boundNames.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (String name : boundNames) {
      sb.append(", ");
      SqlParamSpec p = params.get(name);
      if (p != null && p.collection) {
        sb.append(sqlSupport).append(".bind(").append(name).append(")");
      } else {
        sb.append(name);
      }
    }
    return sb.toString();
  }

  private static String mapperExpr(Imports imports, String sqlSupport, SqlMethodSpec m) {
    if (m.recordElement != null) {
      if (m.modelRecord) {
        String modelMeta = imports.use(Names.MODEL_META);
        String recName = imports.use(m.recordElement);
        return modelMeta + ".of(" + recName + ".class)";
      }
      return m.dtoMapperSimpleName + ".INSTANCE";
    }
    TypeMirror el = m.elementType;
    return switch (el.getKind()) {
      case LONG -> sqlSupport + ".LONG_MAPPER";
      case INT -> sqlSupport + ".INT_MAPPER";
      case DOUBLE -> sqlSupport + ".DOUBLE_MAPPER";
      case BOOLEAN -> sqlSupport + ".BOOLEAN_MAPPER";
      case ARRAY -> sqlSupport + ".BYTES_MAPPER";
      case DECLARED -> {
        TypeElement te = (TypeElement) ((DeclaredType) el).asElement();
        if (te.getKind() == ElementKind.ENUM) {
          String enumName = imports.use(te);
          yield "row -> row.enumValue(0, " + enumName + ".class)";
        }
        String qn = te.getQualifiedName().toString();
        yield switch (qn) {
          case "dev.seroni.database.Row" -> sqlSupport + ".ROW_MAPPER";
          case "java.lang.Long" -> sqlSupport + ".LONG_MAPPER";
          case "java.lang.Integer" -> sqlSupport + ".INT_MAPPER";
          case "java.lang.Double" -> sqlSupport + ".DOUBLE_MAPPER";
          case "java.lang.Boolean" -> sqlSupport + ".BOOLEAN_MAPPER";
          case "java.lang.String" -> sqlSupport + ".STRING_MAPPER";
          case "java.math.BigDecimal" -> sqlSupport + ".DECIMAL_MAPPER";
          case "java.time.Instant" -> sqlSupport + ".INSTANT_MAPPER";
          case "java.time.LocalDate" -> sqlSupport + ".LOCAL_DATE_MAPPER";
          case "java.time.LocalDateTime" -> sqlSupport + ".LOCAL_DATE_TIME_MAPPER";
          case "java.util.UUID" -> sqlSupport + ".UUID_MAPPER";
          default -> throw new IllegalStateException("Unsupported SQL element type: " + qn);
        };
      }
      default -> throw new IllegalStateException("Unsupported SQL element kind: " + el.getKind());
    };
  }

  private static String renderType(Imports imports, TypeMirror type) {
    return switch (type.getKind()) {
      case VOID -> "void";
      case LONG, INT, DOUBLE, BOOLEAN, SHORT, BYTE, FLOAT, CHAR ->
          type.getKind().name().toLowerCase(Locale.ROOT);
      case ARRAY -> renderType(imports, ((ArrayType) type).getComponentType()) + "[]";
      case DECLARED -> {
        DeclaredType dt = (DeclaredType) type;
        TypeElement te = (TypeElement) dt.asElement();
        String base = imports.use(te);
        List<? extends TypeMirror> args = dt.getTypeArguments();
        if (args.isEmpty()) {
          yield base;
        }
        StringBuilder sb = new StringBuilder(base).append("<");
        for (int i = 0; i < args.size(); i++) {
          if (i > 0) {
            sb.append(", ");
          }
          sb.append(renderType(imports, args.get(i)));
        }
        yield sb.append(">").toString();
      }
      default -> type.toString();
    };
  }

  private static String escapeJava(String s) {
    StringBuilder sb = new StringBuilder(s.length() + 16);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '\\' -> sb.append("\\\\");
        case '"' -> sb.append("\\\"");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        default -> sb.append(c);
      }
    }
    return sb.toString();
  }
}
