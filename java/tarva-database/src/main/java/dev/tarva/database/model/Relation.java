package dev.tarva.database.model;

import dev.tarva.ValueBased;
import org.jspecify.annotations.Nullable;

/// One relationship of a model, with every column name resolved (the processor fills in the
/// defaults, so the generated source shows the final names).
///
/// Whatever the kind, a parent matches its related rows where the parent's `localKey` equals
/// the related model's `relatedKey`, directly or through a pivot/intermediate `table`:
///
/// | kind | `localKey` (this model) | `relatedKey` (related model) |
/// |---|---|---|
/// | `BELONGS_TO` | the foreign key (`posts.user_id`) | the owner key (`users.id`) |
/// | `HAS_ONE`, `HAS_MANY` | the local key (`users.id`) | the foreign key (`posts.user_id`) |
/// | `BELONGS_TO_MANY` | the local key (`posts.id`) | the related key (`tags.id`) |
/// | `MORPH_ONE`, `MORPH_MANY` | the local key (`posts.id`) | `<morph>_id` (`comments.commentable_id`) |
/// | `MORPH_TO_MANY` | the local key (`posts.id`) | the related key (`tags.id`) |
/// | `HAS_ONE_THROUGH`, `HAS_MANY_THROUGH` | the local key (`users.id`) | `secondKey` (`comments.post_id`) |
///
/// @param name the relationship component's name (`user`, `comments`)
/// @param kind the kind of relationship
/// @param related the related model's record class
/// @param localKey the column on this model that is matched
/// @param relatedKey the column on the related model that is matched
/// @param table pivot table (`BELONGS_TO_MANY`, `MORPH_TO_MANY`) or through table (`HAS_*_THROUGH`)
/// @param parentColumn pivot parent key column, or `firstKey` on the through table
/// @param relatedColumn pivot related key column, or `secondLocalKey` on the through table
/// @param morphTypeColumn `<morph>_type` discriminator column (`MORPH_*` only)
/// @param morphTypeValue morph alias stored in `morphTypeColumn` (`MORPH_*` only)
/// @param through intermediate `@Model` class (`HAS_*_THROUGH` only)
@ValueBased
public record Relation(
    String name,
    RelationKind kind,
    Class<?> related,
    String localKey,
    String relatedKey,
    @Nullable String table,
    @Nullable String parentColumn,
    @Nullable String relatedColumn,
    @Nullable String morphTypeColumn,
    @Nullable String morphTypeValue,
    @Nullable Class<?> through) {

  public Relation {
    boolean hasJoinTable = table != null && parentColumn != null && relatedColumn != null;
    boolean noJoinTable = table == null && parentColumn == null && relatedColumn == null;
    boolean hasMorph = morphTypeColumn != null && morphTypeValue != null;
    boolean noMorph = morphTypeColumn == null && morphTypeValue == null;
    switch (kind) {
      case BELONGS_TO, HAS_ONE, HAS_MANY -> {
        if (!noJoinTable || !noMorph || through != null) {
          throw new IllegalArgumentException(
              "relation '" + name + "': a pivot table and its two columns are given for "
                  + "BELONGS_TO_MANY, and only for it");
        }
      }
      case BELONGS_TO_MANY -> {
        if (!hasJoinTable || !noMorph || through != null) {
          throw new IllegalArgumentException(
              "relation '" + name + "': a pivot table and its two columns are given for "
                  + "BELONGS_TO_MANY, and only for it");
        }
      }
      case MORPH_ONE, MORPH_MANY -> {
        if (!noJoinTable || !hasMorph || through != null) {
          throw new IllegalArgumentException(
              "relation '" + name + "': " + kind + " requires morphTypeColumn and morphTypeValue");
        }
      }
      case MORPH_TO_MANY -> {
        if (!hasJoinTable || !hasMorph || through != null) {
          throw new IllegalArgumentException(
              "relation '" + name + "': MORPH_TO_MANY requires pivot table, columns, and morph type");
        }
      }
      case HAS_ONE_THROUGH, HAS_MANY_THROUGH -> {
        if (!hasJoinTable || !noMorph || through == null) {
          throw new IllegalArgumentException(
              "relation '" + name + "': " + kind + " requires through model, table, and keys");
        }
      }
    }
  }

  /// Backward-compatible constructor for non-morph, non-through relationships.
  public Relation(
      String name,
      RelationKind kind,
      Class<?> related,
      String localKey,
      String relatedKey,
      @Nullable String table,
      @Nullable String parentColumn,
      @Nullable String relatedColumn) {
    this(
        name,
        kind,
        related,
        localKey,
        relatedKey,
        table,
        parentColumn,
        relatedColumn,
        null,
        null,
        null);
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

  /// `@MorphOne`: `morphTypeColumn = morphTypeValue` and `foreignKey = localKey` on the related
  /// model.
  public static Relation morphOne(
      String name,
      Class<?> related,
      String morphTypeColumn,
      String morphTypeValue,
      String foreignKey,
      String localKey) {
    return new Relation(
        name,
        RelationKind.MORPH_ONE,
        related,
        localKey,
        foreignKey,
        null,
        null,
        null,
        morphTypeColumn,
        morphTypeValue,
        null);
  }

  /// `@MorphMany`: `morphTypeColumn = morphTypeValue` and `foreignKey = localKey` on the related
  /// model.
  public static Relation morphMany(
      String name,
      Class<?> related,
      String morphTypeColumn,
      String morphTypeValue,
      String foreignKey,
      String localKey) {
    return new Relation(
        name,
        RelationKind.MORPH_MANY,
        related,
        localKey,
        foreignKey,
        null,
        null,
        null,
        morphTypeColumn,
        morphTypeValue,
        null);
  }

  /// `@MorphToMany`: morph pivot `table` pairs `morphTypeColumn = morphTypeValue` and
  /// `parentColumn = localKey` with `relatedColumn = relatedKey`.
  public static Relation morphToMany(
      String name,
      Class<?> related,
      String table,
      String morphTypeColumn,
      String morphTypeValue,
      String parentColumn,
      String relatedColumn,
      String localKey,
      String relatedKey) {
    return new Relation(
        name,
        RelationKind.MORPH_TO_MANY,
        related,
        localKey,
        relatedKey,
        table,
        parentColumn,
        relatedColumn,
        morphTypeColumn,
        morphTypeValue,
        null);
  }

  /// `@HasOneThrough`: joins `through` (`table.firstKey = this.localKey`) to `related`
  /// (`related.secondKey = table.secondLocalKey`).
  public static Relation hasOneThrough(
      String name,
      Class<?> related,
      Class<?> through,
      String table,
      String firstKey,
      String secondKey,
      String localKey,
      String secondLocalKey) {
    return new Relation(
        name,
        RelationKind.HAS_ONE_THROUGH,
        related,
        localKey,
        secondKey,
        table,
        firstKey,
        secondLocalKey,
        null,
        null,
        through);
  }

  /// `@HasManyThrough`: joins `through` (`table.firstKey = this.localKey`) to `related`
  /// (`related.secondKey = table.secondLocalKey`).
  public static Relation hasManyThrough(
      String name,
      Class<?> related,
      Class<?> through,
      String table,
      String firstKey,
      String secondKey,
      String localKey,
      String secondLocalKey) {
    return new Relation(
        name,
        RelationKind.HAS_MANY_THROUGH,
        related,
        localKey,
        secondKey,
        table,
        firstKey,
        secondLocalKey,
        null,
        null,
        through);
  }

  /// The foreign-key column: on this model for `BELONGS_TO`, on the related model for
  /// `HAS_ONE`, `HAS_MANY`, `MORPH_ONE`, and `MORPH_MANY`. Pivot and through relations have none
  /// ([IllegalStateException]).
  public String foreignKey() {
    return switch (kind) {
      case BELONGS_TO -> localKey;
      case HAS_ONE, HAS_MANY, MORPH_ONE, MORPH_MANY -> relatedKey;
      case BELONGS_TO_MANY, MORPH_TO_MANY, HAS_ONE_THROUGH, HAS_MANY_THROUGH ->
          throw new IllegalStateException(
              "relation '" + name + "' is " + kind + ": use parentColumn and relatedColumn");
    };
  }
}
