package io.belac.larajava.processor;

/// A related aggregate component (`@Sum`, `@Avg`, `@Min`, `@Max`, `@Exists`).
final class AggregateSpec implements ComponentSpec {

  final String name;
  final String relation;
  final String column;
  /// `SUM`, `AVG`, `MIN`, `MAX`, or `EXISTS`.
  final String kind;
  final ColumnType valueType;

  AggregateSpec(String name, String relation, String column, String kind, ColumnType valueType) {
    this.name = name;
    this.relation = relation;
    this.column = column;
    this.kind = kind;
    this.valueType = valueType;
  }

  @Override
  public String name() {
    return name;
  }
}
