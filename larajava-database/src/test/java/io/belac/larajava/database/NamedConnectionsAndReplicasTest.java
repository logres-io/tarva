package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.model.User;
import io.belac.larajava.database.model.User_;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class NamedConnectionsAndReplicasTest {

  private static final Instant START = Instant.parse("2026-12-13T13:00:00Z");

  @Test
  void namedConnectionsAndScopedUsing(@TempDir Path dir) throws Exception {
    String mainUrl = "sqlite:" + dir.resolve("main.db").toAbsolutePath();
    String analyticsUrl = "sqlite:" + dir.resolve("analytics.db").toAbsolutePath();

    try (Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", mainUrl,
            "DB_CONNECTIONS", "analytics",
            "DB_ANALYTICS_URL", analyticsUrl)))
        .withThreads(Threads.create(1))
        .withClock(new MutableClock(START))
        .withServices(Database.KEY, Database::boot)
        .withServices(DatabaseManager.KEY, DatabaseManager::boot)
        .build()) {
      app.call(() -> {
        assertThat(DatabaseManager.KEY.get().names()).containsExactlyInAnyOrder("default", "analytics");

        // Create schema on default
        Schema.create("users", t -> {
          t.id();
          t.string("name");
          t.string("email");
          t.bool("admin").defaultValue(false);
          t.decimal("credit", 10, 2).defaultValue(5);
          t.timestamp("created_at");
          t.timestamp("updated_at");
        });
        Models.create(User.class, Values.of(User_.NAME, "MainUser", User_.EMAIL, "main@example.test"));

        // Create schema & rows on analytics inside DB.using("analytics", ...)
        DB.using("analytics", () -> {
          Schema.create("users", t -> {
            t.id();
            t.string("name");
            t.string("email");
            t.bool("admin").defaultValue(false);
            t.decimal("credit", 10, 2).defaultValue(5);
            t.timestamp("created_at");
            t.timestamp("updated_at");
          });
          Models.create(User.class, Values.of(User_.NAME, "AnalyticsUser", User_.EMAIL, "a@example.test"));
          assertThat(Models.query(User.class).pluck(User_.name)).containsExactly("AnalyticsUser");
          return null;
        });

        // Default connection untouched
        assertThat(Models.query(User.class).pluck(User_.name)).containsExactly("MainUser");
        assertThat(DB.connection("analytics").table("users").pluck(String.class, "name"))
            .containsExactly("AnalyticsUser");

        assertThatThrownBy(() -> DB.connection("unknown"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("unknown");
        return null;
      });
    }
  }

  @Test
  void readReplicaRoutingAndStickyReadAfterWrite(@TempDir Path dir) throws Exception {
    // Two distinct SQLite files simulate a primary and a lagging replica so we can prove
    // exactly which side served each query.
    String primaryUrl = "sqlite:" + dir.resolve("primary.db").toAbsolutePath();
    String replicaUrl = "sqlite:" + dir.resolve("replica.db").toAbsolutePath();

    // Seed different rows in primary vs replica directly.
    try (Database p = Database.open(DatabaseConfig.of(primaryUrl), Threads.create(1), new MutableClock(START));
        Database r = Database.open(DatabaseConfig.of(replicaUrl), Threads.create(1), new MutableClock(START))) {
      p.unprepared("create table items (id integer primary key, source text not null)");
      p.table("items").insert(Values.of("id", 1, "source", "primary"));
      r.unprepared("create table items (id integer primary key, source text not null)");
      r.table("items").insert(Values.of("id", 1, "source", "replica"));
    }

    try (Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", primaryUrl,
            "DB_READ_URL", replicaUrl,
            "DB_STICKY", "true")))
        .withThreads(Threads.create(1))
        .withClock(new MutableClock(START))
        .withServices(Database.KEY, Database::boot)
        .withMiddleware(m -> m.append(DB.stickyMiddleware()))
        .withRouting(router -> {
          router.get("/read", req -> Response.text(DB.table("items").value(String.class, "source")));
          router.post("/write-then-read", req -> {
            DB.table("items").whereEq("id", 1).update(Values.of("source", "primary-updated"));
            return Response.text(DB.table("items").value(String.class, "source"));
          });
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Pure read hits the replica
      assertThat(client.get("/read").text()).isEqualTo("replica");

      // Write then read in same HTTP request sticks to primary!
      assertThat(client.post("/write-then-read", "").text()).isEqualTo("primary-updated");

      // Next request (new sticky scope) reads from replica again
      assertThat(client.get("/read").text()).isEqualTo("replica");

      // Inside a transaction, reads always hit primary
      app.call(() -> {
        String insideTx = DB.transactionValue(() -> DB.table("items").value(String.class, "source"));
        assertThat(insideTx).isEqualTo("primary-updated");
        return null;
      });
    }
  }
}
