package app.database.migrations;

import dev.seroni.database.schema.Schema;

/// Creates `users`.
final class CreateUsersTable {

  private CreateUsersTable() {}

  static void run() {
    Schema.create("users", table -> {
      table.id();
      table.string("name");
      table.string("email").unique();
      table.timestamps();
    });
  }
}
