package io.belac.larajava.database.migrations;

import io.belac.larajava.database.schema.Schema;

/// Migrations the tests run: each creates a table named after its suffix.
final class TestMigrations {

  private TestMigrations() {}

  static Migration create(String name, String table) {
    return Migration.of(name, () -> Schema.create(table, t -> t.id()));
  }

  /// Creates a table, then fails.
  static Migration failing(String name, String table) {
    return Migration.of(name, () -> {
      Schema.create(table, t -> t.id());
      throw new IllegalStateException("boom in " + name);
    });
  }
}
