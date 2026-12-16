package dev.tarva.processor;

/// The relationship annotations, with the `Relation` factory each one generates.
enum RelationKind {
  BELONGS_TO(Names.BELONGS_TO, "BelongsTo", "belongsTo", false),
  HAS_ONE(Names.HAS_ONE, "HasOne", "hasOne", false),
  HAS_MANY(Names.HAS_MANY, "HasMany", "hasMany", true),
  BELONGS_TO_MANY(Names.BELONGS_TO_MANY, "BelongsToMany", "belongsToMany", true),
  MORPH_ONE(Names.MORPH_ONE, "MorphOne", "morphOne", false),
  MORPH_MANY(Names.MORPH_MANY, "MorphMany", "morphMany", true),
  MORPH_TO_MANY(Names.MORPH_TO_MANY, "MorphToMany", "morphToMany", true),
  HAS_ONE_THROUGH(Names.HAS_ONE_THROUGH, "HasOneThrough", "hasOneThrough", false),
  HAS_MANY_THROUGH(Names.HAS_MANY_THROUGH, "HasManyThrough", "hasManyThrough", true);

  final String annotation;
  final String simpleName;
  final String factory;
  final boolean many;

  RelationKind(String annotation, String simpleName, String factory, boolean many) {
    this.annotation = annotation;
    this.simpleName = simpleName;
    this.factory = factory;
    this.many = many;
  }
}
