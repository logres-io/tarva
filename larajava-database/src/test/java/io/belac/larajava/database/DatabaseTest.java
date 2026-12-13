package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.MutableClock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseTest {

  @TempDir Path dir;

  private static Set<String> platformThreadNames() {
    return Thread.getAllStackTraces().keySet().stream()
        .map(Thread::getName)
        .collect(Collectors.toSet());
  }

  @Test
  void bootsAsAServiceBindsDbAndClosesWithTheApp() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite://" + dir.resolve("app.db").toAbsolutePath())))
        .withClock(clock)
        .withThreads(Threads.create(1))
        .withServices(Database.KEY, Database::boot)
        .build();
    Database db;
    try {
      db = app.call(() -> {
        DB.unprepared("create table t (x integer)");
        DB.exec("insert into t values (?)", 7);
        assertThat(DB.selectOne(Long.class, "select x from t")).isEqualTo(7L);
        assertThat(DB.connection().dialect()).isEqualTo(Dialect.SQLITE);
        assertThat(DB.connection().clock()).isSameAs(clock);
        return DB.connection();
      });
      assertThat(db.isClosed()).isFalse();
    } finally {
      app.close();
    }

    assertThat(db.isClosed()).isTrue();
    assertThatThrownBy(() -> db.select(Long.class, "select 1")).isInstanceOf(QueryException.class);
  }

  @Test
  void dbFailsClearlyOutsideAnApp() {
    assertThatThrownBy(() -> DB.select(Long.class, "select 1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("database");
  }

  @Test
  void theDatabaseFileExistsAndTheTestHelperDeletesIt() throws Exception {
    Path file;
    try (TestDatabase test = TestDatabase.open()) {
      file = test.file();
      test.run(() -> DB.unprepared("create table t (x integer)"));
      assertThat(Files.exists(file)).isTrue();
    }
    assertThat(Files.exists(file)).isFalse();
    assertThat(Files.exists(file.getParent())).isFalse();
  }

  @Test
  void everySqliteConnectionGetsTheSamePragmas() {
    try (TestDatabase test = TestDatabase.open()) {
      Database db = test.db();
      String pragmas = "select (select journal_mode from pragma_journal_mode) || ',' "
          + "|| (select foreign_keys from pragma_foreign_keys) || ',' "
          + "|| (select timeout from pragma_busy_timeout)";

      // Two connections at once: one held by the transaction, one for the query inside a task.
      String inTransaction;
      List<String> outside;
      try {
        inTransaction = db.transactionValue(() -> db.selectOne(String.class, pragmas));
        outside = io.belac.larajava.foundation.Tasks.all(
            () -> db.selectOne(String.class, pragmas), () -> db.selectOne(String.class, pragmas));
      } catch (Exception e) {
        throw new AssertionError(e);
      }

      assertThat(inTransaction).isEqualTo("wal,1,5000");
      assertThat(outside).containsOnly("wal,1,5000");
    }
  }

  @Test
  void runsQueriesOnAVirtualThread() throws Exception {
    try (TestDatabase test = TestDatabase.open()) {
      AtomicReference<Object> result = new AtomicReference<>();
      Thread thread = Thread.ofVirtual().start(() -> {
        try {
          test.db().transaction(() -> test.db().exec("create table t (x integer)"));
          result.set(test.db().selectOne(Long.class, "select ? + 1", 41));
        } catch (Exception | AssertionError e) {
          result.set(e);
        }
      });
      thread.join();

      assertThat(thread.isVirtual()).isTrue();
      assertThat(result.get()).isEqualTo(42L);
    }
  }

  @Test
  void thePoolStartsNoPlatformThreads() throws Exception {
    Set<String> before = platformThreadNames();
    Threads threads = Threads.create(1);
    Database db = Database.open(
        DatabaseConfig.of("sqlite://" + dir.resolve("pool.db").toAbsolutePath()),
        threads, MutableClock.startingAtEpochOf2026());
    try {
      db.unprepared("create table t (x integer)");
      db.transaction(() -> db.exec("insert into t values (1)"));
      assertThat(db.selectOne(Long.class, "select count(*) from t")).isEqualTo(1L);

      Set<String> started = platformThreadNames();
      started.removeAll(before);
      assertThat(started).noneMatch(name -> {
        String n = name.toLowerCase(Locale.ROOT);
        return n.contains("db-pool") || n.contains("housekeeper") || n.contains("larajava-");
      });
    } finally {
      db.close();
    }
    assertThat(threads.scheduler().isShutdown()).as("closing the pool leaves the app's scheduler").isFalse();
    threads.close();
  }
}
