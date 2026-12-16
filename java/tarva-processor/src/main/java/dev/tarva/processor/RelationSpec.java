package dev.tarva.processor;

import javax.lang.model.element.TypeElement;

/// A relationship component with its keys resolved, as the runtime `Relation` holds them.
final class RelationSpec implements ComponentSpec {

  final String name;
  final RelationKind kind;
  /// The related model's record.
  final TypeElement related;
  /// The column on this model that is matched.
  final String localKey;
  /// The column on the related model that is matched.
  final String relatedKey;
  /// The pivot or through table and its columns, else null.
  final String table;
  final String parentColumn;
  final String relatedColumn;
  /// Morph discriminator column and alias for `MORPH_*`, else null.
  final String morphTypeColumn;
  final String morphTypeValue;
  /// Intermediate model record for `HAS_*_THROUGH`, else null.
  final TypeElement through;

  RelationSpec(
      String name,
      RelationKind kind,
      TypeElement related,
      String localKey,
      String relatedKey,
      String table,
      String parentColumn,
      String relatedColumn) {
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

  RelationSpec(
      String name,
      RelationKind kind,
      TypeElement related,
      String localKey,
      String relatedKey,
      String table,
      String parentColumn,
      String relatedColumn,
      String morphTypeColumn,
      String morphTypeValue,
      TypeElement through) {
    this.name = name;
    this.kind = kind;
    this.related = related;
    this.localKey = localKey;
    this.relatedKey = relatedKey;
    this.table = table;
    this.parentColumn = parentColumn;
    this.relatedColumn = relatedColumn;
    this.morphTypeColumn = morphTypeColumn;
    this.morphTypeValue = morphTypeValue;
    this.through = through;
  }

  @Override
  public String name() {
    return name;
  }
}
