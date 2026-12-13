package io.belac.larajava.processor;

/// One component of a model record, in declaration order: a column, a relationship or a count.
sealed interface ComponentSpec permits ColumnSpec, RelationSpec, CountSpec, AggregateSpec {

  /// The component's name.
  String name();
}
