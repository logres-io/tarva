package io.belac.larajava.database.session;

import io.belac.larajava.database.schema.Schema;

/// Schema helper for the `sessions` table used by [DatabaseSessionStore], matching Laravel Go's
/// `session.CreateTable(ctx)` and Laravel Rust's `session::table!()`.
public final class SessionSchema {

  private SessionSchema() {}

  /// Creates the default `sessions` table.
  public static void createTable() {
    createTable("sessions");
  }

  /// Creates a sessions table with the given name.
  public static void createTable(String tableName) {
    Schema.create(tableName, table -> {
      table.string("id").primary();
      table.string("user_id").nullable().index();
      table.string("ip_address").length(45).nullable();
      table.text("user_agent").nullable();
      table.longText("payload");
      table.timestamp("last_activity").index();
    });
  }
}
