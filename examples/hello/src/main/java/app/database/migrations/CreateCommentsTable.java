package app.database.migrations;

import dev.seroni.database.schema.Schema;

/// Creates `comments`.
final class CreateCommentsTable {

  private CreateCommentsTable() {}

  static void run() {
    Schema.create("comments", table -> {
      table.id();
      table.foreignId("post_id").constrained().cascadeOnDelete();
      table.foreignId("user_id").constrained().cascadeOnDelete();
      table.text("body");
      table.timestamps();
    });
  }
}
