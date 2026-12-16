package dev.tarva.database.model;

import dev.tarva.database.Database;
import dev.tarva.database.Identifiers;
import dev.tarva.database.Values;
import dev.tarva.database.query.Query;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Writes to the pivot table of a belongs-to-many relationship, for [Models#attach],
/// [Models#detach], [Models#sync], [Models#syncWithoutDetaching], and [Models#updateExistingPivot].
final class Pivots {

  private Pivots() {}

  static <T> void attach(Database db, T parent, String name, Collection<?> ids) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    insert(db, relation, parentKey, relatedKeys(relation, ids));
  }

  static <T> void attach(
      Database db,
      T parent,
      String name,
      Object id,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    Object relatedKey = relatedKey(relation, id);
    Map<String, @Nullable Object> checked = checkPivotAttributes(pivotAttributes);
    Values row = buildPivotRow(relation, parentKey, relatedKey, checked);
    ModelQueryLog.table(db, relation.table()).insert(row);
  }

  static <T> void attach(
      Database db,
      T parent,
      String name,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> idsWithPivotAttributes) {
    if (idsWithPivotAttributes.isEmpty()) {
      return;
    }
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    Map<Object, Map<String, @Nullable Object>> normalized =
        normalizePivotMap(relation, idsWithPivotAttributes);
    insertWithAttributes(db, relation, parentKey, new ArrayList<>(normalized.entrySet()));
  }

  static <T> long detach(Database db, T parent, String name, Collection<?> ids) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    if (ids.isEmpty()) {
      return pivot(db, relation, parentKey).delete();
    }
    return delete(db, relation, parentKey, relatedKeys(relation, ids));
  }

  static <T> Changes sync(Database db, T parent, String name, Collection<?> ids) {
    return syncInternal(db, parent, name, ids, true);
  }

  static <T> Changes syncWithoutDetaching(Database db, T parent, String name, Collection<?> ids) {
    return syncInternal(db, parent, name, ids, false);
  }

  static <T> Changes sync(
      Database db,
      T parent,
      String name,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> idsWithPivotAttributes) {
    return syncMapInternal(db, parent, name, idsWithPivotAttributes, true);
  }

  static <T> Changes syncWithoutDetaching(
      Database db,
      T parent,
      String name,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> idsWithPivotAttributes) {
    return syncMapInternal(db, parent, name, idsWithPivotAttributes, false);
  }

  static <T> long updateExistingPivot(
      Database db,
      T parent,
      String name,
      Object relatedId,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    Object key = relatedKey(relation, relatedId);
    Map<String, @Nullable Object> checked = checkPivotAttributes(pivotAttributes);
    if (checked.isEmpty()) {
      return 0L;
    }
    return updatePivotRow(db, relation, parentKey, key, checked);
  }

  private static <T> Changes syncInternal(
      Database db, T parent, String name, Collection<?> ids, boolean detachMissing) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    Set<Object> wanted = relatedKeys(relation, ids);
    ModelMeta<?> related = ModelMeta.of(relation.related());
    Class<?> keyType = Keys.readAs(
        related, relation.relatedKey(), wanted.isEmpty() ? null : wanted.iterator().next());
    String relatedColumn = relation.table() + "." + relation.relatedColumn();
    return Models.inTransaction(db, () -> {
      Query current = pivot(db, relation, parentKey).orderBy(relatedColumn);
      List<?> existing =
          current.pluck(row -> Keys.normalize(row.get(0, keyType)), relatedColumn);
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
        delete(db, relation, parentKey, detached);
      }
      insert(db, relation, parentKey, attached);
      return new Changes(attached, detached);
    });
  }

  private static <T> Changes syncMapInternal(
      Database db,
      T parent,
      String name,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> idsWithPivotAttributes,
      boolean detachMissing) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    Map<Object, Map<String, @Nullable Object>> wanted =
        normalizePivotMap(relation, idsWithPivotAttributes);
    ModelMeta<?> related = ModelMeta.of(relation.related());
    Class<?> keyType = Keys.readAs(
        related,
        relation.relatedKey(),
        wanted.isEmpty() ? null : wanted.keySet().iterator().next());
    String relatedColumn = relation.table() + "." + relation.relatedColumn();
    return Models.inTransaction(db, () -> {
      Query current = pivot(db, relation, parentKey).orderBy(relatedColumn);
      List<?> existing =
          current.pluck(row -> Keys.normalize(row.get(0, keyType)), relatedColumn);
      List<Object> detached = new ArrayList<>();
      Set<Object> have = new LinkedHashSet<>();
      for (Object key : existing) {
        have.add(key);
        if (detachMissing && !wanted.containsKey(key)) {
          detached.add(key);
        }
      }
      List<Object> attachedKeys = new ArrayList<>();
      List<Map.Entry<Object, Map<String, @Nullable Object>>> toInsert = new ArrayList<>();
      List<Map.Entry<Object, Map<String, @Nullable Object>>> toUpdate = new ArrayList<>();
      for (Map.Entry<Object, Map<String, @Nullable Object>> entry : wanted.entrySet()) {
        if (!have.contains(entry.getKey())) {
          attachedKeys.add(entry.getKey());
          toInsert.add(entry);
        } else if (!entry.getValue().isEmpty()) {
          toUpdate.add(entry);
        }
      }
      if (!detached.isEmpty()) {
        delete(db, relation, parentKey, detached);
      }
      if (!toInsert.isEmpty()) {
        insertWithAttributes(db, relation, parentKey, toInsert);
      }
      for (Map.Entry<Object, Map<String, @Nullable Object>> entry : toUpdate) {
        updatePivotRow(db, relation, parentKey, entry.getKey(), entry.getValue());
      }
      return new Changes(attachedKeys, detached);
    });
  }

  private static void insert(
      Database db, Relation relation, Object parentKey, Collection<Object> keys) {
    boolean morph = relation.kind() == RelationKind.MORPH_TO_MANY;
    for (List<Object> chunk : Keys.chunks(keys)) {
      Values[] rows = new Values[chunk.size()];
      for (int i = 0; i < rows.length; i++) {
        rows[i] = morph
            ? Values.of(
                Objects.requireNonNull(relation.morphTypeColumn()),
                relation.morphTypeValue(),
                Objects.requireNonNull(relation.parentColumn()),
                parentKey,
                Objects.requireNonNull(relation.relatedColumn()),
                chunk.get(i))
            : Values.of(
                Objects.requireNonNull(relation.parentColumn()),
                parentKey,
                Objects.requireNonNull(relation.relatedColumn()),
                chunk.get(i));
      }
      ModelQueryLog.table(db, Objects.requireNonNull(relation.table())).insert(rows);
    }
  }

  private static void insertWithAttributes(
      Database db,
      Relation relation,
      Object parentKey,
      List<Map.Entry<Object, Map<String, @Nullable Object>>> entries) {
    if (entries.isEmpty()) {
      return;
    }
    List<String> firstKeys = new ArrayList<>(entries.getFirst().getValue().keySet());
    boolean uniformShape = true;
    for (int i = 1; i < entries.size(); i++) {
      if (!firstKeys.equals(new ArrayList<>(entries.get(i).getValue().keySet()))) {
        uniformShape = false;
        break;
      }
    }
    if (uniformShape) {
      int chunkSize = 500;
      for (int start = 0; start < entries.size(); start += chunkSize) {
        int end = Math.min(start + chunkSize, entries.size());
        Values[] rows = new Values[end - start];
        for (int i = start; i < end; i++) {
          Map.Entry<Object, Map<String, @Nullable Object>> e = entries.get(i);
          rows[i - start] = buildPivotRow(relation, parentKey, e.getKey(), e.getValue());
        }
        ModelQueryLog.table(db, relation.table()).insert(rows);
      }
      return;
    }
    for (Map.Entry<Object, Map<String, @Nullable Object>> e : entries) {
      Values row = buildPivotRow(relation, parentKey, e.getKey(), e.getValue());
      ModelQueryLog.table(db, relation.table()).insert(row);
    }
  }

  private static long updatePivotRow(
      Database db,
      Relation relation,
      Object parentKey,
      Object relatedKey,
      Map<String, @Nullable Object> attrs) {
    @Nullable Object[] pairs = new Object[attrs.size() * 2];
    int idx = 0;
    for (Map.Entry<String, @Nullable Object> entry : attrs.entrySet()) {
      pairs[idx++] = entry.getKey();
      pairs[idx++] = entry.getValue();
    }
    return pivot(db, relation, parentKey)
        .whereEq(relation.table() + "." + relation.relatedColumn(), relatedKey)
        .update(Values.of(pairs));
  }

  private static Values buildPivotRow(
      Relation relation,
      Object parentKey,
      Object relatedKey,
      Map<String, @Nullable Object> attrs) {
    boolean morph = relation.kind() == RelationKind.MORPH_TO_MANY;
    @Nullable Object[] pairs = new Object[((morph ? 3 : 2) + attrs.size()) * 2];
    int idx = 0;
    if (morph) {
      pairs[idx++] = Objects.requireNonNull(relation.morphTypeColumn());
      pairs[idx++] = relation.morphTypeValue();
    }
    pairs[idx++] = Objects.requireNonNull(relation.parentColumn());
    pairs[idx++] = parentKey;
    pairs[idx++] = Objects.requireNonNull(relation.relatedColumn());
    pairs[idx++] = relatedKey;
    for (Map.Entry<String, @Nullable Object> entry : attrs.entrySet()) {
      pairs[idx++] = entry.getKey();
      pairs[idx++] = entry.getValue();
    }
    return Values.of(pairs);
  }

  private static Map<Object, Map<String, @Nullable Object>> normalizePivotMap(
      Relation relation,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> input) {
    Map<Object, Map<String, @Nullable Object>> out =
        new LinkedHashMap<>(Math.max(16, input.size() * 2));
    for (Map.Entry<?, ? extends Map<String, ? extends @Nullable Object>> entry : input.entrySet()) {
      Object key = relatedKey(relation, entry.getKey());
      Map<String, ? extends @Nullable Object> attrs = entry.getValue();
      out.put(key, attrs == null ? Map.of() : checkPivotAttributes(attrs));
    }
    return out;
  }

  private static Map<String, @Nullable Object> checkPivotAttributes(
      Map<String, ? extends @Nullable Object> attrs) {
    if (attrs.isEmpty()) {
      return Map.of();
    }
    Map<String, @Nullable Object> out = new LinkedHashMap<>(attrs.size() * 2);
    for (Map.Entry<String, ? extends @Nullable Object> entry : attrs.entrySet()) {
      String col = entry.getKey();
      Identifiers.check(col);
      if (col.indexOf('.') >= 0) {
        throw new IllegalArgumentException("pivot column must be a plain column name: " + col);
      }
      out.put(col, entry.getValue());
    }
    return out;
  }

  private static long delete(
      Database db, Relation relation, Object parentKey, Collection<Object> keys) {
    long deleted = 0;
    for (List<Object> chunk : Keys.chunks(keys)) {
      deleted += pivot(db, relation, parentKey)
          .whereIn(relation.table() + "." + relation.relatedColumn(), chunk)
          .delete();
    }
    return deleted;
  }

  /// The pivot rows of one parent.
  private static Query pivot(Database db, Relation relation, Object parentKey) {
    String table = Objects.requireNonNull(relation.table());
    Query query = ModelQueryLog.table(db, table)
        .whereEq(table + "." + Objects.requireNonNull(relation.parentColumn()), parentKey);
    if (relation.kind() == RelationKind.MORPH_TO_MANY) {
      query.whereEq(
          table + "." + Objects.requireNonNull(relation.morphTypeColumn()),
          relation.morphTypeValue());
    }
    return query;
  }

  private static Relation relation(ModelMeta<?> meta, String name) {
    Relation relation = meta.relation(name);
    if (relation == null || !relation.kind().isPivot()) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no belongs-to-many relationship '" + name + "'");
    }
    return relation;
  }

  private static <T> Object parentKey(ModelMeta<T> meta, T parent, Relation relation) {
    Object key = Keys.normalize(meta.value(parent, relation.localKey()));
    if (!Keys.isSaved(key)) {
      throw new IllegalStateException(
          "cannot change '" + relation.name() + "' of a " + meta.type().getSimpleName()
              + " that is not saved");
    }
    return key;
  }

  private static Object relatedKey(Relation relation, @Nullable Object id) {
    ModelMeta<?> related = ModelMeta.of(relation.related());
    Object key = related.type().isInstance(id)
        ? relatedKey(related, id, relation.relatedKey())
        : Keys.normalize(id);
    if (key == null) {
      throw new IllegalArgumentException("'" + relation.name() + "': a key cannot be null");
    }
    return key;
  }

  /// The distinct related keys, in the order given; an element may be a key or a related
  /// model.
  private static Set<Object> relatedKeys(Relation relation, Collection<?> ids) {
    ModelMeta<?> related = ModelMeta.of(relation.related());
    Set<Object> keys = new LinkedHashSet<>(Math.max(16, ids.size() * 2));
    for (Object id : ids) {
      Object key = related.type().isInstance(id)
          ? relatedKey(related, id, relation.relatedKey())
          : Keys.normalize(id);
      if (key == null) {
        throw new IllegalArgumentException("'" + relation.name() + "': a key cannot be null");
      }
      keys.add(key);
    }
    return keys;
  }

  private static <R> Object relatedKey(ModelMeta<R> meta, Object model, String column) {
    return Keys.normalize(meta.value(meta.type().cast(model), column));
  }
}
