package app;

import app.bootstrap.App;
import app.database.migrations.Migrations;
import app.models.Post;
import app.models.Post_;
import app.models.User;
import app.models.User_;
import io.belac.larajava.config.Env;
import io.belac.larajava.console.Console;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.migrations.DatabaseCommands;
import io.belac.larajava.database.migrations.Migrator;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/// The app booted on a SQLite file in a temp directory, migrated, with two users (Ada, 1, and
/// Grace, 2) and a clock the test controls.
final class TestApp implements AutoCloseable {

  static final String TOKEN = "test-token";

  final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T09:30:00Z"));
  final Application app;
  final TestClient http;
  final TestClient api;
  private final Path dir;

  TestApp() {
    try {
      dir = Files.createTempDirectory("larajava-hello");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    app = App.configure(Env.of(Map.of(
            "APP_NAME", "Hello",
            "APP_ENV", "local",
            "API_TOKEN", TOKEN,
            "DATABASE_URL", "sqlite://" + dir.resolve("test.sqlite").toAbsolutePath())))
        .withClock(clock)
        .build();
    http = TestClient.of(app);
    api = http.withHeader("Authorization", "Bearer " + TOKEN);
    call(() -> {
      new Migrator(Database.KEY.get(), Migrations.ALL).migrate();
      seed("Ada");
      return seed("Grace");
    });
  }

  /// Runs `work` inside the app, with its services bound, as a handler would.
  <T> T call(Callable<T> work) {
    try {
      return app.call(work);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /// A post by Ada, published at `publishedAt` (a draft when null).
  Post post(String title, Instant publishedAt) {
    return call(() -> Models.create(Post.class, Values.of(
        Post_.USER_ID, 1, Post_.TITLE, title, Post_.BODY, "Body", Post_.PUBLISHED_AT, publishedAt)));
  }

  /// Runs a console command, with the migration commands registered as `Main` does.
  CommandResult run(String... args) {
    PrintStream original = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      int code = DatabaseCommands.register(Console.of(app), () -> Migrations.ALL).run(args);
      return new CommandResult(code, captured.toString(StandardCharsets.UTF_8));
    } finally {
      System.setOut(original);
    }
  }

  private static User seed(String name) {
    return Models.create(User.class, Values.of(
        User_.NAME, name, User_.EMAIL, name.toLowerCase() + "@example.com"));
  }

  @Override
  public void close() {
    app.close();
    try (Stream<Path> files = Files.walk(dir)) {
      for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(file);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
