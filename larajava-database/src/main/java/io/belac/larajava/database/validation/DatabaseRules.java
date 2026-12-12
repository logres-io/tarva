package io.belac.larajava.database.validation;

/// `unique` and `exists` by table and column, for `import static`.
///
/// ```java
/// field(StoreUser_.EMAIL, required(), DatabaseRules.unique("users", "email").ignore(id))
/// ```
public final class DatabaseRules {

  private DatabaseRules() {}

  /// No row of `table` has the field's value in `column`. [UniqueRule#ignore] leaves out a row
  /// by its `id` column.
  public static UniqueRule unique(String table, String column) {
    return new UniqueRule(Lookup.of(table, column, "id"));
  }

  /// A row of `table` has the field's value in `column`.
  public static ExistsRule exists(String table, String column) {
    return new ExistsRule(Lookup.of(table, column, "id"));
  }
}
