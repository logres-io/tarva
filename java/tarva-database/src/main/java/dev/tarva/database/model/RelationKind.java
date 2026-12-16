package dev.tarva.database.model;

/// The kind of a [Relation].
public enum RelationKind {
  /// One related model, through a foreign key on this model ([BelongsTo]).
  BELONGS_TO,
  /// One related model, through a foreign key on the related model ([HasOne]).
  HAS_ONE,
  /// A list of related models, through a foreign key on the related model ([HasMany]).
  HAS_MANY,
  /// A list of related models, through a pivot table ([BelongsToMany]).
  BELONGS_TO_MANY,
  /// One polymorphic child model ([MorphOne]).
  MORPH_ONE,
  /// A list of polymorphic child models ([MorphMany]).
  MORPH_MANY,
  /// A list of polymorphic many-to-many models through a morph pivot table ([MorphToMany]).
  MORPH_TO_MANY,
  /// One related model reached through an intermediate model ([HasOneThrough]).
  HAS_ONE_THROUGH,
  /// A list of related models reached through an intermediate model ([HasManyThrough]).
  HAS_MANY_THROUGH;

  /// Whether the component is a `List`.
  public boolean isMany() {
    return this == HAS_MANY
        || this == BELONGS_TO_MANY
        || this == MORPH_MANY
        || this == MORPH_TO_MANY
        || this == HAS_MANY_THROUGH;
  }

  /// Whether the relationship joins through a pivot table.
  public boolean isPivot() {
    return this == BELONGS_TO_MANY || this == MORPH_TO_MANY;
  }

  /// Whether the relationship traverses an intermediate model table.
  public boolean isThrough() {
    return this == HAS_ONE_THROUGH || this == HAS_MANY_THROUGH;
  }

  /// Whether the relationship filters by a polymorphic type discriminator column.
  public boolean isMorph() {
    return this == MORPH_ONE || this == MORPH_MANY || this == MORPH_TO_MANY;
  }
}
