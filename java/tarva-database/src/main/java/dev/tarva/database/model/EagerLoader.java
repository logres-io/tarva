package dev.tarva.database.model;

import dev.tarva.database.Database;
import dev.tarva.database.Identifiers;
import dev.tarva.database.RowMapper;
import dev.tarva.database.query.Query;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// Eager loading for [ModelQuery] and [Models]: one query per relationship level, whatever the
/// number of parents (more only past [Keys#CHUNK] keys).
///
/// For each relationship it collects the parents' distinct `localKey` values, reads the related
/// rows with one `where relatedKey in (…)` (through the pivot, in the same query, for
/// belongs-to-many), loads the next level onto those rows, groups them by key in one map and
/// builds new parents with [ModelMeta#with]. Parents sharing a key share the related model or
/// list. Nothing here is lazy: a relationship is read only when asked for.
///
/// When loading only what is missing, a relationship already loaded on a parent is kept, and
/// the next level of a path is loaded onto the models it holds, together with the freshly read
/// ones, so `"comments.writer"` still costs one query for `writer`.
final class EagerLoader {

  /// The alias of the pivot's parent column in a belongs-to-many query.
  private static final String PIVOT_KEY = "tarva_pivot_key";
  private static final Long ZERO = 0L;

  private EagerLoader() {}

  /// `parents` with every relationship of `paths` loaded, in a new list in the same order.
  /// With `missingOnly`, a relationship is loaded only on the parents where it is `null`.
  static <T> List<T> load(
      Database db, ModelMeta<T> meta, List<T> parents, List<EagerPath> paths,
      boolean missingOnly) {
    if (parents.isEmpty() || paths.isEmpty()) {
      return parents;
    }
    List<T> models = new ArrayList<>(parents);
    loadInto(db, meta, models, paths, missingOnly, new boolean[models.size()]);
    return models;
  }

  /// Loads `paths` onto `models`, replacing them in place, and sets `changed[i]` for each model
  /// replaced.
  private static <T> void loadInto(
      Database db, ModelMeta<T> meta, List<T> models, List<EagerPath> paths,
      boolean missingOnly, boolean[] changed) {
    for (EagerPath path : paths) {
      loadRelation(db, meta, models, path, missingOnly, changed);
    }
  }

  /// Loads one relationship, and the paths below it, onto `models`.
  private static <T, R> void loadRelation(
      Database db, ModelMeta<T> meta, List<T> models, EagerPath path, boolean missingOnly,
      boolean[] changed) {
    Relation relation = path.relation;
    String name = relation.name();
    boolean many = relation.kind().isMany();
    @SuppressWarnings("unchecked")
    ModelMeta<R> related = (ModelMeta<R>) ModelMeta.of(relation.related());
    int n = models.size();
    // The parent key of each model to load; null for a model kept or without a key.
    @Nullable Object[] parentKeys = new Object[n];
    // Whether the model's relationship is loaded already and is kept.
    boolean[] kept = new boolean[n];
    Set<Object> keys = new LinkedHashSet<>();
    for (int i = 0; i < n; i++) {
      T model = models.get(i);
      if (missingOnly && meta.get(model, name) != null) {
        kept[i] = true;
        continue;
      }
      Object key = Keys.normalize(meta.value(model, relation.localKey()));
      if (key != null) {
        parentKeys[i] = key;
        keys.add(key);
      }
    }
    // For a pivot, the parent key of each fresh row, read from the pivot column.
    List<Object> pivotKeys = new ArrayList<>();
    List<R> all = keys.isEmpty() ? new ArrayList<>() : fetch(db, related, path, keys, pivotKeys);
    int fresh = all.size();
    // The models held by kept relationships follow the fresh ones, parent i's at
    // [starts[i], starts[i + 1]), so the next level loads onto all of them at once.
    int @Nullable [] starts = path.children.isEmpty() ? null : append(meta, models, name, many, kept, all);
    boolean[] relatedChanged = new boolean[all.size()];
    if (starts != null && !all.isEmpty()) {
      loadInto(db, related, all, path.children, missingOnly, relatedChanged);
    }
    Map<Object, Object> grouped = fresh == 0
        ? Map.of()
        : group(related, relation, all.subList(0, fresh), pivotKeys);
    for (int i = 0; i < n; i++) {
      Object value;
      if (kept[i]) {
        if (starts == null || !any(relatedChanged, starts[i], starts[i + 1])) {
          continue;
        }
        value = many ? List.copyOf(all.subList(starts[i], starts[i + 1])) : all.get(starts[i]);
      } else {
        Object key = parentKeys[i];
        value = key == null ? null : grouped.get(key);
        if (value == null && many) {
          value = List.of();
        }
      }
      models.set(i, meta.with(models.get(i), name, value));
      changed[i] = true;
    }
  }

  /// Appends the models held by the kept relationships of `models` to `all` and returns where
  /// each parent's start, with one more entry for the end of the last.
  private static <T, R> int[] append(
      ModelMeta<T> meta, List<T> models, String name, boolean many, boolean[] kept,
      List<R> all) {
    int[] starts = new int[models.size() + 1];
    for (int i = 0; i < models.size(); i++) {
      starts[i] = all.size();
      if (kept[i]) {
        Object value = meta.get(models.get(i), name);
        if (many) {
          @SuppressWarnings("unchecked")
          List<R> list = (List<R>) value;
          all.addAll(list);
        } else {
          @SuppressWarnings("unchecked")
          R model = (R) value;
          all.add(model);
        }
      }
    }
    starts[models.size()] = all.size();
    return starts;
  }

  private static boolean any(boolean[] flags, int from, int to) {
    for (int i = from; i < to; i++) {
      if (flags[i]) {
        return true;
      }
    }
    return false;
  }

  /// The related models of `keys`, without their own paths, in a new list; for a pivot, the
  /// parent key of each is added to `pivotKeys`.
  private static <R> List<R> fetch(
      Database db, ModelMeta<R> meta, EagerPath path, Set<Object> keys,
      List<Object> pivotKeys) {
    Relation relation = path.relation;
    RowMapper<R> mapper = usesJoinKey(relation)
        ? new PivotMapper<>(meta, PIVOT_KEY, keys.iterator().next().getClass(), pivotKeys)
        : meta;
    @Nullable List<R> models = null;
    for (List<Object> chunk : Keys.chunks(keys)) {
      List<R> rows = relatedQuery(db, meta, path, chunk).fetch(mapper);
      if (models == null) {
        models = rows;
      } else {
        models.addAll(rows);
      }
    }
    return models == null ? new ArrayList<>() : models;
  }

  /// The query for the related rows of one chunk of keys, with the path's constraint applied.
  private static <R> ModelQuery<R> relatedQuery(
      Database db, ModelMeta<R> meta, EagerPath path, List<Object> keys) {
    Relation relation = path.relation;
    ModelQuery<R> query;
    if (usesJoinKey(relation)) {
      String joinTable = Objects.requireNonNull(relation.table());
      String parentColumn = joinTable + "." + Objects.requireNonNull(relation.parentColumn());
      query = new ModelQuery<>(meta, db, parentColumn + " as " + PIVOT_KEY);
      query.query()
          .join(
              joinTable,
              joinTable + "." + Objects.requireNonNull(relation.relatedColumn()),
              "=",
              meta.table() + "." + relation.relatedKey())
          .whereIn(parentColumn, keys);
      if (relation.kind() == RelationKind.MORPH_TO_MANY) {
        query.query()
            .whereEq(
                joinTable + "." + Objects.requireNonNull(relation.morphTypeColumn()),
                relation.morphTypeValue());
      }
      String throughSoftDelete = throughSoftDelete(relation);
      if (throughSoftDelete != null) {
        query.query().whereNull(joinTable + "." + throughSoftDelete);
      }
    } else {
      query = new ModelQuery<>(meta, db);
      query.query().whereIn(meta.table() + "." + relation.relatedKey(), keys);
      if (relation.kind().isMorph()) {
        query.query()
            .whereEq(
                meta.table() + "." + Objects.requireNonNull(relation.morphTypeColumn()),
                relation.morphTypeValue());
      }
    }
    UnaryOperator<ModelQuery<?>> constraint = path.constraint;
    if (constraint == null) {
      return query;
    }
    ModelQuery<?> constrained = constraint.apply(query);
    if (constrained != query) {
      throw new IllegalStateException(
          "withQuery('" + path.path + "'): the constraint must return the query it was given");
    }
    return query;
  }

  private static <R> Map<Object, Object> group(
      ModelMeta<R> meta, Relation relation, List<R> models, List<Object> pivotKeys) {
    boolean joined = usesJoinKey(relation);
    boolean many = relation.kind().isMany();
    Map<Object, Object> grouped = new HashMap<>(Math.max(16, models.size() * 2));
    for (int i = 0; i < models.size(); i++) {
      R model = models.get(i);
      Object key = joined
          ? pivotKeys.get(i)
          : Keys.normalize(meta.value(model, relation.relatedKey()));
      if (key == null) {
        continue;
      }
      if (many) {
        @SuppressWarnings("unchecked")
        List<R> list = (List<R>) grouped.computeIfAbsent(key, k -> new ArrayList<>(4));
        list.add(model);
      } else {
        grouped.putIfAbsent(key, model);
      }
    }
    if (many) {
      grouped.replaceAll((key, list) -> Collections.unmodifiableList((List<?>) list));
    }
    return grouped;
  }

  private static boolean usesJoinKey(Relation relation) {
    return relation.kind().isPivot() || relation.kind().isThrough();
  }

  private static @Nullable String throughSoftDelete(Relation relation) {
    Class<?> through = relation.through();
    return through == null ? null : ModelMeta.of(through).softDeleteColumn();
  }

  // ---- Counts ----------------------------------------------------------------------------

  /// Checks that `relation` can be counted on `meta`: it exists and has a [Count] component.
  static void checkCount(ModelMeta<?> meta, String relation) {
    if (meta.relation(relation) == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no relationship '" + relation + "'");
    }
    if (meta.countComponent(relation) == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no @Count(\"" + relation + "\") component");
    }
  }

  /// `parents` with the [Count] component of each relationship filled: one grouped count query
  /// per relationship (counting pivot rows for belongs-to-many), and 0 where there are none.
  static <T> List<T> count(
      Database db, ModelMeta<T> meta, List<T> parents, List<String> relations) {
    if (parents.isEmpty() || relations.isEmpty()) {
      return parents;
    }
    List<T> models = new ArrayList<>(parents);
    for (String name : relations) {
      Relation relation = meta.relation(name);
      String component = meta.countComponent(name);
      if (relation == null || component == null) {
        checkCount(meta, name);
        continue;
      }
      int n = models.size();
      @Nullable Object[] parentKeys = new Object[n];
      Set<Object> keys = new LinkedHashSet<>();
      for (int i = 0; i < n; i++) {
        Object key = Keys.normalize(meta.value(models.get(i), relation.localKey()));
        if (key != null) {
          parentKeys[i] = key;
          keys.add(key);
        }
      }
      Map<Object, Long> counts = keys.isEmpty() ? Map.of() : counts(db, relation, keys);
      for (int i = 0; i < n; i++) {
        Object key = parentKeys[i];
        Long count = key == null ? null : counts.get(key);
        models.set(i, meta.with(models.get(i), component, count == null ? ZERO : count));
      }
    }
    return models;
  }

  /// `select key, count(*) … where key in (…) group by key`, per chunk of keys.
  private static Map<Object, Long> counts(Database db, Relation relation, Set<Object> keys) {
    ModelMeta<?> relatedMeta = ModelMeta.of(relation.related());
    String softDelete = relatedMeta.softDeleteColumn();
    String throughSoftDelete = throughSoftDelete(relation);
    boolean joined = usesJoinKey(relation);
    String table = joined ? Objects.requireNonNull(relation.table()) : relatedMeta.table();
    String column = joined ? Objects.requireNonNull(relation.parentColumn()) : relation.relatedKey();
    String qualified = table + "." + column;
    Class<?> keyType = keys.iterator().next().getClass();
    Map<Object, Long> counts = new HashMap<>(Math.max(16, keys.size() * 2));
    RowMapper<@Nullable Object> mapper = row -> {
      counts.put(Keys.normalize(row.get(0, keyType)), row.longValue(1));
      return null;
    };
    for (List<Object> chunk : Keys.chunks(keys)) {
      Query query = ModelQueryLog.table(db, table)
          .select(qualified)
          .selectRaw("count(*) as aggregate")
          .whereIn(qualified, chunk);
      if (relation.kind().isMorph()) {
        query.whereEq(
            table + "." + Objects.requireNonNull(relation.morphTypeColumn()),
            relation.morphTypeValue());
      }
      if (relation.kind().isThrough() || (joined && softDelete != null)) {
        query.join(
            relatedMeta.table(),
            table + "." + Objects.requireNonNull(relation.relatedColumn()),
            "=",
            relatedMeta.table() + "." + relation.relatedKey());
      }
      if (throughSoftDelete != null) {
        query.whereNull(table + "." + throughSoftDelete);
      }
      if (softDelete != null) {
        query.whereNull(relatedMeta.table() + "." + softDelete);
      }
      query.groupBy(qualified);
      query.get(mapper);
    }
    return counts;
  }

  // ---- Related aggregates (withSum, withAvg, withMin, withMax, withExists) ---------------

  static RelationAggregate checkAggregate(
      ModelMeta<?> meta, String relationName, String column, AggregateKind kind) {
    Relation relation = meta.relation(relationName);
    if (relation == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no relationship '" + relationName + "'");
    }
    if (kind != AggregateKind.EXISTS) {
      ModelMeta<?> relatedMeta = ModelMeta.of(relation.related());
      if (!relatedMeta.hasColumn(column)) {
        throw new IllegalArgumentException(
            relatedMeta.type().getSimpleName() + " has no column '" + column + "'");
      }
    }
    for (RelationAggregate agg : meta.aggregates()) {
      if (agg.relation().equals(relationName)
          && agg.column().equals(column)
          && agg.kind() == kind) {
        return agg;
      }
    }
    throw new IllegalArgumentException(
        meta.type().getSimpleName() + " has no @" + kind.name() + " component for relation '"
            + relationName + "'" + (column.isEmpty() ? "" : " column '" + column + "'"));
  }

  static <T> List<T> aggregate(
      Database db, ModelMeta<T> meta, List<T> parents, List<RelationAggregate> aggregates) {
    if (parents.isEmpty() || aggregates.isEmpty()) {
      return parents;
    }
    List<T> models = new ArrayList<>(parents);
    for (RelationAggregate agg : aggregates) {
      Relation relation = meta.relation(agg.relation());
      if (relation == null) {
        continue;
      }
      int n = models.size();
      @Nullable Object[] parentKeys = new Object[n];
      Set<Object> keys = new LinkedHashSet<>();
      for (int i = 0; i < n; i++) {
        Object key = Keys.normalize(meta.value(models.get(i), relation.localKey()));
        if (key != null) {
          parentKeys[i] = key;
          keys.add(key);
        }
      }
      if (agg.kind() == AggregateKind.EXISTS) {
        Set<Object> present = keys.isEmpty() ? Set.of() : existingKeys(db, relation, keys);
        for (int i = 0; i < n; i++) {
          Object key = parentKeys[i];
          models.set(i, meta.with(models.get(i), agg.component(), key != null && present.contains(key)));
        }
      } else {
        Map<Object, @Nullable Object> values = keys.isEmpty()
            ? Map.of()
            : computeAggregate(db, relation, agg, keys);
        for (int i = 0; i < n; i++) {
          Object key = parentKeys[i];
          Object val = key == null ? null : values.get(key);
          models.set(i, meta.with(models.get(i), agg.component(), val));
        }
      }
    }
    return models;
  }

  private static Set<Object> existingKeys(Database db, Relation relation, Set<Object> keys) {
    ModelMeta<?> relatedMeta = ModelMeta.of(relation.related());
    String softDelete = relatedMeta.softDeleteColumn();
    String throughSoftDelete = throughSoftDelete(relation);
    boolean joined = usesJoinKey(relation);
    String table = joined ? Objects.requireNonNull(relation.table()) : relatedMeta.table();
    String keyCol = joined ? Objects.requireNonNull(relation.parentColumn()) : relation.relatedKey();
    String qualified = table + "." + keyCol;
    Class<?> keyType = keys.iterator().next().getClass();
    Set<Object> present = new LinkedHashSet<>();
    RowMapper<@Nullable Object> mapper = row -> {
      present.add(Keys.normalize(row.get(0, keyType)));
      return null;
    };
    for (List<Object> chunk : Keys.chunks(keys)) {
      Query q = ModelQueryLog.table(db, table)
          .distinct()
          .select(qualified)
          .whereIn(qualified, chunk);
      if (relation.kind().isMorph()) {
        q.whereEq(
            table + "." + Objects.requireNonNull(relation.morphTypeColumn()),
            relation.morphTypeValue());
      }
      if (relation.kind().isThrough() || (joined && softDelete != null)) {
        q.join(
            relatedMeta.table(),
            table + "." + Objects.requireNonNull(relation.relatedColumn()),
            "=",
            relatedMeta.table() + "." + relation.relatedKey());
      }
      if (throughSoftDelete != null) {
        q.whereNull(table + "." + throughSoftDelete);
      }
      if (softDelete != null) {
        q.whereNull(relatedMeta.table() + "." + softDelete);
      }
      q.get(mapper);
    }
    return present;
  }

  private static Map<Object, @Nullable Object> computeAggregate(
      Database db, Relation relation, RelationAggregate agg, Set<Object> keys) {
    ModelMeta<?> relatedMeta = ModelMeta.of(relation.related());
    String softDelete = relatedMeta.softDeleteColumn();
    String throughSoftDelete = throughSoftDelete(relation);
    boolean joined = usesJoinKey(relation);
    String table = joined ? Objects.requireNonNull(relation.table()) : relatedMeta.table();
    String keyCol = joined ? Objects.requireNonNull(relation.parentColumn()) : relation.relatedKey();
    String qualifiedKey = table + "." + keyCol;
    String targetCol = Identifiers.quote(db.dialect(), relatedMeta.table() + "." + agg.column());
    String aggExpr = agg.kind().sqlFunction() + "(" + targetCol + ") as aggregate";
    Class<?> keyType = keys.iterator().next().getClass();
    Map<Object, @Nullable Object> results = new HashMap<>(Math.max(16, keys.size() * 2));
    RowMapper<@Nullable Object> mapper = row -> {
      results.put(Keys.normalize(row.get(0, keyType)), row.get(1, agg.valueType()));
      return null;
    };
    for (List<Object> chunk : Keys.chunks(keys)) {
      Query q = ModelQueryLog.table(db, table)
          .select(qualifiedKey)
          .selectRaw(aggExpr)
          .whereIn(qualifiedKey, chunk);
      if (relation.kind().isMorph()) {
        q.whereEq(
            table + "." + Objects.requireNonNull(relation.morphTypeColumn()),
            relation.morphTypeValue());
      }
      if (joined) {
        q.join(
            relatedMeta.table(),
            table + "." + Objects.requireNonNull(relation.relatedColumn()),
            "=",
            relatedMeta.table() + "." + relation.relatedKey());
      }
      if (throughSoftDelete != null) {
        q.whereNull(table + "." + throughSoftDelete);
      }
      if (softDelete != null) {
        q.whereNull(relatedMeta.table() + "." + softDelete);
      }
      q.groupBy(qualifiedKey);
      q.get(mapper);
    }
    return results;
  }
}
