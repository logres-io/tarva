package io.belac.larajava.processor;

/// The relationship annotations, with the `Relation` factory each one generates.
enum RelationKind {
  BELONGS_TO(Names.BELONGS_TO, "BelongsTo", "belongsTo", false),
  HAS_ONE(Names.HAS_ONE, "HasOne", "hasOne", false),
  HAS_MANY(Names.HAS_MANY, "HasMany", "hasMany", true),
  BELONGS_TO_MANY(Names.BELONGS_TO_MANY, "BelongsToMany", "belongsToMany", true);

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
