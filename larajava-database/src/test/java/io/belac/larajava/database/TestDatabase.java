package io.belac.larajava.database;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/// A fresh SQLite database in a temporary file, inside an application of its own (with its own
/// threads) that binds [Database.KEY], so `DB.*`, `Schema.*` and the like work inside [#call]
/// and [#run]. Closing it closes the app and deletes the files.
///
/// ```java
/// try (TestDatabase t = TestDatabase.open()) {
///   t.run(() -> DB.unprepared("create table posts (id integer primary key, title text)"));
///   Database db = t.db(); // or use it directly
/// }
/// ```
public final class TestDatabase implements AutoCloseable {

  private final Path dir;
  private final Path file;
  private final Application app;
  private final Database db;

  private TestDatabase(Path dir, Path file, Application app, Database db) {
    this.dir = dir;
    this.file = file;
    this.app = app;
    this.db = db;
  }

  public static TestDatabase open() {
    return open(Map.of());
  }

  /// With extra environment variables, such as `DB_MAX_CONNECTIONS`.
  public static TestDatabase open(Map<String, String> env) {
    Path dir;
    try {
      dir = Files.createTempDirectory("larajava-db");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    Path file = dir.resolve("test.db");
    Map<String, String> vars = new HashMap<>(env);
    vars.put("DATABASE_URL", "sqlite://" + file.toAbsolutePath());
    Application app = Application.configure(Env.of(vars))
        .withThreads(Threads.create(1))
        .withServices(Database.KEY, Database::boot)
        .build();
    try {
      return new TestDatabase(dir, file, app, app.call(Database.KEY::get));
    } catch (Exception e) {
      app.close();
      throw new IllegalStateException(e);
    }
  }

  public Database db() {
    return db;
  }

  public Application app() {
    return app;
  }

  /// The database file.
  public Path file() {
    return file;
  }

  /// Runs work with the database bound for `DB.*`.
  public <T> T call(Callable<T> work) throws Exception {
    return app.call(work);
  }

  /// [#call] for work with no result.
  public void run(TransactionBody work) throws Exception {
    app.call(() -> {
      work.run();
      return null;
    });
  }

  /// Runs SQL as written, for setting up tables.
  public void unprepared(String sql) {
    db.unprepared(sql);
  }

  @Override
  public void close() {
    app.close();
    try (Stream<Path> files = Files.walk(dir)) {
      List<Path> all = files.sorted(Comparator.reverseOrder()).toList();
      for (Path p : all) {
        Files.deleteIfExists(p);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
