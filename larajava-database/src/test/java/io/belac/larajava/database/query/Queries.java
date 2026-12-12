package io.belac.larajava.database.query;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import org.jspecify.annotations.Nullable;

/// Test helpers: queries compiled for any dialect without a database, and the tables the
/// SQLite tests run against.
final class Queries {

  private Queries() {}

  /// A query on `table` that can only be compiled, for `dialect`.
  static Query on(Dialect dialect, String table) {
    return new Query(null, Grammar.of(dialect), table);
  }

  /// A fresh SQLite database with `users`, `posts` and `counters` tables.
  static TestDatabase open() {
    TestDatabase test = TestDatabase.open();
    test.unprepared("""
        create table users (
          id integer primary key autoincrement,
          name text not null,
          email text not null unique
        );
        create table posts (
          id integer primary key autoincrement,
          user_id integer,
          title text not null,
          votes integer not null default 0,
          rating real,
          body text
        );
        create table counters (
          name text primary key,
          hits integer not null default 0,
          note text
        );
        """);
    return test;
  }

  /// Inserts a post and returns its id.
  static long post(Database db, @Nullable Long userId, String title, int votes) {
    return Query.table(db, "posts")
        .insertGetId(Values.of("user_id", userId, "title", title, "votes", votes));
  }
}
