package io.belac.larajava.database.migrations;

import io.belac.larajava.ValueBased;

/// One step of the schema. Names sort in the order the migrations run, so start them with a
/// date: `2026_11_10_120000_create_posts_table`.
///
/// ```java
/// public static final List<Migration> ALL = List.of(
///     Migration.of("2026_11_10_120000_create_posts_table", CreatePostsTable::run));
/// ```
///
/// A transactional migration (the default) runs with its `migrations` row in one transaction,
/// so a failure leaves nothing behind on PostgreSQL and SQLite. MySQL and MariaDB commit DDL as
/// it runs, so a failed migration there may stay half done; use [#withoutTransaction()] for one
/// that must not run in a transaction.
@ValueBased
public record Migration(String name, MigrationBody body, boolean transactional) {

  public Migration {
    if (name.isBlank()) {
      throw new IllegalArgumentException("a migration needs a name");
    }
  }

  public static Migration of(String name, MigrationBody body) {
    return new Migration(name, body, true);
  }

  /// This migration, run statement by statement and recorded afterwards.
  public Migration withoutTransaction() {
    return new Migration(name, body, false);
  }
}
