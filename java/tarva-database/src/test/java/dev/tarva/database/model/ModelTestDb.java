package dev.tarva.database.model;

import dev.tarva.concurrent.Threads;
import dev.tarva.config.Env;
import dev.tarva.database.Database;
import dev.tarva.database.TransactionBody;
import dev.tarva.database.schema.SchemaManager;
import dev.tarva.foundation.Application;
import dev.tarva.routing.Router;
import dev.tarva.testing.MutableClock;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.stream.Stream;

/// A SQLite database in a temporary file with a table for every test model, inside an app with
/// a [MutableClock] (and optional routes), so `Models.*` runs inside [#call] and [#run].
final class ModelTestDb implements AutoCloseable {

  /// The clock's start: nanoseconds, so tests see timestamps cut to microseconds.
  static final Instant START = Instant.parse("2026-12-11T09:30:00.123456789Z");

  final MutableClock clock = new MutableClock(START);
  final Application app;
  final Database db;
  private final Path dir;

  private ModelTestDb(Consumer<Router> routes) {
    try {
      dir = Files.createTempDirectory("tarva-models");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    String url = "sqlite://" + dir.resolve("test.db").toAbsolutePath();
    app = Application.configure(Env.of(Map.of("DATABASE_URL", url)))
        .withThreads(Threads.create(1))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withRouting(routes)
        .build();
    try {
      db = app.call(Database.KEY::get);
    } catch (Exception e) {
      app.close();
      throw new IllegalStateException(e);
    }
    createTables(new SchemaManager(db));
  }

  static ModelTestDb open() {
    return new ModelTestDb(router -> {});
  }

  static ModelTestDb open(Consumer<Router> routes) {
    return new ModelTestDb(routes);
  }

  /// Runs `work` with the database bound.
  <T> T call(Callable<T> work) throws Exception {
    return app.call(work);
  }

  /// [#call] for work with no result.
  void run(TransactionBody work) throws Exception {
    app.call(() -> {
      work.run();
      return null;
    });
  }

  /// The statements the model layer runs in `work`, with the database bound.
  <T> Captured<T> capture(Callable<T> work) throws Exception {
    return app.call(() -> ModelQueryLog.capture(work));
  }

  private static void createTables(SchemaManager schema) {
    schema.create("users", t -> {
      t.id();
      t.string("name");
      t.string("email");
      t.bool("admin").defaultValue(false);
      t.decimal("credit", 10, 2).defaultValue(5);
      t.timestamp("created_at");
      t.timestamp("updated_at");
    });
    schema.create("profiles", t -> {
      t.id();
      t.bigInteger("user_id");
      t.text("bio").nullable();
      t.date("birthday").nullable();
    });
    schema.create("posts", t -> {
      t.id();
      t.bigInteger("user_id");
      t.string("title");
      t.text("body").nullable();
      t.string("status");
      t.bigInteger("votes").defaultValue(0);
      t.doubleColumn("rating").nullable();
      t.timestamp("published_at").nullable();
      t.timestamp("created_at");
      t.timestamp("updated_at");
    });
    schema.create("comments", t -> {
      t.id();
      t.bigInteger("post_id");
      t.bigInteger("author_id");
      t.text("content");
      t.timestamp("created_at");
    });
    schema.create("tags", t -> {
      t.id();
      t.string("name");
    });
    schema.create("post_tag", t -> {
      t.bigInteger("post_id");
      t.bigInteger("tag_id");
      t.primary("post_id", "tag_id");
    });
    schema.create("roles", t -> {
      t.id();
      t.string("name");
    });
    schema.create("role_members", t -> {
      t.bigInteger("role_id");
      t.bigInteger("member_id");
      t.primary("role_id", "member_id");
    });
    schema.create("categories", t -> {
      t.id();
      t.bigInteger("parent_id").nullable();
      t.string("name");
    });
    schema.create("personal_access_tokens", t -> {
      t.uuid("id").primary();
      t.bigInteger("user_id");
      t.string("name");
      t.binary("secret");
      t.string("scope").nullable();
      t.integer("uses");
      t.doubleColumn("weight");
      t.integer("rate_limit").nullable();
      t.bigInteger("last_ip").nullable();
      t.bool("revoked").nullable();
      t.dateTime("expires_at").nullable();
      t.uuid("replaced_by").nullable();
      t.binary("fingerprint").nullable();
    });
    schema.create("ulid_items", t -> {
      t.ulid("id").primary();
      t.string("label");
    });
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
