package io.belac.larajava.rate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.validation.ValidationException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RateLimitTest {

  @Test
  void tokenBucketBurstsRefillsOverTimeAndSetsRateLimitHeaders() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withRouting(r -> {
          r.post("/api/messages", req -> Response.json(Map.of("ok", true)))
              .middleware(Throttle.perMinute(3));
          r.post("/api/uploads", req -> Response.json(Map.of("ok", true)))
              .middleware(Throttle.perMinute(3).bucket("uploads"));
        })
        .build();

    try (app) {
      TestClient client = TestClient.of(app);

      client.postJson("/api/messages", Map.of())
          .assertOk()
          .assertHeader("X-RateLimit-Limit", "3")
          .assertHeader("X-RateLimit-Remaining", "2");
      client.postJson("/api/messages", Map.of())
          .assertOk()
          .assertHeader("X-RateLimit-Remaining", "1");
      client.postJson("/api/messages", Map.of())
          .assertOk()
          .assertHeader("X-RateLimit-Remaining", "0");

      // 4th request is throttled with 429 + Retry-After (~20 seconds for 3/min)
      client.postJson("/api/messages", Map.of())
          .assertTooManyRequests()
          .assertHeader("X-RateLimit-Limit", "3")
          .assertHeader("X-RateLimit-Remaining", "0")
          .assertHeader("Retry-After", "20");

      // Separate bucket is unaffected
      client.postJson("/api/uploads", Map.of())
          .assertOk()
          .assertHeader("X-RateLimit-Remaining", "2");

      // Different guest IP has its own bucket
      client.withIp("203.0.113.7")
          .postJson("/api/messages", Map.of())
          .assertOk()
          .assertHeader("X-RateLimit-Remaining", "2");

      // Token bucket refills steadily: after 20 seconds, 1 token is available again!
      clock.advance(Duration.ofSeconds(20));
      client.postJson("/api/messages", Map.of())
          .assertOk()
          .assertHeader("X-RateLimit-Remaining", "0");
    }
  }

  @Test
  void throttleKeysAuthenticatedUsersByIdSupportsGlobalCustomKeyMultiLimitAndExclusion() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withRouting(r -> {
          r.middleware(Throttle.perMinute(2)).group(g -> {
            g.get("/api/me", req -> Response.text("me"));
            g.get("/api/health", req -> Response.text("ok")).withoutMiddleware(Throttle.class);
          });
          r.post("/api/signups", req -> Response.text("signed"))
              .middleware(Throttle.perMinute(2).bucket("signups").global());
          r.post("/api/exports", req -> Response.text("exported"))
              .middleware(Throttle.perSecond(2).and(Limit.perDay(3)).bucket("exports"));
          r.get("/api/team", req -> Response.text("team"))
              .middleware(Throttle.perMinute(2).bucket("team").by("team:42"));
        })
        .build();

    RateTestUser ada = new RateTestUser(1L, "Ada");
    RateTestUser grace = new RateTestUser(2L, "Grace");

    try (app) {
      TestClient client = TestClient.of(app);

      // Authenticated user shares one counter across IPs
      client.actingAs(ada).withIp("10.0.0.1").get("/api/me").assertOk();
      client.actingAs(ada).withIp("10.0.0.2").get("/api/me").assertOk();
      client.actingAs(ada).withIp("10.0.0.3").get("/api/me").assertTooManyRequests();

      // Another authenticated user has their own counter
      client.actingAs(grace).withIp("10.0.0.1").get("/api/me").assertOk();

      // Excluded route is never throttled
      for (int i = 0; i < 5; i++) {
        client.actingAs(ada).get("/api/health").assertOk();
      }

      // Global throttle shares one counter across all IPs
      client.withIp("10.0.0.1").post("/api/signups", "").assertOk();
      client.withIp("10.0.0.2").post("/api/signups", "").assertOk();
      client.withIp("10.0.0.3").post("/api/signups", "").assertTooManyRequests();

      // Custom .by(...) key shares across users
      client.actingAs(ada).get("/api/team").assertOk();
      client.actingAs(grace).get("/api/team").assertOk();
      client.actingAs(grace).get("/api/team").assertTooManyRequests();

      // Multi-limit: 2/sec AND 3/day
      client.post("/api/exports", "").assertOk();
      client.post("/api/exports", "").assertOk();
      client.post("/api/exports", "").assertTooManyRequests();
      clock.advance(Duration.ofSeconds(1));
      client.post("/api/exports", "").assertOk(); // 3rd today
      clock.advance(Duration.ofSeconds(1));
      // Daily limit now blocks even though per-second bucket refilled
      client.post("/api/exports", "").assertTooManyRequests();
    }
  }

  @Test
  void checkHitClearAndOnFieldValidationErrorPatternWorksForLoginThrottling() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .build();

    try (app) {
      app.run(() -> {
        Limit limit = Limit.perMinute(2);
        String key = "login:ada@example.com|127.0.0.1";

        assertThat(RateLimit.check(key, limit).remaining()).isEqualTo(2);
        RateLimit.hit(key, limit);
        assertThat(RateLimit.remaining(key, limit)).isEqualTo(1);
        RateLimit.hit(key, limit);
        assertThat(RateLimit.remaining(key, limit)).isZero();

        assertThatThrownBy(() -> RateLimit.check(key, limit))
            .isInstanceOf(TooManyAttemptsException.class)
            .satisfies(ex -> {
              TooManyAttemptsException tma = (TooManyAttemptsException) ex;
              ValidationException ve = tma.on(
                  "email", "Too many login attempts. Please try again in :seconds seconds.");
              assertThat(ve.errors().first("email"))
                  .isEqualTo("Too many login attempts. Please try again in 30 seconds.");
            });

        RateLimit.clear(key);
        assertThat(RateLimit.check(key, limit).remaining()).isEqualTo(2);
      });
    }
  }

  @Test
  void discardStoreNeverThrottles() {
    Application app = Application.configure(Env.of(Map.of("CACHE_STORE", "discard")))
        .withRouting(r -> r.get("/open", req -> Response.text("ok")).middleware(Throttle.perMinute(1)))
        .build();

    try (app) {
      TestClient client = TestClient.of(app);
      for (int i = 0; i < 5; i++) {
        client.get("/open").assertOk();
      }
    }
  }
}
