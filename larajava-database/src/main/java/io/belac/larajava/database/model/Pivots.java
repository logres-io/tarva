package io.belac.larajava.database.model;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.query.Query;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// Writes to the pivot table of a belongs-to-many relationship, for [Models#attach],
/// [Models#detach] and [Models#sync].
final class Pivots {

  private Pivots() {}

  static <T> void attach(Database db, T parent, String name, Collection<?> ids) {
    ModelMeta<T> meta = Models.metaOf(parent);
    Relation relation = relation(meta, name);
    Object parentKey = parentKey(meta, parent, relation);
    insert(db, relation, parentKey, relatedKeys(relation, ids));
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
        if (!wanted.contains(key)) {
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

  private static void insert(
      Database db, Relation relation, Object parentKey, Collection<Object> keys) {
    for (List<Object> chunk : Keys.chunks(keys)) {
      Values[] rows = new Values[chunk.size()];
      for (int i = 0; i < rows.length; i++) {
        rows[i] = Values.of(relation.parentColumn(), parentKey, relation.relatedColumn(),
            chunk.get(i));
      }
      ModelQueryLog.table(db, relation.table()).insert(rows);
    }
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
    return ModelQueryLog.table(db, relation.table())
        .whereEq(relation.table() + "." + relation.parentColumn(), parentKey);
  }

  private static Relation relation(ModelMeta<?> meta, String name) {
    Relation relation = meta.relation(name);
    if (relation == null || relation.kind() != RelationKind.BELONGS_TO_MANY) {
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
