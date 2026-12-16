package dev.tarva.processor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/// Writes the source of a model's two generated classes: `<Name>_`, its metadata, and
/// `<Name>_Rows`, its row mapper bound to one result's column positions. Plain, straight-line
/// Java a debugger can step through.
final class MetaWriter {

  private static final int WIDTH = 100;

  private final ModelSpec model;
  private final Imports imports;
  private final StringBuilder out = new StringBuilder(8192);
  private final String self;
  private final String metaName;
  private final String rowsName;

  private MetaWriter(ModelSpec model) {
    this.model = model;
    this.imports = new Imports(model.packageName);
    this.self = imports.use(model.type);
    this.metaName = imports.use(qualified(model, className(model)));
    this.rowsName = imports.use(qualified(model, rowsClassName(model)));
  }

  /// The metadata class's simple name for a model.
  static String className(ModelSpec model) {
    return model.simpleName + "_";
  }

  /// The row mapper class's simple name for a model.
  static String rowsClassName(ModelSpec model) {
    return model.simpleName + "_Rows";
  }

  /// A generated class's qualified name.
  static String qualified(ModelSpec model, String simpleName) {
    return model.packageName.isEmpty() ? simpleName : model.packageName + "." + simpleName;
  }

  /// The constant holding a column name: `user_id` → `USER_ID`.
  static String constantName(String column) {
    return column.toUpperCase(Locale.ROOT);
  }

  /// The complete source file of `<Name>_`.
  static String write(ModelSpec model) {
    return new MetaWriter(model).metaSource();
  }

  /// The complete source file of `<Name>_Rows`.
  static String writeRows(ModelSpec model) {
    return new MetaWriter(model).rowsSource();
  }

  /// The model's own types claim their simple names before the framework's.
  private void claimModelTypes() {
    for (ComponentSpec c : model.components) {
      if (c instanceof RelationSpec r) {
        imports.use(r.related);
        if (r.through != null) {
          imports.use(r.through);
        }
      } else if (c instanceof ColumnSpec column) {
        if (column.enumType != null) {
          imports.use(column.enumType);
        }
        if (column.encryptedType != null) {
          imports.use(column.encryptedType);
        }
      }
    }
  }

  private String metaSource() {
    claimModelTypes();
    String modelMeta = imports.use(Names.MODEL_META);
    String nullMarked = imports.use(Names.NULL_MARKED);
    String nullable = imports.use(Names.NULLABLE);
    String list = imports.use(Names.LIST);
    String relation = imports.use(Names.RELATION);
    String relationCount = imports.use(Names.RELATION_COUNT);
    String keyType = imports.use(Names.KEY_TYPE);
    String row = imports.use(Names.ROW);
    String rowMapper = imports.use(Names.ROW_MAPPER);
    String values = imports.use(Names.VALUES);
    String components = imports.use(Names.COMPONENTS);
    String jsonWriter = imports.use(Names.MODEL_JSON_WRITER);
    List<ColumnSpec> columns = model.columns();
    List<RelationSpec> relations = model.relations();
    List<CountSpec> counts = model.counts();
    List<AggregateSpec> aggregates = model.aggregates();

    line("/// The model metadata of [" + self + "]: its table, columns and relationships.");
    line("@" + nullMarked);
    line("public final class " + metaName + " implements " + modelMeta + "<" + self + "> {");
    line("");
    for (ColumnSpec c : columns) {
      line("  public static final String " + c.constant + " = \"" + c.column + "\";");
    }
    line("");
    for (ColumnSpec c : columns) {
      line("  " + typedColumnDeclaration(c));
    }
    line("");
    line("  /// The one instance; `ModelMeta.of(" + self + ".class)` returns it.");
    line("  public static final " + metaName + " META = new " + metaName + "();");
    line("");
    ColumnSpec key = model.column("id");
    ColumnSpec createdAt = model.column("createdAt");
    ColumnSpec updatedAt = model.column("updatedAt");
    ColumnSpec version = model.versionColumn == null ? null : model.columnBySqlName(model.versionColumn);
    List<String> constants = new ArrayList<>();
    List<String> dbDefaults = new ArrayList<>();
    List<String> nullables = new ArrayList<>();
    List<String> nonNullables = new ArrayList<>();
    List<String> required = new ArrayList<>();
    for (ColumnSpec c : columns) {
      constants.add(c.constant);
      if (c.dbDefault) {
        dbDefaults.add(c.constant);
      }
      (c.nullable ? nullables : nonNullables).add(c.constant);
      if (!c.nullable && !c.dbDefault && c != key && c != createdAt && c != updatedAt && c != version) {
        required.add(c.constant);
      }
    }
    wrap("  private final " + list + "<String> columns = " + list + ".of(", constants, ");", "      ");
    wrap("  private final " + list + "<String> dbDefaultColumns = " + list + ".of(", dbDefaults, ");",
        "      ");
    wrap("  private final " + list + "<String> requiredColumns = " + list + ".of(", required, ");",
        "      ");
    String relationsStart = "  private final " + list + "<" + relation + "> relations = " + list
        + ".of(";
    if (relations.isEmpty()) {
      line(relationsStart + ");");
    } else {
      line(relationsStart);
      for (int i = 0; i < relations.size(); i++) {
        RelationSpec r = relations.get(i);
        wrap("      " + relation + "." + r.kind.factory + "(", relationArguments(r),
            i + 1 < relations.size() ? ")," : "));", "          ");
      }
    }
    List<String> countItems = new ArrayList<>();
    for (CountSpec c : counts) {
      countItems.add("new " + relationCount + "(\"" + c.name + "\", \"" + c.relation + "\")");
    }
    lines("  private final " + list + "<" + relationCount + "> counts = " + list + ".of(",
        countItems, ");");
    if (!aggregates.isEmpty()) {
      String relAgg = imports.use(Names.RELATION_AGGREGATE);
      String aggKind = imports.use(Names.AGGREGATE_KIND);
      List<String> aggItems = new ArrayList<>();
      for (AggregateSpec a : aggregates) {
        String vt = imports.use(a.valueType.boxed) + ".class";
        aggItems.add("new " + relAgg + "(\"" + a.name + "\", \"" + a.relation + "\", \""
            + a.column + "\", " + aggKind + "." + a.kind + ", " + vt + ")");
      }
      lines("  private final " + list + "<" + relAgg + "> aggregates = " + list + ".of(",
          aggItems, ");");
    }
    line("");
    line("  private " + metaName + "() {}");

    method("Class<" + self + "> type()", "return " + self + ".class;");
    method("String table()", "return \"" + model.table + "\";");
    method(list + "<String> columns()", "return columns;");
    override("boolean hasColumn(String column)");
    line("    return switch (column) {");
    if (!constants.isEmpty()) {
      wrap("      case ", constants, " -> true;", "          ");
    }
    line("      default -> false;");
    line("    };");
    line("  }");
    method("String keyColumn()", "return " + (key != null ? key.constant : "\"id\"") + ";");
    method(keyType + " keyType()", "return " + keyType + "." + model.keyType + ";");
    method(list + "<String> dbDefaultColumns()", "return dbDefaultColumns;");
    method("@" + nullable + " String createdAtColumn()",
        "return " + (createdAt != null ? createdAt.constant : "null") + ";");
    method("@" + nullable + " String updatedAtColumn()",
        "return " + (updatedAt != null ? updatedAt.constant : "null") + ";");
    if (model.softDeleteColumn != null) {
      ColumnSpec softDelete = model.columnBySqlName(model.softDeleteColumn);
      method("@" + nullable + " String softDeleteColumn()",
          "return " + (softDelete != null ? softDelete.constant : "\"" + model.softDeleteColumn + "\"")
              + ";");
    }
    if (model.versionColumn != null) {
      method("@" + nullable + " String versionColumn()",
          "return " + (version != null ? version.constant : "\"" + model.versionColumn + "\"")
              + ";");
    }

    override("boolean isNullable(String column)");
    line("    return switch (column) {");
    if (!nullables.isEmpty()) {
      wrap("      case ", nullables, " -> true;", "          ");
    }
    wrap("      case ", nonNullables, " -> false;", "          ");
    unknownColumn("column");
    line("    };");
    line("  }");
    method(list + "<String> requiredColumns()", "return requiredColumns;");

    override(self + " map(" + row + " row)");
    line("    return bind(row).map(row);");
    line("  }");

    override(rowMapper + "<" + self + "> bind(" + row + " first)");
    line("    return new " + rowsName + "(first);");
    line("  }");

    override(self + " fromValues(" + values + " values)");
    List<String> reads = new ArrayList<>();
    for (ComponentSpec c : model.components) {
      if (c instanceof ColumnSpec column) {
        String value = "values.get(" + column.constant + ")";
        reads.add(column == key && column.type == ColumnType.LONG
            ? components + ".longOrZero(" + value + ", " + column.constant + ")"
            : convert(column, value, components));
      } else {
        reads.add("null");
      }
    }
    arguments("    return new " + self + "(", reads, ");");
    line("  }");

    method("@" + nullable + " Object key(" + self + " model)",
        "return model." + (key != null ? key.name : "id") + "();");

    override("@" + nullable + " Object value(" + self + " model, String column)");
    line("    return switch (column) {");
    for (ColumnSpec c : columns) {
      line("      case " + c.constant + " -> model." + c.name + "();");
    }
    unknownColumn("column");
    line("    };");
    line("  }");

    override("@" + nullable + " Object get(" + self + " model, String component)");
    line("    return switch (component) {");
    for (ComponentSpec c : model.components) {
      line("      case " + label(c) + " -> model." + c.name() + "();");
    }
    unknownComponent();
    line("    };");
    line("  }");

    override(values + " values(" + self + " model)");
    List<String> pairs = new ArrayList<>();
    for (ColumnSpec c : columns) {
      pairs.add(c.constant + ", model." + c.name + "()");
    }
    arguments("    return " + values + ".of(", pairs, ");");
    line("  }");

    override(self + " with(" + self + " model, String component, @" + nullable + " Object value)");
    line("    return switch (component) {");
    for (ComponentSpec replaced : model.components) {
      List<String> args = new ArrayList<>();
      for (ComponentSpec c : model.components) {
        args.add(c == replaced ? convert(c, "value", components) : "model." + c.name() + "()");
      }
      arguments("      case " + label(replaced) + " -> new " + self + "(", args, ");");
    }
    unknownComponent();
    line("    };");
    line("  }");

    override("void writeJson(" + self + " model, " + jsonWriter + " out)");
    for (ColumnSpec c : columns) {
      if (!c.isSecret()) {
        line("    out.column(" + c.constant + ", model." + c.name + "());");
      }
    }
    for (RelationSpec r : relations) {
      line("    out." + (r.kind.many ? "relations" : "relation") + "("
          + quote(Inflector.snake(r.name)) + ", model." + r.name + "());");
    }
    for (CountSpec c : counts) {
      line("    out.count(" + quote(Inflector.snake(c.name)) + ", model." + c.name + "());");
    }
    for (AggregateSpec a : aggregates) {
      line("    out.aggregate(" + quote(Inflector.snake(a.name)) + ", model." + a.name + "());");
    }
    line("  }");

    boolean hasCustomWrite = false;
    boolean hasEncrypted = false;
    for (ColumnSpec c : columns) {
      hasCustomWrite |= c.hasCustomWrite();
      hasEncrypted |= c.isEncrypted();
    }
    if (hasCustomWrite) {
      method("boolean hasCustomWrite()", "return true;");
      override("@" + nullable + " Object encodeColumn(String column, @" + nullable + " Object value)");
      line("    return switch (column) {");
      for (ColumnSpec c : columns) {
        if (c.type == ColumnType.ENCRYPTED_STRING) {
          line("      case " + c.constant + " -> " + components + ".encodeEncryptedString(value);");
        } else if (c.type == ColumnType.ENCRYPTED_JSON) {
          line("      case " + c.constant + " -> " + components + ".encodeEncryptedJson(value);");
        } else if (c.type == ColumnType.PASSWORD_HASH) {
          line("      case " + c.constant + " -> " + components + ".encodePasswordHash(value);");
        } else if (c.isJson()) {
          line("      case " + c.constant + " -> " + components + ".encodeJson(value);");
        }
      }
      line("      default -> value;");
      line("    };");
      line("  }");
    }
    if (hasEncrypted) {
      override("boolean needsReencrypt(" + self + " model, String column)");
      line("    return switch (column) {");
      for (ColumnSpec c : columns) {
        if (c.isEncrypted()) {
          line("      case " + c.constant + " -> " + components + ".usesPreviousKey(model." + c.name
              + "());");
        }
      }
      line("      default -> false;");
      line("    };");
      line("  }");
    }

    method(list + "<" + relation + "> relations()", "return relations;");
    override("@" + nullable + " " + relation + " relation(String name)");
    if (relations.isEmpty()) {
      line("    return null;");
    } else {
      line("    return switch (name) {");
      for (int i = 0; i < relations.size(); i++) {
        line("      case \"" + relations.get(i).name + "\" -> relations.get(" + i + ");");
      }
      line("      default -> null;");
      line("    };");
    }
    line("  }");
    method(list + "<" + relationCount + "> counts()", "return counts;");
    if (!aggregates.isEmpty()) {
      String relAgg = imports.use(Names.RELATION_AGGREGATE);
      method(list + "<" + relAgg + "> aggregates()", "return aggregates;");
    }
    line("}");
    return file();
  }

  private String rowsSource() {
    claimModelTypes();
    String nullMarked = imports.use(Names.NULL_MARKED);
    String row = imports.use(Names.ROW);
    String rowMapper = imports.use(Names.ROW_MAPPER);
    String components = imports.use(Names.COMPONENTS);
    List<ColumnSpec> columns = model.columns();

    line("/// Reads [" + self + "] rows by column position: `" + metaName + ".bind` makes one for");
    line("/// each result, finding every column once, and [#map] reads each row with no name lookup.");
    line("@" + nullMarked);
    line("final class " + rowsName + " implements " + rowMapper + "<" + self + "> {");
    line("");
    for (ColumnSpec c : columns) {
      line("  private final int " + indexField(c) + ";");
    }
    line("");
    line("  " + rowsName + "(" + row + " first) {");
    for (ColumnSpec c : columns) {
      line("    " + indexField(c) + " = " + components + ".index(first, " + metaName + "."
          + c.constant + ", " + self + ".class);");
    }
    line("  }");

    override(self + " map(" + row + " row)");
    List<String> reads = new ArrayList<>();
    for (ComponentSpec c : model.components) {
      reads.add(c instanceof ColumnSpec column ? read(column, components) : "null");
    }
    arguments("    return new " + self + "(", reads, ");");
    line("  }");
    line("}");
    return file();
  }

  /// The field holding a column's position in the result: `userId` → `userIdIndex`.
  private static String indexField(ColumnSpec c) {
    return c.name + "Index";
  }

  /// The label of a component in a `switch`: the column constant, or the quoted name.
  private static String label(ComponentSpec c) {
    return c instanceof ColumnSpec column ? column.constant : quote(c.name());
  }

  private void unknownColumn(String variable) {
    line("      default -> throw new IllegalArgumentException(");
    line("          \"" + model.simpleName + " has no column '\" + " + variable + " + \"'\");");
  }

  private void unknownComponent() {
    line("      default -> throw new IllegalArgumentException(");
    line("          \"" + model.simpleName + " has no column, relationship or count '\" + component"
        + " + \"'\");");
  }

  /// The header, package, imports and the class written to [#out].
  private String file() {
    StringBuilder file = new StringBuilder(out.length() + 1024);
    file.append("// Generated by tarva-processor from ")
        .append(model.type.getQualifiedName()).append(".\n");
    file.append("// Do not edit: change the record and recompile.\n");
    if (!model.packageName.isEmpty()) {
      file.append("package ").append(model.packageName).append(";\n");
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

  /// The `Row` read of a column by its position, for `<Name>_Rows.map`.
  private String read(ColumnSpec c, String components) {
    return switch (c.type) {
      case ENCRYPTED_STRING -> components
          + (c.nullable ? ".readEncryptedStringOrNull" : ".readEncryptedString")
          + "(row, " + indexField(c) + ", " + metaName + "." + c.constant + ")";
      case ENCRYPTED_JSON -> components
          + (c.nullable ? ".readEncryptedJsonOrNull" : ".readEncryptedJson")
          + "(row, " + indexField(c) + ", " + imports.use(c.encryptedType) + ".class, "
          + metaName + "." + c.constant + ")";
      case PASSWORD_HASH -> components
          + (c.nullable ? ".readPasswordHashOrNull" : ".readPasswordHash")
          + "(row, " + indexField(c) + ")";
      case JSON -> components
          + (c.nullable ? ".readJsonOrNull" : ".readJson")
          + "(row, " + indexField(c) + ", " + imports.use(c.encryptedType) + ".class, "
          + metaName + "." + c.constant + ")";
      case JSON_LIST -> components
          + (c.nullable ? ".readJsonListOrNull" : ".readJsonList")
          + "(row, " + indexField(c) + ", " + imports.use(c.encryptedType) + ".class, "
          + metaName + "." + c.constant + ")";
      case JSON_MAP -> components
          + (c.nullable ? ".readJsonMapOrNull" : ".readJsonMap")
          + "(row, " + indexField(c) + ", " + imports.use(c.encryptedType) + ".class, "
          + metaName + "." + c.constant + ")";
      default -> {
        String getter = c.nullable ? c.type.nullableGetter : c.type.getter;
        String type = c.type == ColumnType.ENUM ? ", " + imports.use(c.enumType) + ".class" : "";
        yield "row." + getter + "(" + indexField(c) + type + ")";
      }
    };
  }

  /// The typed column descriptor field on `<Name>_` (e.g. `Post_.title`, `User_.githubToken`).
  private String typedColumnDeclaration(ColumnSpec c) {
    String fieldName = typedColumnFieldName(c);
    return switch (c.type) {
      case STRING -> "public static final " + imports.use(Names.STRING_COLUMN) + "<" + self + "> "
          + fieldName + " = new " + imports.use(Names.STRING_COLUMN) + "<>(" + c.constant + ");";
      case INSTANT -> "public static final " + imports.use(Names.TEMPORAL_COLUMN) + "<" + self
          + "> " + fieldName + " = new " + imports.use(Names.TEMPORAL_COLUMN) + "<>(" + c.constant
          + ");";
      case ENCRYPTED_STRING, ENCRYPTED_JSON, PASSWORD_HASH ->
          "public static final " + imports.use(Names.ENCRYPTED_COLUMN) + "<" + self + "> "
              + fieldName + " = new " + imports.use(Names.ENCRYPTED_COLUMN) + "<>(" + c.constant
              + ");";
      case BYTES -> "public static final " + imports.use(Names.TYPED_COLUMN) + "<" + self
          + ", byte[]> " + fieldName + " = new " + imports.use(Names.TYPED_COLUMN) + "<>("
          + c.constant + ", byte[].class);";
      case ENUM -> {
        String et = imports.use(c.enumType);
        yield "public static final " + imports.use(Names.TYPED_COLUMN) + "<" + self + ", " + et
            + "> " + fieldName + " = new " + imports.use(Names.TYPED_COLUMN) + "<>(" + c.constant
            + ", " + et + ".class);";
      }
      case JSON -> {
        String jt = imports.use(c.encryptedType);
        yield "public static final " + imports.use(Names.TYPED_COLUMN) + "<" + self + ", " + jt
            + "> " + fieldName + " = new " + imports.use(Names.TYPED_COLUMN) + "<>(" + c.constant
            + ", " + jt + ".class);";
      }
      case JSON_LIST, JSON_MAP ->
          "public static final " + imports.use(Names.TYPED_COLUMN) + "<" + self + ", Object> "
              + fieldName + " = new " + imports.use(Names.TYPED_COLUMN) + "<>(" + c.constant
              + ", Object.class);";
      default -> {
        String bt = imports.use(c.type.boxed);
        yield "public static final " + imports.use(Names.TYPED_COLUMN) + "<" + self + ", " + bt
            + "> " + fieldName + " = new " + imports.use(Names.TYPED_COLUMN) + "<>(" + c.constant
            + ", " + bt + ".class);";
      }
    };
  }

  private static String typedColumnFieldName(ColumnSpec c) {
    String n = c.name;
    if (n.equals(c.constant)
        || n.equals("META")
        || n.equals("columns")
        || n.equals("dbDefaultColumns")
        || n.equals("requiredColumns")
        || n.equals("relations")
        || n.equals("counts")
        || n.equals("aggregates")) {
      return n + "_";
    }
    return n;
  }

  /// The expression `value` converted to the component's type, for `with` and `fromValues`.
  private String convert(ComponentSpec spec, String value, String components) {
    switch (spec) {
      case CountSpec count -> {
        return components + ".intOrNull(" + value + ", \"" + count.name + "\")";
      }
      case AggregateSpec agg -> {
        String nameArg = "\"" + agg.name + "\"";
        return switch (agg.valueType) {
          case LONG -> components + ".longOrNull(" + value + ", " + nameArg + ")";
          case INT -> components + ".intOrNull(" + value + ", " + nameArg + ")";
          case DOUBLE -> components + ".doubleOrNull(" + value + ", " + nameArg + ")";
          case BOOLEAN -> components + ".boolOrNull(" + value + ", " + nameArg + ")";
          case DECIMAL -> components + ".decimalOrNull(" + value + ", " + nameArg + ")";
          default -> components + ".nullable(" + value + ", "
              + imports.use(agg.valueType.boxed) + ".class, " + nameArg + ")";
        };
      }
      case RelationSpec r -> {
        String type = imports.use(r.related);
        return components + (r.kind.many ? ".list(" : ".nullable(") + value + ", " + type
            + ".class, \"" + r.name + "\")";
      }
      case ColumnSpec c -> {
        String suffix = c.nullable ? "OrNull" : "Value";
        String args = "(" + value + ", " + c.constant + ")";
        return switch (c.type) {
          case LONG -> components + ".long" + suffix + args;
          case INT -> components + ".int" + suffix + args;
          case DOUBLE -> components + ".double" + suffix + args;
          case BOOLEAN -> components + ".bool" + suffix + args;
          case DECIMAL -> components + ".decimal" + suffix + args;
          case ENUM -> components + (c.nullable ? ".enumOrNull" : ".enumValue") + "(" + value
              + ", " + imports.use(c.enumType) + ".class, " + c.constant + ")";
          case ENCRYPTED_STRING -> components
              + (c.nullable ? ".encryptedStringOrNull" : ".encryptedString") + args;
          case ENCRYPTED_JSON -> components
              + (c.nullable ? ".encryptedJsonOrNull" : ".encryptedJson") + "(" + value + ", "
              + imports.use(c.encryptedType) + ".class, " + c.constant + ")";
          case PASSWORD_HASH -> components + ".passwordHash" + suffix + args;
          case JSON -> components + (c.nullable ? ".nullable" : ".required") + "(" + value + ", "
              + imports.use(c.encryptedType) + ".class, " + c.constant + ")";
          case JSON_LIST -> components + (c.nullable ? ".jsonListOrNull" : ".jsonList") + "("
              + value + ", " + imports.use(c.encryptedType) + ".class, " + c.constant + ")";
          case JSON_MAP -> components + (c.nullable ? ".jsonMapOrNull" : ".jsonMap") + "("
              + value + ", " + imports.use(c.encryptedType) + ".class, " + c.constant + ")";
          default -> components + (c.nullable ? ".nullable" : ".required") + "(" + value + ", "
              + (c.type == ColumnType.BYTES ? "byte[]" : imports.use(c.type.boxed)) + ".class, "
              + c.constant + ")";
        };
      }
    }
  }

  /// The arguments of the `Relation` factory for `r`, in its parameter order.
  private List<String> relationArguments(RelationSpec r) {
    List<String> args = new ArrayList<>();
    args.add(quote(r.name));
    args.add(imports.use(r.related) + ".class");
    switch (r.kind) {
      case BELONGS_TO -> {
        args.add(quote(r.localKey));
        args.add(quote(r.relatedKey));
      }
      case HAS_ONE, HAS_MANY -> {
        args.add(quote(r.relatedKey));
        args.add(quote(r.localKey));
      }
      case BELONGS_TO_MANY -> {
        args.add(quote(r.table));
        args.add(quote(r.parentColumn));
        args.add(quote(r.relatedColumn));
        args.add(quote(r.localKey));
        args.add(quote(r.relatedKey));
      }
      case MORPH_ONE, MORPH_MANY -> {
        args.add(quote(r.morphTypeColumn));
        args.add(quote(r.morphTypeValue));
        args.add(quote(r.relatedKey));
        args.add(quote(r.localKey));
      }
      case MORPH_TO_MANY -> {
        args.add(quote(r.table));
        args.add(quote(r.morphTypeColumn));
        args.add(quote(r.morphTypeValue));
        args.add(quote(r.parentColumn));
        args.add(quote(r.relatedColumn));
        args.add(quote(r.localKey));
        args.add(quote(r.relatedKey));
      }
      case HAS_ONE_THROUGH, HAS_MANY_THROUGH -> {
        args.add(imports.use(r.through) + ".class");
        args.add(quote(r.table));
        args.add(quote(r.parentColumn));
        args.add(quote(r.relatedKey));
        args.add(quote(r.localKey));
        args.add(quote(r.relatedColumn));
      }
    }
    return args;
  }

  private static String quote(String s) {
    return "\"" + s + "\"";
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
    String indent = " ".repeat(indentOf(start) + 4);
    for (int i = 0; i < items.size(); i++) {
      line(indent + items.get(i) + (i + 1 < items.size() ? "," : end));
    }
  }

  /// Constructor and method arguments: on one line when they fit, else one per line.
  private void arguments(String start, List<String> items, String end) {
    String oneLine = start + String.join(", ", items) + end;
    if (oneLine.length() <= WIDTH) {
      line(oneLine);
    } else {
      lines(start, items, end);
    }
  }

  /// `start`, the items separated by `, ` and wrapped before [#WIDTH] columns with `indent` on
  /// each continuation line, then `end`.
  private void wrap(String start, List<String> items, String end, String indent) {
    StringBuilder current = new StringBuilder(start);
    boolean first = true;
    for (int i = 0; i < items.size(); i++) {
      String piece = items.get(i) + (i + 1 < items.size() ? "," : end);
      if (!first && current.length() + 1 + piece.length() > WIDTH) {
        line(current.toString());
        current.setLength(0);
        current.append(indent).append(piece);
      } else {
        current.append(first ? "" : " ").append(piece);
      }
      first = false;
    }
    if (items.isEmpty()) {
      current.append(end);
    }
    line(current.toString());
  }

  private static int indentOf(String s) {
    int n = 0;
    while (n < s.length() && s.charAt(n) == ' ') {
      n++;
    }
    return n;
  }

  private void line(String s) {
    out.append(s).append('\n');
  }
}
