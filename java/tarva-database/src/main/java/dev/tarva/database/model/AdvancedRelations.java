package dev.tarva.database.model;

import dev.tarva.database.Database;
import dev.tarva.database.Identifiers;
import dev.tarva.database.Row;
import dev.tarva.database.RowMapper;
import dev.tarva.database.Values;
import dev.tarva.database.query.Query;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// Polymorphic many-to-many (`morphToMany` / `morphedByMany` / `attachMorph` / `detachMorph` /
/// `syncMorph`) and batch eager-loading helpers (`loadMorphMany`, `loadMorphOne`,
/// `loadMorphToMany`, `loadHasManyThrough`, `loadHasOneThrough`, `loadLatestOfMany`,
/// `loadOldestOfMany`) for [Models].
final class AdvancedRelations {

  private static final String PARENT_KEY_ALIAS = "tarva_parent_key";

  private AdvancedRelations() {}

  static String defaultPivotColumn(Class<?> modelType) {
    return Inflector.snake(modelType.getSimpleName()) + "_id";
  }

  // ---- Polymorphic many-to-many queries & pivot mutations --------------------------------

  static <P, R> ModelQuery<R> morphToMany(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap) {
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "query morphToMany");
    String alias = morphMap.aliasFor(parentMeta.type());

    ModelQuery<R> q = new ModelQuery<>(relatedMeta, db);
    q.query()
        .join(
            pivotTable,
            pivotTable + "." + relatedPivotKey,
            "=",
            relatedMeta.table() + "." + relatedMeta.keyColumn())
        .whereEq(pivotTable + "." + typeCol, alias)
        .whereEq(pivotTable + "." + idCol, parentKey);
    return q;
  }

  static <P, R> ModelQuery<R> morphedByMany(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String foreignPivotKey,
      MorphMap morphMap) {
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(foreignPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "query morphedByMany");
    String relatedAlias = morphMap.aliasFor(relatedType);

    ModelQuery<R> q = new ModelQuery<>(relatedMeta, db);
    q.query()
        .join(
            pivotTable,
            pivotTable + "." + idCol,
            "=",
            relatedMeta.table() + "." + relatedMeta.keyColumn())
        .whereEq(pivotTable + "." + typeCol, relatedAlias)
        .whereEq(pivotTable + "." + foreignPivotKey, parentKey);
    return q;
  }

  static <P, R> void attachMorph(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids) {
    if (ids.isEmpty()) {
      return;
    }
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "attachMorph");
    String alias = morphMap.aliasFor(parentMeta.type());
    Set<Object> keys = relatedKeys(relatedMeta, ids);
    insertMorphRows(db, pivotTable, typeCol, alias, idCol, parentKey, relatedPivotKey, keys);
  }

  static <P, R> void attachMorph(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Object childId,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "attachMorph");
    String alias = morphMap.aliasFor(parentMeta.type());
    Object relKey = relatedKey(relatedMeta, childId);

    @Nullable Object[] pairs = new Object[(3 + pivotAttributes.size()) * 2];
    int idx = 0;
    pairs[idx++] = typeCol;
    pairs[idx++] = alias;
    pairs[idx++] = idCol;
    pairs[idx++] = parentKey;
    pairs[idx++] = relatedPivotKey;
    pairs[idx++] = relKey;
    for (Map.Entry<String, ? extends @Nullable Object> entry : pivotAttributes.entrySet()) {
      String col = entry.getKey();
      checkPlainColumn(col);
      pairs[idx++] = col;
      pairs[idx++] = entry.getValue();
    }
    ModelQueryLog.table(db, pivotTable).insert(Values.of(pairs));
  }

  static <P, R> long detachMorph(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids) {
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "detachMorph");
    String alias = morphMap.aliasFor(parentMeta.type());
    if (ids.isEmpty()) {
      return morphPivotQuery(db, pivotTable, typeCol, alias, idCol, parentKey).delete();
    }
    Set<Object> keys = relatedKeys(relatedMeta, ids);
    return deleteMorphRows(db, pivotTable, typeCol, alias, idCol, parentKey, relatedPivotKey, keys);
  }

  static <P, R> Changes syncMorph(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids,
      boolean detachMissing) {
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "syncMorph");
    String alias = morphMap.aliasFor(parentMeta.type());
    Set<Object> wanted = relatedKeys(relatedMeta, ids);
    Class<?> keyType = Keys.readAs(
        relatedMeta, relatedMeta.keyColumn(), wanted.isEmpty() ? null : wanted.iterator().next());
    String qualifiedRel = pivotTable + "." + relatedPivotKey;

    return Models.inTransaction(db, () -> {
      List<?> existing = morphPivotQuery(db, pivotTable, typeCol, alias, idCol, parentKey)
          .orderBy(qualifiedRel)
          .pluck(row -> Keys.normalize(row.get(0, keyType)), qualifiedRel);
      List<Object> detached = new ArrayList<>();
      Set<Object> have = new LinkedHashSet<>();
      for (Object key : existing) {
        have.add(key);
        if (detachMissing && !wanted.contains(key)) {
          detached.add(key);
        }
      }
      List<Object> attached = new ArrayList<>();
      for (Object key : wanted) {
        if (!have.contains(key)) {
          attached.add(key);
        }
      }
      if (!detached.isEmpty()) {
        deleteMorphRows(
            db, pivotTable, typeCol, alias, idCol, parentKey, relatedPivotKey, detached);
      }
      if (!attached.isEmpty()) {
        insertMorphRows(
            db, pivotTable, typeCol, alias, idCol, parentKey, relatedPivotKey, attached);
      }
      return new Changes(attached, detached);
    });
  }

  static <P, R> List<WithPivot<R>> morphPivots(
      Database db,
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      String... pivotColumns) {
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parent);
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "load morphPivots");
    String alias = morphMap.aliasFor(parentMeta.type());

    List<String> selectCols = new ArrayList<>(relatedMeta.columns().size() + pivotColumns.length);
    for (String col : relatedMeta.columns()) {
      selectCols.add(relatedMeta.table() + "." + col);
    }
    for (String pc : pivotColumns) {
      checkPlainColumn(pc);
      selectCols.add(pivotTable + "." + pc + " as __pivot_" + pc);
    }

    Query q = ModelQueryLog.table(db, relatedMeta.table())
        .select(selectCols.toArray(new String[0]))
        .join(
            pivotTable,
            pivotTable + "." + relatedPivotKey,
            "=",
            relatedMeta.table() + "." + relatedMeta.keyColumn())
        .whereEq(pivotTable + "." + typeCol, alias)
        .whereEq(pivotTable + "." + idCol, parentKey);
    if (relatedMeta.softDeleteColumn() != null) {
      q.whereNull(relatedMeta.table() + "." + relatedMeta.softDeleteColumn());
    }
    List<Row> rows = q.get(Row.class);
    List<WithPivot<R>> result = new ArrayList<>(rows.size());
    for (Row row : rows) {
      R model = relatedMeta.map(row);
      Map<String, @Nullable Object> pv = new LinkedHashMap<>(pivotColumns.length * 2);
      for (String pc : pivotColumns) {
        pv.put(pc, row.object("__pivot_" + pc));
      }
      result.add(new WithPivot<>(model, pv));
    }
    return result;
  }

  // ---- Batch eager loaders (1 SQL query per chunk, zero N+1) -----------------------------

  static <P, R> Map<Object, List<R>> loadMorphMany(
      Database db,
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      MorphMap morphMap,
      @Nullable UnaryOperator<ModelQuery<R>> constraint) {
    if (parents.isEmpty()) {
      return Map.of();
    }
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    ModelMeta<P> parentMeta = Models.metaOf(parents.getFirst());
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    String alias = morphMap.aliasFor(parentMeta.type());
    Set<Object> keys = parentKeys(parentMeta, parents);
    if (keys.isEmpty()) {
      return Map.of();
    }
    Map<Object, List<R>> grouped = emptyGroupedLists(keys);
    for (List<Object> chunk : Keys.chunks(keys)) {
      ModelQuery<R> q = new ModelQuery<>(relatedMeta, db)
          .whereEq(typeCol, alias)
          .whereIn(idCol, chunk);
      applyConstraint(q, constraint, "loadMorphMany");
      for (R row : q.get()) {
        Object key = Keys.normalize(relatedMeta.value(row, idCol));
        if (key != null) {
          List<R> bucket = grouped.get(key);
          if (bucket != null) {
            bucket.add(row);
          }
        }
      }
    }
    return freezeLists(grouped);
  }

  static <P, R> Map<Object, R> loadMorphOne(
      Database db,
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      MorphMap morphMap) {
    Map<Object, List<R>> many = loadMorphMany(db, parents, relatedType, morphName, morphMap, null);
    return firstPerParent(many);
  }

  static <P, R> Map<Object, List<R>> loadMorphToMany(
      Database db,
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      @Nullable UnaryOperator<ModelQuery<R>> constraint) {
    if (parents.isEmpty()) {
      return Map.of();
    }
    String typeCol = morphTypeColumn(morphName);
    String idCol = morphIdColumn(morphName);
    checkIdentifier(pivotTable);
    checkIdentifier(relatedPivotKey);

    ModelMeta<P> parentMeta = Models.metaOf(parents.getFirst());
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    String alias = morphMap.aliasFor(parentMeta.type());
    Set<Object> keys = parentKeys(parentMeta, parents);
    if (keys.isEmpty()) {
      return Map.of();
    }
    Class<?> keyType = keys.iterator().next().getClass();
    Map<Object, List<R>> grouped = emptyGroupedLists(keys);
    String qualifiedParent = pivotTable + "." + idCol;

    for (List<Object> chunk : Keys.chunks(keys)) {
      List<Object> rowParentKeys = new ArrayList<>();
      RowMapper<R> mapper =
          new PivotMapper<>(relatedMeta, PARENT_KEY_ALIAS, keyType, rowParentKeys);
      ModelQuery<R> q =
          new ModelQuery<>(relatedMeta, db, qualifiedParent + " as " + PARENT_KEY_ALIAS);
      q.query()
          .join(
              pivotTable,
              pivotTable + "." + relatedPivotKey,
              "=",
              relatedMeta.table() + "." + relatedMeta.keyColumn())
          .whereEq(pivotTable + "." + typeCol, alias)
          .whereIn(qualifiedParent, chunk);
      applyConstraint(q, constraint, "loadMorphToMany");
      List<R> rows = q.fetch(mapper);
      for (int i = 0; i < rows.size(); i++) {
        List<R> bucket = grouped.get(rowParentKeys.get(i));
        if (bucket != null) {
          bucket.add(rows.get(i));
        }
      }
    }
    return freezeLists(grouped);
  }

  static <P, R, I> Map<Object, List<R>> loadHasManyThrough(
      Database db,
      List<P> parents,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey,
      @Nullable UnaryOperator<ModelQuery<R>> constraint) {
    if (parents.isEmpty()) {
      return Map.of();
    }
    checkIdentifier(firstKey);
    checkIdentifier(secondKey);

    ModelMeta<P> parentMeta = Models.metaOf(parents.getFirst());
    ModelMeta<I> throughMeta = ModelMeta.of(throughType);
    ModelMeta<R> targetMeta = ModelMeta.of(targetType);
    Set<Object> keys = parentKeys(parentMeta, parents);
    if (keys.isEmpty()) {
      return Map.of();
    }
    Class<?> keyType = keys.iterator().next().getClass();
    Map<Object, List<R>> grouped = emptyGroupedLists(keys);
    String throughTable = throughMeta.table();
    String qualifiedFirst = throughTable + "." + firstKey;
    String throughSoftDelete = throughMeta.softDeleteColumn();

    for (List<Object> chunk : Keys.chunks(keys)) {
      List<Object> rowParentKeys = new ArrayList<>();
      RowMapper<R> mapper =
          new PivotMapper<>(targetMeta, PARENT_KEY_ALIAS, keyType, rowParentKeys);
      ModelQuery<R> q =
          new ModelQuery<>(targetMeta, db, qualifiedFirst + " as " + PARENT_KEY_ALIAS);
      q.query()
          .join(
              throughTable,
              throughTable + "." + throughMeta.keyColumn(),
              "=",
              targetMeta.table() + "." + secondKey)
          .whereIn(qualifiedFirst, chunk);
      if (throughSoftDelete != null) {
        q.query().whereNull(throughTable + "." + throughSoftDelete);
      }
      applyConstraint(q, constraint, "loadHasManyThrough");
      List<R> rows = q.fetch(mapper);
      for (int i = 0; i < rows.size(); i++) {
        List<R> bucket = grouped.get(rowParentKeys.get(i));
        if (bucket != null) {
          bucket.add(rows.get(i));
        }
      }
    }
    return freezeLists(grouped);
  }

  static <P, R, I> Map<Object, R> loadHasOneThrough(
      Database db,
      List<P> parents,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey) {
    Map<Object, List<R>> many =
        loadHasManyThrough(db, parents, targetType, throughType, firstKey, secondKey, null);
    return firstPerParent(many);
  }

  static <P, R> Map<Object, R> loadOfMany(
      Database db,
      List<P> parents,
      Class<R> relatedType,
      String foreignKey,
      String orderColumn,
      boolean desc) {
    if (parents.isEmpty()) {
      return Map.of();
    }
    ModelMeta<P> parentMeta = Models.metaOf(parents.getFirst());
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    if (!relatedMeta.hasColumn(foreignKey)) {
      throw new IllegalArgumentException(
          relatedMeta.type().getSimpleName() + " has no column '" + foreignKey + "'");
    }
    if (!relatedMeta.hasColumn(orderColumn)) {
      throw new IllegalArgumentException(
          relatedMeta.type().getSimpleName() + " has no column '" + orderColumn + "'");
    }
    Set<Object> keys = parentKeys(parentMeta, parents);
    if (keys.isEmpty()) {
      return Map.of();
    }
    ModelShape shape = ModelColumns.of(relatedType);
    String table = relatedMeta.table();
    String softDelete = relatedMeta.softDeleteColumn();
    Map<Object, R> winners = new LinkedHashMap<>(Math.max(16, keys.size() * 2));

    for (List<Object> chunk : Keys.chunks(keys)) {
      Query inner = ModelQueryLog.table(db, table)
          .select(shape.qualified())
          .whereIn(table + "." + foreignKey, chunk);
      if (softDelete != null) {
        inner.whereNull(table + "." + softDelete);
      }
      Query ranked = inner.limitPer(table + "." + foreignKey, 1, table + "." + orderColumn, desc)
          .onStatement(ModelQueryLog::record);
      for (R row : ranked.get(relatedMeta)) {
        Object key = Keys.normalize(relatedMeta.value(row, foreignKey));
        if (key != null) {
          winners.putIfAbsent(key, row);
        }
      }
    }
    return Collections.unmodifiableMap(winners);
  }

  // ---- Internal helpers ------------------------------------------------------------------

  private static void insertMorphRows(
      Database db,
      String pivotTable,
      String typeCol,
      String alias,
      String idCol,
      Object parentKey,
      String relatedPivotKey,
      Collection<Object> keys) {
    for (List<Object> chunk : Keys.chunks(keys)) {
      Values[] rows = new Values[chunk.size()];
      for (int i = 0; i < rows.length; i++) {
        rows[i] = Values.of(typeCol, alias, idCol, parentKey, relatedPivotKey, chunk.get(i));
      }
      ModelQueryLog.table(db, pivotTable).insert(rows);
    }
  }

  private static long deleteMorphRows(
      Database db,
      String pivotTable,
      String typeCol,
      String alias,
      String idCol,
      Object parentKey,
      String relatedPivotKey,
      Collection<Object> keys) {
    long deleted = 0;
    for (List<Object> chunk : Keys.chunks(keys)) {
      deleted += morphPivotQuery(db, pivotTable, typeCol, alias, idCol, parentKey)
          .whereIn(pivotTable + "." + relatedPivotKey, chunk)
          .delete();
    }
    return deleted;
  }

  private static Query morphPivotQuery(
      Database db, String pivotTable, String typeCol, String alias, String idCol, Object parentKey) {
    return ModelQueryLog.table(db, pivotTable)
        .whereEq(pivotTable + "." + typeCol, alias)
        .whereEq(pivotTable + "." + idCol, parentKey);
  }

  private static <P> Set<Object> parentKeys(ModelMeta<P> meta, List<P> parents) {
    Set<Object> keys = new LinkedHashSet<>(Math.max(16, parents.size() * 2));
    for (P parent : parents) {
      Object key = Keys.normalize(meta.key(parent));
      if (Keys.isSaved(key)) {
        keys.add(key);
      }
    }
    return keys;
  }

  private static <R> Map<Object, List<R>> emptyGroupedLists(Set<Object> keys) {
    Map<Object, List<R>> grouped = new LinkedHashMap<>(Math.max(16, keys.size() * 2));
    for (Object key : keys) {
      grouped.put(key, new ArrayList<>(4));
    }
    return grouped;
  }

  private static <R> Map<Object, List<R>> freezeLists(Map<Object, List<R>> grouped) {
    grouped.replaceAll((k, list) -> Collections.unmodifiableList(list));
    return Collections.unmodifiableMap(grouped);
  }

  private static <R> Map<Object, R> firstPerParent(Map<Object, List<R>> many) {
    Map<Object, R> out = new LinkedHashMap<>(Math.max(16, many.size() * 2));
    for (Map.Entry<Object, List<R>> entry : many.entrySet()) {
      if (!entry.getValue().isEmpty()) {
        out.put(entry.getKey(), entry.getValue().getFirst());
      }
    }
    return Collections.unmodifiableMap(out);
  }

  private static <R> void applyConstraint(
      ModelQuery<R> query, @Nullable UnaryOperator<ModelQuery<R>> constraint, String op) {
    if (constraint == null) {
      return;
    }
    ModelQuery<R> returned = constraint.apply(query);
    if (returned != query) {
      throw new IllegalStateException(op + ": the constraint must return the query it was given");
    }
    if (query.limited()) {
      throw new UnsupportedOperationException(
          op + ": a limit or page inside a batch eager-load constraint is not supported");
    }
  }

  private static <R> Object relatedKey(ModelMeta<R> relatedMeta, @Nullable Object id) {
    Object key = relatedMeta.type().isInstance(id)
        ? Keys.normalize(relatedMeta.key(relatedMeta.type().cast(id)))
        : Keys.normalize(id);
    if (key == null) {
      throw new IllegalArgumentException("morph pivot key cannot be null");
    }
    return key;
  }

  private static <R> Set<Object> relatedKeys(ModelMeta<R> relatedMeta, Collection<?> ids) {
    Set<Object> keys = new LinkedHashSet<>(Math.max(16, ids.size() * 2));
    for (Object id : ids) {
      keys.add(relatedKey(relatedMeta, id));
    }
    return keys;
  }

  private static String morphTypeColumn(String morphName) {
    checkPlainColumn(morphName);
    return morphName + "_type";
  }

  private static String morphIdColumn(String morphName) {
    checkPlainColumn(morphName);
    return morphName + "_id";
  }

  private static void checkIdentifier(String name) {
    Identifiers.check(name);
  }

  private static void checkPlainColumn(String col) {
    Identifiers.check(col);
    if (col.indexOf('.') >= 0) {
      throw new IllegalArgumentException("column must be a plain name: " + col);
    }
  }
}
