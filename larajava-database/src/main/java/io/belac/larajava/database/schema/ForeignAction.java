package io.belac.larajava.database.schema;

/// What a foreign key does to a row when the row it points at is deleted or updated.
enum ForeignAction {
  CASCADE("cascade"),
  RESTRICT("restrict"),
  SET_NULL("set null"),
  NO_ACTION("no action");

  private final String sql;

  ForeignAction(String sql) {
    this.sql = sql;
  }

  String sql() {
    return sql;
  }
}
