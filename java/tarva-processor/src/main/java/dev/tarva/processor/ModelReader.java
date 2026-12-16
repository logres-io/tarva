package dev.tarva.processor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;

/// Reads a `@Model` record into a [ModelSpec], reporting each problem as a compile error on the
/// offending component (or on the record when no component is to blame).
final class ModelReader {

  private static final String SUPPORTED_TYPES = "use long, int, boolean, double, their boxes, "
      + "String, BigDecimal, Instant, LocalDate, LocalDateTime, UUID, byte[], Encrypted<T>, "
      + "PasswordHash or an enum";

  private final Elements elements;
  private final Messager messager;
  private boolean failed;

  ModelReader(ProcessingEnvironment env) {
    this.elements = env.getElementUtils();
    this.messager = env.getMessager();
  }

  /// The checked model, or null when an error was reported.
  ModelSpec read(Element element) {
    failed = false;
    if (element.getKind() != ElementKind.RECORD) {
      error(element, "@Model goes on a record: declare " + element.getSimpleName() + " as a record");
      return null;
    }
    TypeElement type = (TypeElement) element;
    String simpleName = type.getSimpleName().toString();
    if (type.getNestingKind() != NestingKind.TOP_LEVEL) {
      error(type, "@Model record " + simpleName + " must be top-level: move it to its own file");
    }
    if (!type.getTypeParameters().isEmpty()) {
      error(type, "@Model record " + simpleName + " cannot be generic: remove its type parameters");
    }
    String table = Mirrors.string(elements, Mirrors.find(type, Names.MODEL), "table");
    if (table.isEmpty()) {
      table = Inflector.tableName(simpleName);
    } else if (!isName(table)) {
      error(type, "'" + table + "' is not a valid table name: use letters, digits and _");
    }

    List<? extends RecordComponentElement> elementsOf = type.getRecordComponents();
    ComponentSpec[] specs = new ComponentSpec[elementsOf.size()];
    Map<String, String> columnOwners = new LinkedHashMap<>();
    String keyColumn = null;
    String keyType = "LONG";
    for (int i = 0; i < specs.length; i++) {
      RecordComponentElement c = elementsOf.get(i);
      List<RelationKind> kinds = relationKinds(c);
      boolean hasCount = Mirrors.has(c, Names.COUNT);
      boolean hasAgg = hasAggregateAnnotation(c);
      if (kinds.size() > 1) {
        error(c, "'" + c.getSimpleName() + "' has more than one relationship annotation: keep one");
      } else if (kinds.isEmpty()) {
        if (hasCount && hasAgg) {
          error(c, "'" + c.getSimpleName() + "' cannot combine @Count with another aggregate annotation");
        } else if (hasCount) {
          specs[i] = count(c);
        } else if (hasAgg) {
          specs[i] = aggregate(c);
        } else {
          specs[i] = column(c, columnOwners);
          if (specs[i] instanceof ColumnSpec column && column.name.equals("id")) {
            keyColumn = column.column;
            if (column.type == ColumnType.UUID) {
              keyType = "UUID";
            } else if (column.type == ColumnType.STRING && Mirrors.has(c, Names.ULID_KEY)) {
              keyType = "ULID";
            } else {
              keyType = "LONG";
            }
          }
        }
      } else if (hasCount || hasAgg) {
        error(c, "'" + c.getSimpleName() + "' cannot be both an aggregate and a relationship: keep one");
      } else if (Mirrors.has(c, Names.COLUMN) || Mirrors.has(c, Names.DB_DEFAULT)) {
        error(c, "@Column and @DbDefault apply to columns, not to relationship '"
            + c.getSimpleName() + "'");
      } else if (Mirrors.has(c, Names.JSON_COLUMN)) {
        error(c, "@JsonColumn applies to columns, not to relationship '"
            + c.getSimpleName() + "'");
      }
    }
    boolean hasId = false;
    for (RecordComponentElement c : elementsOf) {
      hasId |= c.getSimpleName().contentEquals("id");
    }
    if (!hasId) {
      error(type, "@Model record " + simpleName + " needs an 'id' component: add `long id` or `UUID id`");
    }
    if (keyColumn == null) {
      keyColumn = "id";
    }

    Set<String> ownColumns = columnOwners.keySet();
    Set<String> relationNames = new HashSet<>();
    for (int i = 0; i < specs.length; i++) {
      RecordComponentElement c = elementsOf.get(i);
      List<RelationKind> kinds = relationKinds(c);
      if (kinds.size() == 1 && !Mirrors.has(c, Names.COUNT) && !hasAggregateAnnotation(c)) {
        specs[i] = relation(type, c, kinds.get(0), keyColumn, ownColumns);
        relationNames.add(c.getSimpleName().toString());
      }
    }
    checkCounts(type, elementsOf, specs, relationNames);
    checkAggregates(type, elementsOf, specs, relationNames);
    checkNames(elementsOf, specs);
    String softDeleteColumn = checkSoftDeletes(type, elementsOf, specs);
    String versionColumn = checkVersion(elementsOf, specs);
    if (failed) {
      return null;
    }
    List<ComponentSpec> components = new ArrayList<>();
    Collections.addAll(components, specs);
    return new ModelSpec(
        type, packageOf(type), table, keyColumn, keyType, softDeleteColumn, versionColumn,
        components);
  }

  private String checkVersion(
      List<? extends RecordComponentElement> elementsOf, ComponentSpec[] specs) {
    String found = null;
    for (int i = 0; i < elementsOf.size(); i++) {
      RecordComponentElement c = elementsOf.get(i);
      if (!Mirrors.has(c, Names.VERSION)) {
        continue;
      }
      if (!(specs[i] instanceof ColumnSpec col)) {
        error(c, "@Version applies only to a column component");
        continue;
      }
      if (col.name.equals("id") || col.name.equals("createdAt") || col.name.equals("updatedAt")) {
        error(c, "@Version cannot be placed on '" + col.name + "'");
        continue;
      }
      if (col.nullable || (col.type != ColumnType.LONG && col.type != ColumnType.INT)) {
        error(c, "@Version column '" + col.column + "' must be a non-nullable long or int");
        continue;
      }
      if (found != null) {
        error(c, "a @Model record may have at most one @Version column");
        continue;
      }
      found = col.column;
    }
    return found;
  }

  private String checkSoftDeletes(
      TypeElement type, List<? extends RecordComponentElement> elementsOf, ComponentSpec[] specs) {
    AnnotationMirror sd = Mirrors.find(type, Names.SOFT_DELETES);
    if (sd == null) {
      return null;
    }
    String column = Mirrors.string(elements, sd, "column");
    if (column.isEmpty()) {
      column = "deleted_at";
    } else if (!isName(column)) {
      error(type, "'" + column + "' is not a valid @SoftDeletes column name: use letters, digits and _");
      return null;
    }
    for (int i = 0; i < specs.length; i++) {
      if (specs[i] instanceof ColumnSpec col && col.column.equals(column)) {
        if (col.type != ColumnType.INSTANT || !col.nullable) {
          error(elementsOf.get(i), "@SoftDeletes column '" + column
              + "' must be a @Nullable Instant");
        }
        return column;
      }
    }
    error(type, "@SoftDeletes on " + type.getSimpleName()
        + " needs a @Nullable Instant column '" + column + "'");
    return null;
  }

  private CountSpec count(RecordComponentElement c) {
    String name = c.getSimpleName().toString();
    if (!isType(c.asType(), "java.lang.Integer") || !isNullable(c)) {
      error(c, "@Count goes on a @Nullable Integer: declare '" + name + "' as @Nullable Integer");
    }
    if (Mirrors.has(c, Names.COLUMN) || Mirrors.has(c, Names.DB_DEFAULT)) {
      error(c, "@Column and @DbDefault apply to columns, not to count '" + name + "'");
    }
    return new CountSpec(name, Mirrors.string(elements, Mirrors.find(c, Names.COUNT), "value"));
  }

  private static boolean hasAggregateAnnotation(Element c) {
    return Mirrors.has(c, Names.SUM)
        || Mirrors.has(c, Names.AVG)
        || Mirrors.has(c, Names.MIN)
        || Mirrors.has(c, Names.MAX)
        || Mirrors.has(c, Names.EXISTS);
  }

  private AggregateSpec aggregate(RecordComponentElement c) {
    String name = c.getSimpleName().toString();
    String kind = null;
    AnnotationMirror mirror = null;
    int found = 0;
    if (Mirrors.has(c, Names.SUM)) { kind = "SUM"; mirror = Mirrors.find(c, Names.SUM); found++; }
    if (Mirrors.has(c, Names.AVG)) { kind = "AVG"; mirror = Mirrors.find(c, Names.AVG); found++; }
    if (Mirrors.has(c, Names.MIN)) { kind = "MIN"; mirror = Mirrors.find(c, Names.MIN); found++; }
    if (Mirrors.has(c, Names.MAX)) { kind = "MAX"; mirror = Mirrors.find(c, Names.MAX); found++; }
    if (Mirrors.has(c, Names.EXISTS)) { kind = "EXISTS"; mirror = Mirrors.find(c, Names.EXISTS); found++; }
    if (found > 1) {
      error(c, "'" + name + "' has more than one aggregate annotation: keep one");
    }
    if (Mirrors.has(c, Names.COLUMN) || Mirrors.has(c, Names.DB_DEFAULT) || Mirrors.has(c, Names.JSON_COLUMN)) {
      error(c, "@Column, @DbDefault and @JsonColumn apply to columns, not to aggregate '" + name + "'");
    }
    String relation = kind.equals("EXISTS")
        ? Mirrors.string(elements, mirror, "value")
        : Mirrors.string(elements, mirror, "relation");
    String col = kind.equals("EXISTS") ? "" : Mirrors.string(elements, mirror, "column");
    if (!kind.equals("EXISTS") && !isName(col)) {
      error(c, "'" + col + "' is not a valid column name for @" + kind);
    }
    TypeMirror type = c.asType();
    ColumnType valueType = columnType(type);
    if (!isNullable(c) || type.getKind().isPrimitive()) {
      error(c, "aggregate '" + name + "' must be @Nullable (and boxed, not primitive)");
    } else if (kind.equals("EXISTS")) {
      if (valueType != ColumnType.BOOLEAN) {
        error(c, "@Exists goes on a @Nullable Boolean: declare '" + name + "' as @Nullable Boolean");
      }
    } else if (kind.equals("SUM")) {
      if (valueType != ColumnType.DECIMAL && valueType != ColumnType.LONG
          && valueType != ColumnType.INT && valueType != ColumnType.DOUBLE) {
        error(c, "@Sum goes on @Nullable BigDecimal, Long, Integer, or Double");
      }
    } else if (kind.equals("AVG")) {
      if (valueType != ColumnType.DOUBLE && valueType != ColumnType.DECIMAL) {
        error(c, "@Avg goes on @Nullable Double or BigDecimal");
      }
    } else {
      if (valueType != ColumnType.DECIMAL && valueType != ColumnType.LONG
          && valueType != ColumnType.INT && valueType != ColumnType.DOUBLE
          && valueType != ColumnType.INSTANT && valueType != ColumnType.LOCAL_DATE
          && valueType != ColumnType.LOCAL_DATE_TIME && valueType != ColumnType.STRING) {
        error(c, "@" + kind + " goes on a @Nullable scalar numeric, temporal, or String type");
      }
    }
    return new AggregateSpec(
        name, relation, col, kind, valueType == null ? ColumnType.STRING : valueType);
  }

  private void checkAggregates(
      TypeElement type,
      List<? extends RecordComponentElement> elementsOf,
      ComponentSpec[] specs,
      Set<String> relationNames) {
    Map<String, String> seen = new HashMap<>();
    for (int i = 0; i < specs.length; i++) {
      if (!(specs[i] instanceof AggregateSpec agg)) {
        continue;
      }
      if (!relationNames.contains(agg.relation)) {
        List<String> names = new ArrayList<>(relationNames);
        Collections.sort(names);
        error(elementsOf.get(i), "@" + agg.kind + " names '" + agg.relation
            + "', which is not a relationship of " + type.getSimpleName()
            + (names.isEmpty() ? ": add the relationship" : ": use one of " + names));
      }
      String key = agg.kind + ":" + agg.relation + ":" + agg.column;
      String other = seen.putIfAbsent(key, agg.name);
      if (other != null) {
        error(elementsOf.get(i), "duplicate @" + agg.kind + " for '" + agg.relation
            + "' (already on '" + other + "')");
      }
    }
  }

  private ColumnSpec column(RecordComponentElement c, Map<String, String> columnOwners) {
    String name = c.getSimpleName().toString();
    AnnotationMirror columnAnnotation = Mirrors.find(c, Names.COLUMN);
    String column = columnAnnotation != null
        ? Mirrors.string(elements, columnAnnotation, "value")
        : Inflector.snake(name);
    if (!isName(column)) {
      error(c, "'" + column + "' is not a valid column name: use letters, digits and _");
    }
    TypeMirror type = c.asType();
    boolean primitive = type.getKind().isPrimitive();
    boolean nullable = isNullable(c);
    boolean jsonCol = Mirrors.has(c, Names.JSON_COLUMN);
    ColumnType columnType;
    TypeElement enumType = null;
    TypeElement encryptedType = null;
    if (jsonCol) {
      if (primitive) {
        error(c, "@JsonColumn cannot be used on primitive '" + name + "'");
        columnType = ColumnType.STRING;
      } else if (type.getKind() != TypeKind.DECLARED) {
        error(c, "@JsonColumn on '" + name + "' requires a class, record, List<T>, or Map<String, V>");
        columnType = ColumnType.STRING;
      } else {
        DeclaredType dt = (DeclaredType) type;
        TypeElement raw = (TypeElement) dt.asElement();
        String qn = raw.getQualifiedName().toString();
        if (qn.equals(Names.LIST)) {
          TypeMirror elem = listElement(type);
          if (elem == null) {
            error(c, "@JsonColumn List on '" + name + "' needs a concrete element type List<T>");
            columnType = ColumnType.STRING;
          } else {
            columnType = ColumnType.JSON_LIST;
            encryptedType = (TypeElement) ((DeclaredType) elem).asElement();
          }
        } else if (qn.equals(Names.MAP)) {
          List<? extends TypeMirror> args = dt.getTypeArguments();
          if (args.size() != 2 || !isType(args.get(0), "java.lang.String")
              || args.get(1).getKind() != TypeKind.DECLARED) {
            error(c, "@JsonColumn Map on '" + name + "' must be Map<String, V> with concrete V");
            columnType = ColumnType.STRING;
          } else {
            columnType = ColumnType.JSON_MAP;
            encryptedType = (TypeElement) ((DeclaredType) args.get(1)).asElement();
          }
        } else if (!dt.getTypeArguments().isEmpty()) {
          error(c, "@JsonColumn on '" + name + "' supports concrete types, List<T>, or Map<String, V>");
          columnType = ColumnType.STRING;
        } else {
          columnType = ColumnType.JSON;
          encryptedType = raw;
        }
      }
    } else {
      columnType = columnType(type);
      enumType = columnType == ColumnType.ENUM
          ? (TypeElement) ((DeclaredType) type).asElement()
          : null;
      encryptedType = columnType == ColumnType.ENCRYPTED_JSON
          ? encryptedPayloadType(type)
          : null;
    }
    if (columnType == null) {
      error(c, "unsupported column type " + typeName(type) + " for '" + name + "': " + SUPPORTED_TYPES
          + ", or mark it as a relationship");
    } else if (primitive && nullable) {
      error(c, "'" + name + "' cannot be @Nullable because " + typeName(type) + " is primitive: use "
          + columnType.boxed.substring("java.lang.".length()));
    } else if (columnType == ColumnType.BYTES && !nullable
        && Mirrors.has(((ArrayType) type).getComponentType(), Names.NULLABLE)) {
      error(c, "write a nullable byte array as `byte @Nullable []`");
    }
    boolean isUlidId =
        name.equals("id") && columnType == ColumnType.STRING && Mirrors.has(c, Names.ULID_KEY);
    if (name.equals("id") && type.getKind() != TypeKind.LONG && columnType != ColumnType.UUID
        && !isUlidId) {
      error(c, "'id' must be long or UUID, not " + typeName(type));
    }
    if ((name.equals("createdAt") || name.equals("updatedAt")) && columnType != ColumnType.INSTANT) {
      error(c, "'" + name + "' must be an Instant: the framework sets it on create"
          + (name.equals("updatedAt") ? " and update" : ""));
    }
    String owner = columnOwners.putIfAbsent(column, name);
    if (owner != null) {
      error(c, "column '" + column + "' is already mapped by '" + owner
          + "': give one of them another @Column");
    }
    return new ColumnSpec(
        name, column, columnType == null ? ColumnType.STRING : columnType, primitive, nullable,
        Mirrors.has(c, Names.DB_DEFAULT), enumType, encryptedType);
  }

  private RelationSpec relation(
      TypeElement owner,
      RecordComponentElement c,
      RelationKind kind,
      String keyColumn,
      Set<String> ownColumns) {
    String name = c.getSimpleName().toString();
    String annotation = "@" + kind.simpleName;
    TypeMirror type = c.asType();
    TypeMirror relatedType;
    if (kind.many) {
      relatedType = listElement(type);
      if (relatedType == null) {
        error(c, annotation + " needs a List of a @Model record: declare '" + name
            + "' as @Nullable List<Model>");
        return null;
      }
    } else if (listElement(type) != null || isList(type)) {
      error(c, annotation + " holds one model, not a List: use @HasMany or @BelongsToMany");
      return null;
    } else {
      relatedType = type;
    }
    if (relatedType.getKind() != TypeKind.DECLARED
        || !Mirrors.has(((DeclaredType) relatedType).asElement(), Names.MODEL)) {
      error(c, typeName(relatedType) + " is not a @Model record: annotate it with @Model");
      return null;
    }
    if (!isNullable(c)) {
      error(c, "relationship '" + name + "' must be @Nullable: it is null until loaded");
    }
    RelatedModel related = related((TypeElement) ((DeclaredType) relatedType).asElement());
    String ownerName = owner.getSimpleName().toString();
    String relatedName = related.type.getSimpleName().toString();
    AnnotationMirror mirror = Mirrors.find(c, kind.annotation);
    String ownSnake = Inflector.snake(ownerName);
    return switch (kind) {
      case BELONGS_TO -> {
        String foreignKey = option(c, mirror, "foreignKey", Inflector.snake(name) + "_id");
        String ownerKey = option(c, mirror, "ownerKey", related.keyColumn);
        if (!ownColumns.contains(foreignKey)) {
          error(c, "@BelongsTo foreign key '" + foreignKey + "' is not a column of " + ownerName
              + ": add a component for it or set foreignKey");
        }
        requireColumn(c, related, "owner key", ownerKey, "ownerKey");
        yield new RelationSpec(name, kind, related.type, foreignKey, ownerKey, null, null, null);
      }
      case HAS_ONE, HAS_MANY -> {
        String foreignKey = option(c, mirror, "foreignKey", ownSnake + "_id");
        String localKey = option(c, mirror, "localKey", keyColumn);
        requireOwnColumn(c, ownerName, ownColumns, localKey);
        if (!related.columns.contains(foreignKey)) {
          error(c, annotation + " foreign key '" + foreignKey + "' is not a column of "
              + relatedName + ": add it to " + relatedName + " or set foreignKey");
        }
        yield new RelationSpec(name, kind, related.type, localKey, foreignKey, null, null, null);
      }
      case BELONGS_TO_MANY -> {
        String parentDefault = ownSnake + "_id";
        String relatedDefault = related.snakeName + "_id";
        String parentColumn = option(c, mirror, "parentColumn", parentDefault);
        String relatedColumn = option(c, mirror, "relatedColumn", relatedDefault);
        if (parentColumn.equals(relatedColumn)) {
          error(c, "@BelongsToMany pivot columns are both '" + parentColumn
              + "': set parentColumn and relatedColumn");
        }
        String table = option(c, mirror, "table", ownSnake.compareTo(related.snakeName) <= 0
            ? ownSnake + "_" + related.snakeName
            : related.snakeName + "_" + ownSnake);
        String localKey = option(c, mirror, "localKey", keyColumn);
        String relatedKey = option(c, mirror, "relatedKey", related.keyColumn);
        requireOwnColumn(c, ownerName, ownColumns, localKey);
        requireColumn(c, related, "related key", relatedKey, "relatedKey");
        yield new RelationSpec(
            name, kind, related.type, localKey, relatedKey, table, parentColumn, relatedColumn);
      }
      case MORPH_ONE, MORPH_MANY -> {
        String morphName = Mirrors.string(elements, mirror, "name");
        if (!isName(morphName)) {
          error(c, annotation + " name '" + morphName
              + "' is not a valid name: use letters, digits and _");
          yield null;
        }
        String morphTypeColumn = morphName + "_type";
        String foreignKey = morphName + "_id";
        String morphTypeValue = Mirrors.string(elements, mirror, "type");
        if (morphTypeValue.isEmpty()) {
          morphTypeValue = ownSnake;
        }
        String localKey = option(c, mirror, "localKey", keyColumn);
        requireOwnColumn(c, ownerName, ownColumns, localKey);
        if (!related.columns.contains(morphTypeColumn)) {
          error(c, annotation + " morph type column '" + morphTypeColumn + "' is not a column of "
              + relatedName + ": add it to " + relatedName);
        }
        if (!related.columns.contains(foreignKey)) {
          error(c, annotation + " morph id column '" + foreignKey + "' is not a column of "
              + relatedName + ": add it to " + relatedName);
        }
        yield new RelationSpec(
            name, kind, related.type, localKey, foreignKey, null, null, null,
            morphTypeColumn, morphTypeValue, null);
      }
      case MORPH_TO_MANY -> {
        String morphName = Mirrors.string(elements, mirror, "name");
        if (!isName(morphName)) {
          error(c, "@MorphToMany name '" + morphName
              + "' is not a valid name: use letters, digits and _");
          yield null;
        }
        String morphTypeColumn = morphName + "_type";
        String parentColumn = morphName + "_id";
        String table = option(c, mirror, "table", Inflector.plural(morphName));
        String morphTypeValue = Mirrors.string(elements, mirror, "type");
        if (morphTypeValue.isEmpty()) {
          morphTypeValue = ownSnake;
        }
        String relatedColumn = option(c, mirror, "relatedColumn", related.snakeName + "_id");
        String localKey = option(c, mirror, "localKey", keyColumn);
        String relatedKey = option(c, mirror, "relatedKey", related.keyColumn);
        requireOwnColumn(c, ownerName, ownColumns, localKey);
        requireColumn(c, related, "related key", relatedKey, "relatedKey");
        yield new RelationSpec(
            name, kind, related.type, localKey, relatedKey, table, parentColumn, relatedColumn,
            morphTypeColumn, morphTypeValue, null);
      }
      case HAS_ONE_THROUGH, HAS_MANY_THROUGH -> {
        TypeMirror throughMirror = Mirrors.type(elements, mirror, "through");
        if (throughMirror == null
            || throughMirror.getKind() != TypeKind.DECLARED
            || !Mirrors.has(((DeclaredType) throughMirror).asElement(), Names.MODEL)) {
          error(c, annotation + " through must be a @Model record");
          yield null;
        }
        TypeElement throughElem = (TypeElement) ((DeclaredType) throughMirror).asElement();
        RelatedModel throughModel = related(throughElem);
        String throughTable =
            Mirrors.string(elements, Mirrors.find(throughElem, Names.MODEL), "table");
        if (throughTable.isEmpty()) {
          throughTable = Inflector.tableName(throughElem.getSimpleName().toString());
        }
        String firstKey = option(c, mirror, "firstKey", ownSnake + "_id");
        String secondKey = option(c, mirror, "secondKey", throughModel.snakeName + "_id");
        String localKey = option(c, mirror, "localKey", keyColumn);
        String secondLocalKey = option(c, mirror, "secondLocalKey", throughModel.keyColumn);
        requireOwnColumn(c, ownerName, ownColumns, localKey);
        requireColumn(c, throughModel, "first key", firstKey, "firstKey");
        requireColumn(c, throughModel, "second local key", secondLocalKey, "secondLocalKey");
        requireColumn(c, related, "second key", secondKey, "secondKey");
        yield new RelationSpec(
            name, kind, related.type, localKey, secondKey, throughTable, firstKey, secondLocalKey,
            null, null, throughElem);
      }
    };
  }

  private void requireOwnColumn(
      RecordComponentElement c, String ownerName, Set<String> ownColumns, String localKey) {
    if (!ownColumns.contains(localKey)) {
      error(c, "local key '" + localKey + "' is not a column of " + ownerName + ": set localKey");
    }
  }

  private void requireColumn(
      RecordComponentElement c, RelatedModel related, String what, String column, String option) {
    if (!related.columns.contains(column)) {
      error(c, what + " '" + column + "' is not a column of " + related.type.getSimpleName()
          + ": set " + option);
    }
  }

  /// An annotation option, or `fallback` when it is empty.
  private String option(Element c, AnnotationMirror mirror, String member, String fallback) {
    String value = Mirrors.string(elements, mirror, member);
    if (value.isEmpty()) {
      return fallback;
    }
    if (!isName(value)) {
      error(c, member + " '" + value + "' is not a valid name: use letters, digits and _");
    }
    return value;
  }

  private void checkCounts(
      TypeElement type,
      List<? extends RecordComponentElement> elementsOf,
      ComponentSpec[] specs,
      Set<String> relationNames) {
    Map<String, String> counted = new HashMap<>();
    for (int i = 0; i < specs.length; i++) {
      if (!(specs[i] instanceof CountSpec count)) {
        continue;
      }
      if (!relationNames.contains(count.relation)) {
        List<String> names = new ArrayList<>(relationNames);
        Collections.sort(names);
        error(elementsOf.get(i), "@Count names '" + count.relation + "', which is not a "
            + "relationship of " + type.getSimpleName()
            + (names.isEmpty() ? ": add the relationship" : ": use one of " + names));
      }
      String other = counted.putIfAbsent(count.relation, count.name);
      if (other != null) {
        error(elementsOf.get(i), "'" + count.relation + "' is already counted by '" + other
            + "': keep one @Count per relationship");
      }
    }
  }

  /// Columns, relationships and counts share one namespace in `with`, and column constants
  /// share the generated class with `META`.
  private void checkNames(List<? extends RecordComponentElement> elementsOf, ComponentSpec[] specs) {
    Map<String, String> labels = new HashMap<>();
    Map<String, String> constants = new HashMap<>();
    for (int i = 0; i < specs.length; i++) {
      ComponentSpec spec = specs[i];
      RecordComponentElement c = elementsOf.get(i);
      if (spec == null) {
        continue;
      }
      String label = spec instanceof ColumnSpec column ? column.column : spec.name();
      String other = labels.putIfAbsent(label, spec.name());
      if (other != null && !(spec instanceof ColumnSpec)) {
        error(c, "'" + label + "' is also the column of '" + other + "': rename one of them");
      }
      if (spec instanceof ColumnSpec column && isName(column.column)) {
        if (column.constant.equals("META") || !SourceVersion.isName(column.constant)) {
          error(c, "column '" + column.column + "' would be the constant " + column.constant
              + ", which the generated class cannot have: map it with @Column");
        } else {
          String clash = constants.putIfAbsent(column.constant, column.column);
          if (clash != null && !clash.equals(column.column)) {
            error(c, "columns '" + clash + "' and '" + column.column + "' both make the constant "
                + column.constant + ": rename one with @Column");
          }
        }
      }
    }
  }

  /// The columns and key of a related model, read silently: its own errors are reported when
  /// it is processed.
  private RelatedModel related(TypeElement type) {
    String key = "id";
    Set<String> columns = new HashSet<>();
    for (RecordComponentElement c : type.getRecordComponents()) {
      if (!relationKinds(c).isEmpty() || Mirrors.has(c, Names.COUNT) || hasAggregateAnnotation(c)) {
        continue;
      }
      AnnotationMirror columnAnnotation = Mirrors.find(c, Names.COLUMN);
      String column = columnAnnotation != null
          ? Mirrors.string(elements, columnAnnotation, "value")
          : Inflector.snake(c.getSimpleName().toString());
      columns.add(column);
      if (c.getSimpleName().contentEquals("id")) {
        key = column;
      }
    }
    return new RelatedModel(type, key, columns);
  }

  private static List<RelationKind> relationKinds(Element c) {
    List<RelationKind> kinds = new ArrayList<>(1);
    for (RelationKind kind : RelationKind.values()) {
      if (Mirrors.has(c, kind.annotation)) {
        kinds.add(kind);
      }
    }
    return kinds;
  }

  private ColumnType columnType(TypeMirror type) {
    switch (type.getKind()) {
      case LONG:
        return ColumnType.LONG;
      case INT:
        return ColumnType.INT;
      case BOOLEAN:
        return ColumnType.BOOLEAN;
      case DOUBLE:
        return ColumnType.DOUBLE;
      case ARRAY:
        return ((ArrayType) type).getComponentType().getKind() == TypeKind.BYTE
            ? ColumnType.BYTES
            : null;
      case DECLARED:
        Element element = ((DeclaredType) type).asElement();
        if (element.getKind() == ElementKind.ENUM) {
          return ColumnType.ENUM;
        }
        String name = ((TypeElement) element).getQualifiedName().toString();
        if (name.equals(Names.ENCRYPTED)) {
          List<? extends TypeMirror> args = ((DeclaredType) type).getTypeArguments();
          if (args.size() != 1 || args.get(0).getKind() != TypeKind.DECLARED) {
            return null;
          }
          TypeElement payload = (TypeElement) ((DeclaredType) args.get(0)).asElement();
          return payload.getQualifiedName().contentEquals("java.lang.String")
              ? ColumnType.ENCRYPTED_STRING
              : ColumnType.ENCRYPTED_JSON;
        }
        for (ColumnType t : ColumnType.values()) {
          if (name.equals(t.boxed)) {
            return t;
          }
        }
        return null;
      default:
        return null;
    }
  }

  private static TypeElement encryptedPayloadType(TypeMirror type) {
    List<? extends TypeMirror> args = ((DeclaredType) type).getTypeArguments();
    return (TypeElement) ((DeclaredType) args.get(0)).asElement();
  }

  /// The element type of a `List<E>` with a declared `E`, or null.
  private TypeMirror listElement(TypeMirror type) {
    if (!isList(type)) {
      return null;
    }
    List<? extends TypeMirror> args = ((DeclaredType) type).getTypeArguments();
    return args.size() == 1 && args.get(0).getKind() == TypeKind.DECLARED ? args.get(0) : null;
  }

  private boolean isList(TypeMirror type) {
    return isType(type, Names.LIST);
  }

  private static boolean isType(TypeMirror type, String qualifiedName) {
    return type.getKind() == TypeKind.DECLARED
        && ((TypeElement) ((DeclaredType) type).asElement())
            .getQualifiedName().contentEquals(qualifiedName);
  }

  /// The simple name of a type, without its annotations: `Long`, `int`, `byte[]`.
  private static String typeName(TypeMirror type) {
    return switch (type.getKind()) {
      case DECLARED -> ((DeclaredType) type).asElement().getSimpleName().toString();
      case ARRAY -> typeName(((ArrayType) type).getComponentType()) + "[]";
      default -> type.getKind().isPrimitive()
          ? type.getKind().name().toLowerCase(Locale.ROOT)
          : type.toString();
    };
  }

  /// jspecify's `@Nullable` on the component's type, or (as a fallback) on the component.
  private static boolean isNullable(RecordComponentElement c) {
    return Mirrors.has(c.asType(), Names.NULLABLE)
        || Mirrors.has(c, Names.NULLABLE)
        || (c.getAccessor() != null && Mirrors.has(c.getAccessor().getReturnType(), Names.NULLABLE));
  }

  private static boolean isName(String name) {
    if (name.isEmpty()) {
      return false;
    }
    for (int i = 0; i < name.length(); i++) {
      char ch = name.charAt(i);
      boolean letter = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || ch == '_';
      if (!letter && (i == 0 || ch < '0' || ch > '9')) {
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
