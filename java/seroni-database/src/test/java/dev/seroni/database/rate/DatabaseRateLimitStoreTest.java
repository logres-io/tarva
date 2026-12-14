package dev.seroni.database.rate;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.database.Database;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.rate.Limit;
import dev.seroni.rate.RateLimit;
import dev.seroni.rate.RateLimiter;
import dev.seroni.rate.Throttle;
import dev.seroni.testing.MutableClock;
import dev.seroni.testing.TestClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseRateLimitStoreTest {

  private static Application bootApp(Path dbFile, MutableClock clock) {
    return Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:///" + dbFile.toAbsolutePath())))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(RateLimiter.KEY, DatabaseRateLimits::boot)
        .withRouting(r -> r.post("/api/ping", req -> Response.text("pong"))
            .middleware(Throttle.perMinute(2).bucket("ping")))
        .build();
  }

  @Test
  void persistsCountsAcrossRestartsAndRefillsWithClock(@TempDir Path dir) {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Path dbFile = dir.resolve("rates.db");

    // Server instance 1 uses up both tokens
    try (Application app1 = bootApp(dbFile, clock)) {
      app1.run(RateLimitSchema::createTable);
      TestClient client1 = TestClient.of(app1);
      client1.post("/api/ping", "").assertOk().assertHeader("X-RateLimit-Remaining", "1");
      client1.post("/api/ping", "").assertOk().assertHeader("X-RateLimit-Remaining", "0");
    }

    // Server instance 2 (after restart / second node) still sees 0 remaining!
    try (Application app2 = bootApp(dbFile, clock)) {
      TestClient client2 = TestClient.of(app2);
      client2.post("/api/ping", "")
          .assertTooManyRequests()
          .assertHeader("Retry-After", "30");

      // After 30 seconds, 1 token has refilled
      clock.advance(Duration.ofSeconds(30));
      client2.post("/api/ping", "").assertOk().assertHeader("X-RateLimit-Remaining", "0");

      // Direct API clear resets stored bucket rows
      app2.run(() -> {
        RateLimit.hit("job:mail", Limit.perMinute(1));
        assertThat(RateLimit.remaining("job:mail", Limit.perMinute(1))).isZero();
        RateLimit.clear("job:mail");
        assertThat(RateLimit.remaining("job:mail", Limit.perMinute(1))).isEqualTo(1);
      });
    }
  }
}
