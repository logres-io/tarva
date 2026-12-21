package dev.tarva.http;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.auth.Totp;
import dev.tarva.config.Config;
import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.testing.TestClient;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

final class ProductionHttpAndTotpTest {

  @Test
  void corsHandlesPreflightCredentialsAndVaryOrigin() {
    CorsConfig cors = CorsConfig.forOrigins("https://app.tarva.dev", "*.preview.tarva.dev");
    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withMiddleware(m -> m.append(new HandleCors(cors)))
        .withRouting(r -> r.get("/api/ping", req -> Response.text("pong")))
        .build()) {
      TestClient client = TestClient.of(app);

      var preflight = client
          .withHeader("Origin", "https://app.tarva.dev")
          .withHeader("Access-Control-Request-Method", "POST")
          .options("/api/ping");
      preflight.assertStatus(204);
      assertThat(preflight.header("Access-Control-Allow-Origin")).isEqualTo("https://app.tarva.dev");
      assertThat(preflight.header("Access-Control-Allow-Credentials")).isEqualTo("true");
      assertThat(preflight.header("Vary")).contains("Origin");

      var wildcard = client.withHeader("Origin", "https://pr-42.preview.tarva.dev").get("/api/ping");
      wildcard.assertOk();
      assertThat(wildcard.header("Access-Control-Allow-Origin"))
          .isEqualTo("https://pr-42.preview.tarva.dev");

      var blocked = client.withHeader("Origin", "https://evil.example").get("/api/ping");
      blocked.assertOk();
      assertThat(blocked.header("Access-Control-Allow-Origin")).isNull();
    }
  }

  @Test
  void corsSupportsGlobRegexPatternsPathScopingAndFromConfig() {
    Env env = Env.of(Map.of(
        "APP_ENV", "testing",
        "CORS_ALLOWED_PATTERNS", "*localhost*,*inhanceapps.com*,^https?://127\\.0\\.0\\.1(:\\d+)?$",
        "CORS_ALLOWED_ORIGINS", "/^https:\\/\\/.*\\.example\\.org$/",
        "CORS_PATHS", "api/*,sanctum/csrf-cookie",
        "CORS_ALLOWED_METHODS", "*",
        "CORS_SUPPORTS_CREDENTIALS", "true",
        "CORS_MAX_AGE", "600"));
    try (Application app = Application.configure(env)
        .withMiddleware(m -> m.prepend(HandleCors.fromConfig(new Config(env))))
        .withRouting(r -> {
          r.get("/api/ping", req -> Response.text("pong"));
          r.get("/up", req -> Response.text("ok"));
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Glob match + preflight with wildcard methods & headers
      var preflight = client
          .withHeader("Origin", "http://localhost:5173")
          .withHeader("Access-Control-Request-Method", "PATCH")
          .withHeader("Access-Control-Request-Headers", "Authorization, Content-Type")
          .options("/api/ping");
      preflight.assertStatus(204);
      assertThat(preflight.header("Access-Control-Allow-Origin")).isEqualTo("http://localhost:5173");
      assertThat(preflight.header("Access-Control-Allow-Credentials")).isEqualTo("true");
      assertThat(preflight.header("Access-Control-Allow-Methods")).contains("PATCH", "OPTIONS");
      assertThat(preflight.header("Access-Control-Allow-Headers")).isEqualTo("Authorization, Content-Type");
      assertThat(preflight.header("Access-Control-Max-Age")).isEqualTo("600");
      assertThat(preflight.header("Vary")).contains("Origin");

      // Substring glob
      var apps = client.withHeader("Origin", "https://portal.inhanceapps.com").get("/api/ping");
      apps.assertOk();
      assertThat(apps.header("Access-Control-Allow-Origin")).isEqualTo("https://portal.inhanceapps.com");

      // Anchored regex (^) and delimited regex (/.../)
      var loopback = client.withHeader("Origin", "http://127.0.0.1:8080").get("/api/ping");
      loopback.assertOk();
      assertThat(loopback.header("Access-Control-Allow-Origin")).isEqualTo("http://127.0.0.1:8080");

      var delimited = client.withHeader("Origin", "https://app.example.org").get("/api/ping");
      delimited.assertOk();
      assertThat(delimited.header("Access-Control-Allow-Origin")).isEqualTo("https://app.example.org");

      // Non-CORS path excluded
      var excluded = client.withHeader("Origin", "http://localhost:5173").get("/up");
      excluded.assertOk();
      assertThat(excluded.header("Access-Control-Allow-Origin")).isNull();

      // Disallowed origin excluded
      var evil = client.withHeader("Origin", "https://evil.example").get("/api/ping");
      evil.assertOk();
      assertThat(evil.header("Access-Control-Allow-Origin")).isNull();
    }
  }

  @Test
  void trustProxiesAndTrustHostsPreventSpoofingAndRejectUntrustedHosts() throws Exception {
    TrustProxies proxies = TrustProxies.of("10.0.0.1");
    TrustHosts hosts = TrustHosts.of("tarva.dev", "*.tarva.dev");

    Handler echo = req -> Response.text(
        TrustProxies.clientIp(req) + "|" + TrustProxies.scheme(req) + "|" + TrustProxies.host(req));
    Handler pipeline = req -> proxies.handle(req, r -> hosts.handle(r, echo));

    // Trusted proxy: X-Forwarded-* honored
    Request fromProxy = Request.of(
        Method.GET,
        "/",
        Headers.of(
            "Host", "internal.local",
            "X-Forwarded-For", "203.0.113.5, 10.0.0.1",
            "X-Forwarded-Proto", "https",
            "X-Forwarded-Host", "api.tarva.dev"),
        new byte[0],
        "10.0.0.1");
    Response trustedResp = pipeline.handle(fromProxy);
    assertThat(trustedResp.status()).isEqualTo(200);
    assertThat(new String(trustedResp.bodyBytes())).isEqualTo("203.0.113.5|https|api.tarva.dev");

    // Untrusted client spoofing X-Forwarded-For & X-Forwarded-Host: headers ignored!
    Request spoofed = Request.of(
        Method.GET,
        "/",
        Headers.of(
            "Host", "tarva.dev",
            "X-Forwarded-For", "1.2.3.4",
            "X-Forwarded-Proto", "https"),
        new byte[0],
        "198.51.100.77");
    Response spoofResp = pipeline.handle(spoofed);
    assertThat(new String(spoofResp.bodyBytes())).isEqualTo("198.51.100.77|http|tarva.dev");

    // Untrusted Host rejected with 400
    Request badHost = Request.of(
        Method.GET,
        "/",
        Headers.of("Host", "evil.attacker.test"),
        new byte[0],
        "198.51.100.77");
    try {
      pipeline.handle(badHost);
      throw new AssertionError("expected HttpException 400");
    } catch (HttpException e) {
      assertThat(e.status()).isEqualTo(400);
    }
  }

  @Test
  void securityHeadersHealthCheckAndMaintenanceModeWithBypassSecretWorkEndToEnd() {
    AtomicBoolean dbHealthy = new AtomicBoolean(true);
    MaintenanceMode maintenance = new MaintenanceMode();
    HealthCheck health = HealthCheck.create().probe("db", () -> {
      if (!dbHealthy.get()) {
        throw new IllegalStateException("db offline");
      }
    });

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withMiddleware(m -> {
          m.append(maintenance);
          m.append(SecurityHeaders.defaults()
              .withFrameOptions("DENY")
              .withHsts(31536000, true)
              .withContentSecurityPolicy("default-src 'self'"));
        })
        .withRouting(r -> {
          r.get("/up", health);
          r.get("/hello", req -> Response.text("world"));
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Healthy + security headers
      var ok = client.get("/up");
      ok.assertOk().assertSee("\"status\":\"ok\"").assertSee("\"db\":\"ok\"");
      assertThat(ok.header("X-Content-Type-Options")).isEqualTo("nosniff");
      assertThat(ok.header("X-Frame-Options")).isEqualTo("DENY");
      assertThat(ok.header("Strict-Transport-Security")).contains("includeSubDomains");
      assertThat(ok.header("Content-Security-Policy")).isEqualTo("default-src 'self'");

      // Degraded probe -> 503
      dbHealthy.set(false);
      client.get("/up").assertStatus(503).assertSee("\"status\":\"degraded\"").assertSee("\"db\":\"failed\"");
      dbHealthy.set(true);

      // Maintenance mode blocks normal routes with 503 + Retry-After, allows /up
      maintenance.down(60, "secret-bypass-42", "/up");
      var down = client.get("/hello");
      down.assertStatus(503);
      assertThat(down.header("Retry-After")).isEqualTo("60");
      client.get("/up").assertOk();

      // Visiting /{secret} issues bypass cookie and unlocks the app
      var bypass = client.get("/secret-bypass-42");
      bypass.assertStatus(302);
      client.get("/hello").assertOk().assertSee("world");

      // Bringing app back up restores access for everyone
      maintenance.up();
      TestClient fresh = TestClient.of(app);
      fresh.get("/hello").assertOk().assertSee("world");
    }
  }

  @Test
  void totpGeneratesVerifiesWithDriftToleranceAndCreatesRecoveryCodes() {
    String secret = Totp.generateSecret();
    assertThat(secret).hasSize(32);

    Instant base = Instant.parse("2026-06-01T12:00:10Z");
    String code = Totp.codeAt(secret, base);
    assertThat(code).matches("\\d{6}");

    // Exact step and ±1 step (±30s) verify; ±2 steps (±60s) fail
    assertThat(Totp.verify(secret, code, InstantSource.fixed(base))).isTrue();
    assertThat(Totp.verify(secret, code, InstantSource.fixed(base.plusSeconds(30)))).isTrue();
    assertThat(Totp.verify(secret, code, InstantSource.fixed(base.minusSeconds(30)))).isTrue();
    assertThat(Totp.verify(secret, code, InstantSource.fixed(base.plusSeconds(90)))).isFalse();
    assertThat(Totp.verify(secret, "000000", InstantSource.fixed(base))).isFalse();

    String uri = Totp.provisioningUri("Tarva", "ada@tarva.dev", secret);
    assertThat(uri)
        .startsWith("otpauth://totp/Tarva:")
        .contains("secret=" + secret)
        .contains("digits=6&period=30");

    List<String> recovery = Totp.generateRecoveryCodes(8);
    assertThat(recovery).hasSize(8);
    assertThat(recovery).allMatch(c -> c.matches("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}"));
  }
}
