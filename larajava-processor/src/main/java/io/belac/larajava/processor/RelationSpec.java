package io.belac.larajava.processor;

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
  /// The pivot table and its columns for `BELONGS_TO_MANY`, else null.
  final String table;
  final String parentColumn;
  final String relatedColumn;

  RelationSpec(
      String name,
      RelationKind kind,
      TypeElement related,
      String localKey,
      String relatedKey,
      String table,
      String parentColumn,
      String relatedColumn) {
    this.name = name;
    this.kind = kind;
    this.related = related;
    this.localKey = localKey;
    this.relatedKey = relatedKey;
    this.table = table;
    this.parentColumn = parentColumn;
    this.relatedColumn = relatedColumn;
  }

  @Override
  public String name() {
    return name;
  }
}
