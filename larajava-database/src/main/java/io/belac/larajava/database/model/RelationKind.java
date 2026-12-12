package io.belac.larajava.database.model;

/// The kind of a [Relation].
public enum RelationKind {
  /// One related model, through a foreign key on this model ([BelongsTo]).
  BELONGS_TO,
  /// One related model, through a foreign key on the related model ([HasOne]).
  HAS_ONE,
  /// A list of related models, through a foreign key on the related model ([HasMany]).
  HAS_MANY,
  /// A list of related models, through a pivot table ([BelongsToMany]).
  BELONGS_TO_MANY;

  /// Whether the component is a `List`.
  public boolean isMany() {
    return this == HAS_MANY || this == BELONGS_TO_MANY;
  }
}
