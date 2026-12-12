package app.database.migrations;

import io.belac.larajava.database.migrations.Migration;
import java.util.List;

/// Every migration, in the order they were written.
public final class Migrations {

  public static final List<Migration> ALL = List.of(
      Migration.of("2026_12_01_000000_create_users_table", CreateUsersTable::run),
      Migration.of("2026_12_01_000001_create_posts_table", CreatePostsTable::run),
      Migration.of("2026_12_01_000002_create_comments_table", CreateCommentsTable::run));

  private Migrations() {}
}
