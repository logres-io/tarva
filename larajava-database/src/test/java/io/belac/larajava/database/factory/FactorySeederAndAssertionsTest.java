package io.belac.larajava.database.factory;

import static io.belac.larajava.database.testing.DatabaseAssertions.assertDatabaseCount;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertDatabaseEmpty;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertDatabaseHas;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertDatabaseMissing;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertModelExists;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertModelMissing;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertNotSoftDeleted;
import static io.belac.larajava.database.testing.DatabaseAssertions.assertSoftDeleted;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.console.Console;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.migrations.DatabaseCommands;
import io.belac.larajava.database.migrations.Migration;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.model.Post;
import io.belac.larajava.database.model.PostStatus;
import io.belac.larajava.database.model.Post_;
import io.belac.larajava.database.model.SoftArticle;
import io.belac.larajava.database.model.SoftArticle_;
import io.belac.larajava.database.model.User;
import io.belac.larajava.database.model.User_;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.database.seeding.DatabaseSeeders;
import io.belac.larajava.database.seeding.Seeder;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.MutableClock;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class FactorySeederAndAssertionsTest {

  private static final Instant START = Instant.parse("2026-12-13T12:00:00Z");

  private static List<Migration> migrations() {
    return List.of(
        Migration.of("2026_12_13_000001_create_tables", () -> {
          Schema.create("users", t -> {
            t.id();
            t.string("name");
            t.string("email").unique();
            t.bool("admin").defaultValue(false);
            t.decimal("credit", 10, 2).defaultValue(5);
            t.timestamp("created_at");
            t.timestamp("updated_at");
          });
          Schema.create("posts", t -> {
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
          Schema.create("soft_articles", t -> {
            t.id();
            t.string("title");
            t.timestamp("deleted_at").nullable();
            t.timestamp("created_at");
            t.timestamp("updated_at");
          });
        }));
  }

  private static Application openApp(Path dir, String envName) {
    String url = "sqlite:" + dir.resolve("factory.db").toAbsolutePath();
    return Application.configure(Env.of(Map.of(
            "APP_ENV", envName,
            "DATABASE_URL", url)))
        .withThreads(Threads.create(1))
        .withClock(new MutableClock(START))
        .withServices(Database.KEY, Database::boot)
        .build();
  }

  @Test
  void factoryStatesSequencesRelationsAndCallbacks(@TempDir Path dir) throws Exception {
    try (Application app = openApp(dir, "testing")) {
      app.call(() -> {
        migrations().getFirst().body().run();
        assertDatabaseEmpty("users");
        assertDatabaseEmpty("posts");

        // Deterministic seed + makeValues
        Values v1 = UserFactory.factory().seed(42L).makeValues();
        Values v2 = UserFactory.factory().seed(42L).makeValues();
        assertThat(v1.get(User_.NAME)).isEqualTo(v2.get(User_.NAME));
        assertDatabaseEmpty("users");

        // States, sequence, callbacks, and has()
        List<Long> createdIds = new ArrayList<>();
        User author = UserFactory.factory()
            .admin()
            .afterCreating(u -> createdIds.add(u.id()))
            .has(
                PostFactory.factory()
                    .count(3)
                    .sequence(
                        Values.of(Post_.STATUS, PostStatus.DRAFT),
                        Values.of(Post_.STATUS, PostStatus.PUBLISHED)),
                Post_.USER_ID)
            .create(Values.of(User_.NAME, "Chief Editor"));

        assertThat(author.admin()).isTrue();
        assertThat(author.name()).isEqualTo("Chief Editor");
        assertThat(createdIds).containsExactly(author.id());
        assertDatabaseCount("users", 1);
        assertDatabaseCount("posts", 3);
        assertDatabaseHas("users", Values.of(User_.NAME, "Chief Editor", User_.ADMIN, true));
        assertDatabaseMissing("users", Values.of(User_.NAME, "Ghost"));
        assertModelExists(author);

        List<Post> posts = Models.query(Post.class).whereEq(Post_.USER_ID, author.id()).orderBy(Post_.ID).get();
        assertThat(posts).extracting(Post::status)
            .containsExactly(PostStatus.DRAFT, PostStatus.PUBLISHED, PostStatus.DRAFT);

        // forFactory auto-creates parent
        Post orphanPost = PostFactory.factory()
            .forFactory(UserFactory.factory(), Post_.USER_ID)
            .create();
        assertDatabaseCount("users", 2);
        assertModelExists(orphanPost);

        Models.delete(orphanPost);
        assertModelMissing(orphanPost);

        // Soft delete assertions
        SoftArticle article = Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "Draft"));
        assertNotSoftDeleted(article);
        Models.delete(article);
        assertSoftDeleted(article);
        assertSoftDeleted("soft_articles", Values.of(SoftArticle_.TITLE, "Draft"));
        assertThatThrownBy(() -> assertNotSoftDeleted(article))
            .isInstanceOf(AssertionError.class);
        return null;
      });
    }
  }

  @Test
  void migrateSeedAndDbSeedCommands(@TempDir Path dir) throws Exception {
    Seeder userSeeder = Seeder.of("UserSeeder", () -> UserFactory.factory().count(2).createMany());
    Seeder extraSeeder = Seeder.of("ExtraSeeder", () -> UserFactory.factory().create(Values.of(User_.NAME, "Extra")));
    Seeder rootSeeder = Seeder.of("DatabaseSeeder", () -> Seeder.call(userSeeder));
    DatabaseSeeders seeders = DatabaseSeeders.of(rootSeeder, userSeeder, extraSeeder);

    try (Application app = openApp(dir, "local")) {
      StringWriter out = new StringWriter();
      StringWriter err = new StringWriter();
      Console console = DatabaseCommands.register(Console.of(app), FactorySeederAndAssertionsTest::migrations, () -> seeders)
          .out(new PrintWriter(out))
          .err(new PrintWriter(err));

      assertThat(console.run("migrate", "--seed")).isZero();
      assertThat(out.toString()).contains("Migrated:").contains("Seeded: DatabaseSeeder");
      app.call(() -> {
        assertDatabaseCount("users", 2);
        return null;
      });

      // Run specific seeder with --class
      out.getBuffer().setLength(0);
      assertThat(console.run("db:seed", "--class=ExtraSeeder")).isZero();
      assertThat(out.toString()).contains("Seeded: ExtraSeeder");
      app.call(() -> {
        assertDatabaseCount("users", 3);
        return null;
      });

      // migrate:fresh --seed resets and reseeds
      out.getBuffer().setLength(0);
      assertThat(console.run("migrate:fresh", "--seed")).isZero();
      app.call(() -> {
        assertDatabaseCount("users", 2);
        return null;
      });
    }

    // Production guard blocks db:seed without --force
    try (Application prod = openApp(dir, "production")) {
      StringWriter out = new StringWriter();
      StringWriter err = new StringWriter();
      Console console = DatabaseCommands.registerSeeders(Console.of(prod), () -> seeders)
          .out(new PrintWriter(out))
          .err(new PrintWriter(err));
      assertThat(console.run("db:seed")).isEqualTo(1);
      assertThat(err.toString()).contains("--force");
    }
  }
}
