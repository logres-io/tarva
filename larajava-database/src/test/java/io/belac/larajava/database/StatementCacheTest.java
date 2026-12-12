package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.database.schema.Schema;
import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatementCacheTest {

  @Test
  void reusesPreparedStatementsAcrossQueriesAndWrites() throws Exception {
    try (TestDatabase t = TestDatabase.open()) {
      t.unprepared("create table items (id integer primary key autoincrement, name text not null)");
      StatementCache cache = t.db().statementCache();
      assertThat(cache).isNotNull();

      t.run(() -> {
        ExecResult first = DB.exec("insert into items (name) values (?)", "one");
        ExecResult second = DB.exec("insert into items (name) values (?)", "two");
        ExecResult third = DB.exec("insert into items (name) values (?)", "three");
        assertThat(first.lastInsertId()).isEqualTo(1L);
        assertThat(second.lastInsertId()).isEqualTo(2L);
        assertThat(third.lastInsertId()).isEqualTo(3L);

        assertThat(DB.selectOne(String.class, "select name from items where id = ?", 1L))
            .isEqualTo("one");
        assertThat(DB.selectOne(String.class, "select name from items where id = ?", 2L))
            .isEqualTo("two");
        assertThat(DB.selectOne(String.class, "select name from items where id = ?", 3L))
            .isEqualTo("three");
      });

      // Two distinct SQL strings: 2 misses + 4 hits.
      assertThat(cache.cachedCount()).isEqualTo(2);
      assertThat(cache.misses()).isEqualTo(2);
      assertThat(cache.hits()).isEqualTo(4);
    }
  }

  @Test
  void evictsLeastRecentlyUsedStatementWhenFull(@TempDir Path dir) {
    DatabaseConfig config = new DatabaseConfig(
        DatabaseUrl.parse("sqlite://" + dir.resolve("lru.db").toAbsolutePath()),
        1, 0, Duration.ofSeconds(10), Duration.ofSeconds(60), 2);
    try (Threads threads = Threads.create(1);
        Database db = Database.open(config, threads, InstantSource.system())) {
      db.unprepared("create table t (id integer primary key)");
      db.exec("insert into t (id) values (?)", 1L);
      StatementCache cache = db.statementCache();
      assertThat(cache).isNotNull();

      String q1 = "select id from t where id = ?";
      String q2 = "select id + 1 from t where id = ?";
      String q3 = "select id + 2 from t where id = ?";

      // Fill cache to capacity 2: [q1, q2]
      assertThat(db.selectOne(Long.class, q1, 1L)).isEqualTo(1L);
      assertThat(db.selectOne(Long.class, q2, 1L)).isEqualTo(2L);
      // Touch q1 so q2 becomes least recently used: [q2, q1]
      assertThat(db.selectOne(Long.class, q1, 1L)).isEqualTo(1L);
      // Insert q3 -> evicts q2, keeps q1 and q3.
      assertThat(db.selectOne(Long.class, q3, 1L)).isEqualTo(3L);

      assertThat(cache.cachedCount()).isEqualTo(2);
      long missesBefore = cache.misses();
      // q1 must still be cached (hit); q2 was evicted (miss).
      assertThat(db.selectOne(Long.class, q1, 1L)).isEqualTo(1L);
      assertThat(cache.misses()).isEqualTo(missesBefore);
      assertThat(db.selectOne(Long.class, q2, 1L)).isEqualTo(2L);
      assertThat(cache.misses()).isEqualTo(missesBefore + 1);
    }
  }

  @Test
  void zeroCapacityDisablesCaching(@TempDir Path dir) {
    DatabaseConfig config = new DatabaseConfig(
        DatabaseUrl.parse("sqlite://" + dir.resolve("nocache.db").toAbsolutePath()),
        1, 0, Duration.ofSeconds(10), Duration.ofSeconds(60), 0);
    try (Threads threads = Threads.create(1);
        Database db = Database.open(config, threads, InstantSource.system())) {
      assertThat(db.statementCache()).isNull();
      db.unprepared("create table t (id integer primary key)");
      db.exec("insert into t (id) values (?)", 42L);
      assertThat(db.selectOne(Long.class, "select id from t where id = ?", 42L)).isEqualTo(42L);
    }
  }

  @Test
  void invalidatesCachedStatementsAfterSchemaChange() throws Exception {
    try (TestDatabase t = TestDatabase.open()) {
      t.run(() -> {
        Schema.create("notes", table -> {
          table.id();
          table.string("title");
        });
        DB.exec("insert into notes (title) values (?)", "first");
        Row before = DB.selectOne(Row.class, "select * from notes where id = ?", 1L);
        assertThat(before.string("title")).isEqualTo("first");
        assertThat(before.has("body")).isFalse();

        // Alter table adds a column; the cached `select *` must be invalidated so sqlite-jdbc
        // sees the new column instead of keeping stale metadata.
        Schema.alter("notes", table -> table.string("body").nullable());
        DB.exec("update notes set body = ? where id = ?", "hello", 1L);

        Row after = DB.selectOne(Row.class, "select * from notes where id = ?", 1L);
        assertThat(after.string("title")).isEqualTo("first");
        assertThat(after.string("body")).isEqualTo("hello");
      });
    }
  }

  @Test
  void transactionControlDoesNotFlushTheCache() throws Exception {
    try (TestDatabase t = TestDatabase.open()) {
      t.unprepared("create table nums (id integer primary key)");
      t.db().exec("insert into nums (id) values (?)", 1L);
      StatementCache cache = t.db().statementCache();
      assertThat(cache).isNotNull();

      String sql = "select id from nums where id = ?";
      assertThat(t.db().selectOne(Long.class, sql, 1L)).isEqualTo(1L);
      long hitsBefore = cache.hits();

      t.db().transaction(() -> {
        assertThat(t.db().selectOne(Long.class, sql, 1L)).isEqualTo(1L);
        t.db().transaction(() -> {
          assertThat(t.db().selectOne(Long.class, sql, 1L)).isEqualTo(1L);
        });
      });

      assertThat(cache.hits()).isEqualTo(hitsBefore + 2);
    }
  }

  @Test
  void handlesReentrantSameSqlOnTheSameTransactionConnection() throws Exception {
    try (TestDatabase t = TestDatabase.open()) {
      t.unprepared("create table nodes (id integer primary key, parent_id integer)");
      t.db().exec("insert into nodes (id, parent_id) values (?, ?)", 1L, null);
      t.db().exec("insert into nodes (id, parent_id) values (?, ?)", 2L, 1L);
      t.db().exec("insert into nodes (id, parent_id) values (?, ?)", 3L, 2L);

      String sql = "select id, parent_id from nodes where id = ?";
      List<Long> visited = new ArrayList<>();
      t.db().transaction(() -> t.db().selectEach(outer -> {
        visited.add(outer.longValue("id"));
        Long parent = outer.longOrNull("parent_id");
        if (parent != null) {
          // Runs the exact same SQL on the same connection while the outer ResultSet is open.
          Row inner = t.db().selectOne(Row.class, sql, parent);
          visited.add(inner.longValue("id"));
        }
      }, sql, 3L));

      assertThat(visited).containsExactly(3L, 2L);
    }
  }

  @Test
  void skipsCachingOverlongSqlAndEvictsOnError() {
    try (TestDatabase t = TestDatabase.open()) {
      t.unprepared("create table items (id integer primary key, code text unique not null)");
      StatementCache cache = t.db().statementCache();
      assertThat(cache).isNotNull();

      String longSql = "select " + "1 + ".repeat(600) + "0";
      assertThat(longSql.length()).isGreaterThan(StatementCache.MAX_SQL_LENGTH);
      assertThat(t.db().selectOne(Long.class, longSql)).isEqualTo(600L);
      assertThat(cache.cachedCount()).isZero();

      String insert = "insert into items (code) values (?)";
      t.db().exec(insert, "dup");
      assertThat(cache.cachedCount()).isEqualTo(1);
      assertThatThrownBy(() -> t.db().exec(insert, "dup"))
          .isInstanceOf(QueryException.class);
      // The failing statement is evicted rather than returned in an unknown state.
      assertThat(cache.cachedCount()).isZero();
    }
  }

  @Test
  void closeClearsAllCachedStatements() {
    TestDatabase t = TestDatabase.open();
    t.unprepared("create table t (id integer primary key)");
    t.db().exec("insert into t (id) values (?)", 1L);
    t.db().selectOne(Long.class, "select id from t where id = ?", 1L);
    StatementCache cache = t.db().statementCache();
    assertThat(cache).isNotNull();
    assertThat(cache.cachedCount()).isGreaterThan(0);

    t.close();
    assertThat(cache.cachedCount()).isZero();
  }
}
