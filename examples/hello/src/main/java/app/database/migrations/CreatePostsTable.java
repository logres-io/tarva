package app.database.migrations;

import io.belac.larajava.database.schema.Schema;

/// Creates `posts`.
final class CreatePostsTable {

  private CreatePostsTable() {}

  static void run() {
    Schema.create("posts", table -> {
      table.id();
      table.foreignId("user_id").constrained().cascadeOnDelete();
      table.string("title").unique();
      table.text("body");
      table.timestamp("published_at").nullable().index();
      table.timestamp("last_commented_at").nullable();
      table.timestamps();
    });
  }
}
