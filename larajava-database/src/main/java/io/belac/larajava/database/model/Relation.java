package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// One relationship of a model, with every column name resolved (the processor fills in the
/// defaults, so the generated source shows the final names).
///
/// Whatever the kind, a parent matches its related rows where the parent's `localKey` equals
/// the related model's `relatedKey`, directly or, for [RelationKind#BELONGS_TO_MANY], through
/// the pivot `table`:
///
/// | kind | `localKey` (this model) | `relatedKey` (related model) |
/// |---|---|---|
/// | `BELONGS_TO` | the foreign key (`posts.user_id`) | the owner key (`users.id`) |
/// | `HAS_ONE`, `HAS_MANY` | the local key (`users.id`) | the foreign key (`posts.user_id`) |
/// | `BELONGS_TO_MANY` | the local key (`posts.id`) | the related key (`tags.id`) |
///
/// @param name the relationship component's name (`user`, `comments`)
/// @param kind the kind of relationship
/// @param related the related model's record class
/// @param localKey the column on this model that is matched
/// @param relatedKey the column on the related model that is matched
/// @param table the pivot table; set only for `BELONGS_TO_MANY`
/// @param parentColumn the pivot column holding `localKey` values; set only for
///     `BELONGS_TO_MANY`
/// @param relatedColumn the pivot column holding `relatedKey` values; set only for
///     `BELONGS_TO_MANY`
@ValueBased
public record Relation(
    String name,
    RelationKind kind,
    Class<?> related,
    String localKey,
    String relatedKey,
    @Nullable String table,
    @Nullable String parentColumn,
    @Nullable String relatedColumn) {

  public Relation {
    boolean pivot = table != null && parentColumn != null && relatedColumn != null;
    boolean none = table == null && parentColumn == null && relatedColumn == null;
    if (kind == RelationKind.BELONGS_TO_MANY ? !pivot : !none) {
      throw new IllegalArgumentException(
          "relation '" + name + "': a pivot table and its two columns are given for "
              + "BELONGS_TO_MANY, and only for it");
    }
  }

  /// `@BelongsTo`: `foreignKey` on this model points at `ownerKey` on the related model.
  public static Relation belongsTo(
      String name, Class<?> related, String foreignKey, String ownerKey) {
    return new Relation(
        name, RelationKind.BELONGS_TO, related, foreignKey, ownerKey, null, null, null);
  }

  /// `@HasOne`: `foreignKey` on the related model points at `localKey` on this model.
  public static Relation hasOne(String name, Class<?> related, String foreignKey, String localKey) {
    return new Relation(name, RelationKind.HAS_ONE, related, localKey, foreignKey, null, null, null);
  }

  /// `@HasMany`: `foreignKey` on the related model points at `localKey` on this model.
  public static Relation hasMany(
      String name, Class<?> related, String foreignKey, String localKey) {
    return new Relation(
        name, RelationKind.HAS_MANY, related, localKey, foreignKey, null, null, null);
  }

  /// `@BelongsToMany`: pivot `table` pairs `parentColumn` (holding `localKey` of this model)
  /// with `relatedColumn` (holding `relatedKey` of the related model).
  public static Relation belongsToMany(
      String name,
      Class<?> related,
      String table,
      String parentColumn,
      String relatedColumn,
      String localKey,
      String relatedKey) {
    return new Relation(
        name, RelationKind.BELONGS_TO_MANY, related, localKey, relatedKey, table, parentColumn,
        relatedColumn);
  }

  /// The foreign-key column: on this model for `BELONGS_TO`, on the related model for
  /// `HAS_ONE` and `HAS_MANY`. A `BELONGS_TO_MANY` has none ([IllegalStateException]); its
  /// keys are the pivot columns.
  public String foreignKey() {
    return switch (kind) {
      case BELONGS_TO -> localKey;
      case HAS_ONE, HAS_MANY -> relatedKey;
      case BELONGS_TO_MANY -> throw new IllegalStateException(
          "relation '" + name + "' is BELONGS_TO_MANY: use parentColumn and relatedColumn");
    };
  }
}
