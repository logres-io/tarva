package io.belac.larajava.database.model;

/// Aggregate functions supported on relationships (`withSum`, `withAvg`, `withMin`, `withMax`,
/// `withExists`).
public enum AggregateKind {
  SUM("sum"),
  AVG("avg"),
  MIN("min"),
  MAX("max"),
  EXISTS("exists");

  private final String sqlFunction;

  AggregateKind(String sqlFunction) {
    this.sqlFunction = sqlFunction;
  }

  public String sqlFunction() {
    return sqlFunction;
  }
}
