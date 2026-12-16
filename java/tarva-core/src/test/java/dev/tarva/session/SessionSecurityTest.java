package dev.tarva.session;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.http.Cookie;
import dev.tarva.http.PreventRequestForgery;
import dev.tarva.http.Response;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import dev.tarva.testing.TestResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class SessionSecurityTest {

  private static Application buildWebApp(
      Map<String, String> extraEnv, MutableClock clock, PreventRequestForgery csrf) {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("APP_KEY", Encrypter.generateKey());
    env.put("APP_ENV", "testing");
    env.put("SESSION_DRIVER", "memory");
    env.putAll(extraEnv);
    return Application.configure(Env.of(env))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withMiddleware(m -> m.webDefaults().replace(PreventRequestForgery.class, csrf))
        .withRouting(r -> r.middleware("web").group(web -> {
          web.get("/token", req -> Response.text(req.session().token()));
          web.get("/state", req -> Response.text(
              "a=" + req.session().string("flash_a")
                  + "|b=" + req.session().string("flash_b")
                  + "|k1=" + req.session().string("nested.k1")
                  + "|k2=" + req.session().string("nested.k2")
                  + "|top=" + req.session().string("top")));
          web.post("/seed", req -> {
            req.session().put("nested.k1", "v1");
            req.session().put("nested.k2", "v2");
            req.session().put("top", "root");
            return Response.text("seeded");
          });
          web.post("/forget", req -> {
            req.session().forget("nested.k1", "top");
            return Response.text("forgot");
          });
          web.post("/flush", req -> {
            String before = req.session().token();
            req.session().flush();
            String after = req.session().token();
            return Response.text("same=" + before.equals(after) + "|token=" + after);
          });
          web.post("/flash-two", req -> {
            req.session().flash("flash_a", "alpha");
            req.session().flash("flash_b", "beta");
            return Response.text("flashed");
          });
          web.get("/reflash", req -> {
            req.session().reflash();
            return Response.text(
                "a=" + req.session().string("flash_a") + "|b=" + req.session().string("flash_b"));
          });
          web.get("/keep-a", req -> {
            req.session().keep("flash_a");
            return Response.text(
                "a=" + req.session().string("flash_a") + "|b=" + req.session().string("flash_b"));
          });

          // Mutation verbs for CSRF verification
          web.post("/items", req -> Response.text("post-ok"));
          web.put("/items/1", req -> Response.text("put-ok"));
          web.patch("/items/1", req -> Response.text("patch-ok"));
          web.delete("/items/1", req -> Response.text("delete-ok"));

          // Glob exclusion boundary routes
          web.post("/webhooks", req -> Response.text("webhooks-root"));
          web.post("/webhooks/stripe", req -> Response.text("webhooks-stripe"));
          web.post("/webhooks/github/events", req -> Response.text("webhooks-github-events"));
          web.post("/other/webhooks/stripe", req -> Response.text("other-webhooks"));
          web.post("/api/v2/public", req -> Response.text("api-v2-public"));
          web.post("/api/v2/private", req -> Response.text("api-v2-private"));
          web.post("/exact-hook", req -> Response.text("exact-hook"));
          web.post("/exact-hook/extra", req -> Response.text("exact-hook-extra"));
        }))
        .build();
  }

  @Test
  void destroyOthersRemovesOnlyOtherSessionsForSameUser() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    MemorySessionStore store = new MemorySessionStore(clock);
    Duration ttl = Duration.ofMinutes(120);

    store.write("sess-a1", "{\"u\":1}", ttl, new SessionIdentity("user-a", "10.0.0.1", "UA1"), false);
    store.write("sess-a2", "{\"u\":1}", ttl, new SessionIdentity("user-a", "10.0.0.2", "UA2"), false);
    store.write("sess-a3", "{\"u\":1}", ttl, new SessionIdentity("user-a", "10.0.0.3", "UA3"), false);
    store.write("sess-b1", "{\"u\":2}", ttl, new SessionIdentity("user-b", "10.0.0.4", "UA4"), false);
    store.write("sess-guest", "{}", ttl, SessionIdentity.EMPTY, false);

    assertThat(store.size()).isEqualTo(5);

    store.destroyOthers("user-a", "sess-a2");

    assertThat(store.read("sess-a1", ttl)).isNull();
    assertThat(store.read("sess-a2", ttl)).isEqualTo("{\"u\":1}");
    assertThat(store.read("sess-a3", ttl)).isNull();
    assertThat(store.read("sess-b1", ttl)).isEqualTo("{\"u\":2}");
    assertThat(store.read("sess-guest", ttl)).isEqualTo("{}");
    assertThat(store.size()).isEqualTo(3);
  }

  @Test
  void reflashKeepForgetAndFlushPreserveCsrfTokenAndFlashLifecycle() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    try (Application app = buildWebApp(Map.of(), clock, PreventRequestForgery.defaults())) {
      TestClient client = TestClient.of(app);

      // 1. reflash() keeps ALL flashed keys for one additional request
      client.post("/flash-two", "").assertOk();
      client.get("/reflash").assertOk().assertSee("a=alpha|b=beta");
      client.get("/state").assertOk().assertSee("a=alpha|b=beta");
      client.get("/state").assertOk().assertSee("a=null|b=null");

      // 2. keep("flash_a") keeps ONLY flash_a while flash_b expires
      client.post("/flash-two", "").assertOk();
      client.get("/keep-a").assertOk().assertSee("a=alpha|b=beta");
      client.get("/state").assertOk().assertSee("a=alpha|b=null");
      client.get("/state").assertOk().assertSee("a=null|b=null");

      // 3. forget() removes specific top-level and dot-notation keys, leaving siblings intact
      client.post("/seed", "").assertOk();
      client.get("/state").assertOk().assertSee("k1=v1|k2=v2|top=root");
      client.post("/forget", "").assertOk();
      client.get("/state").assertOk().assertSee("k1=null|k2=v2|top=null");

      // 4. flush() wipes all user data while preserving the exact CSRF token
      String tokenBefore = client.get("/token").assertOk().text();
      client.post("/flush", "").assertOk().assertSee("same=true|token=" + tokenBefore);
      assertThat(client.get("/token").text()).isEqualTo(tokenBefore);
      client.get("/state").assertOk().assertSee("k1=null|k2=null|top=null");
    }
  }

  @Test
  void tamperedEncryptedSessionCookieIsRejectedCleanlyInBothCookieAndServerDrivers()
      throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();

    // 1. Cookie driver: tampered encrypted session payload starts a fresh empty session
    try (Application cookieApp =
        buildWebApp(Map.of("SESSION_DRIVER", "cookie"), clock, PreventRequestForgery.defaults())) {
      TestClient browser = TestClient.of(cookieApp);
      TestResponse seeded = browser.post("/seed", "").assertOk();
      String cookieName = cookieApp.call(() -> SessionManager.KEY.get().config().cookieName());
      String rawCookie = cookieValue(seeded, cookieName);
      browser.get("/state").assertOk().assertSee("k1=v1|k2=v2|top=root");

      String tampered = rawCookie.substring(0, rawCookie.length() - 3) + "XYZ";
      TestClient.of(cookieApp)
          .withRawCookie(cookieName, tampered)
          .get("/state")
          .assertOk()
          .assertSee("k1=null|k2=null|top=null");
    }

    // 2. Server-backed driver with SESSION_ENCRYPT=true: tampered outer EncryptCookies value ignored
    try (Application memApp =
        buildWebApp(
            Map.of("SESSION_DRIVER", "memory", "SESSION_ENCRYPT", "true"),
            clock,
            PreventRequestForgery.defaults())) {
      TestClient browser = TestClient.of(memApp);
      TestResponse seeded = browser.post("/seed", "").assertOk();
      String cookieName = memApp.call(() -> SessionManager.KEY.get().config().cookieName());
      String rawCookie = cookieValue(seeded, cookieName);
      browser.get("/state").assertOk().assertSee("k1=v1|k2=v2|top=root");

      String tampered = "corrupted-" + rawCookie;
      TestClient.of(memApp)
          .withRawCookie(cookieName, tampered)
          .get("/state")
          .assertOk()
          .assertSee("k1=null|k2=null|top=null");
    }
  }

  @Test
  void enforcesCsrfOnPutPatchDeleteAndSupportsAllowSameSiteAndExceptGlobBoundaries() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    PreventRequestForgery csrf = PreventRequestForgery.defaults()
        .allowSameSite()
        .except("webhooks/*", "api/v*/public", "/exact-hook");

    try (Application app = buildWebApp(Map.of(), clock, csrf)) {
      TestClient client = TestClient.of(app);
      TestResponse tokenRes = client.get("/token").assertOk();
      String csrfToken = tokenRes.text();
      String xsrfCookie = cookieValue(tokenRes, PreventRequestForgery.XSRF_COOKIE);

      // PUT, PATCH, DELETE without Sec-Fetch-Site or token -> 403 + X-CSRF-Error: token-mismatch
      client.withoutHeader("Sec-Fetch-Site").put("/items/1", "")
          .assertForbidden().assertHeader("X-CSRF-Error", "token-mismatch");
      client.withoutHeader("Sec-Fetch-Site").patch("/items/1", "")
          .assertForbidden().assertHeader("X-CSRF-Error", "token-mismatch");
      client.withoutHeader("Sec-Fetch-Site").delete("/items/1")
          .assertForbidden().assertHeader("X-CSRF-Error", "token-mismatch");

      // Cross-site on PUT/PATCH/DELETE -> 403 even with allowSameSite()
      client.withHeader("Sec-Fetch-Site", "cross-site").put("/items/1", "").assertForbidden();
      client.withHeader("Sec-Fetch-Site", "cross-site").patch("/items/1", "").assertForbidden();
      client.withHeader("Sec-Fetch-Site", "cross-site").delete("/items/1").assertForbidden();

      // Wrong token on PUT/PATCH/DELETE -> 403
      client.withoutHeader("Sec-Fetch-Site")
          .withHeader("X-CSRF-TOKEN", "wrong-token")
          .delete("/items/1")
          .assertForbidden();

      // Valid tokens pass for PUT, PATCH, DELETE
      client.withoutHeader("Sec-Fetch-Site")
          .withHeader("X-CSRF-TOKEN", csrfToken)
          .put("/items/1", "")
          .assertOk().assertSee("put-ok");
      client.withoutHeader("Sec-Fetch-Site")
          .patchForm("/items/1", Map.of("_token", csrfToken))
          .assertOk().assertSee("patch-ok");
      client.withoutHeader("Sec-Fetch-Site")
          .withHeader("X-XSRF-TOKEN", xsrfCookie)
          .delete("/items/1")
          .assertOk().assertSee("delete-ok");

      // allowSameSite() permits Sec-Fetch-Site: same-site on mutation methods
      client.withHeader("Sec-Fetch-Site", "same-site").post("/items", "").assertOk();
      client.withHeader("Sec-Fetch-Site", "same-site").put("/items/1", "").assertOk();
      client.withHeader("Sec-Fetch-Site", "same-site").delete("/items/1").assertOk();

      // except(...) glob boundaries: matching paths bypass CSRF; non-matching paths get 403
      client.withoutHeader("Sec-Fetch-Site").post("/webhooks/stripe", "").assertOk();
      client.withoutHeader("Sec-Fetch-Site").post("/webhooks/github/events", "").assertOk();
      client.withoutHeader("Sec-Fetch-Site").post("/api/v2/public", "").assertOk();
      client.withoutHeader("Sec-Fetch-Site").post("/exact-hook", "").assertOk();

      client.withoutHeader("Sec-Fetch-Site").post("/webhooks", "").assertForbidden();
      client.withoutHeader("Sec-Fetch-Site").post("/other/webhooks/stripe", "").assertForbidden();
      client.withoutHeader("Sec-Fetch-Site").post("/api/v2/private", "").assertForbidden();
      client.withoutHeader("Sec-Fetch-Site").post("/exact-hook/extra", "").assertForbidden();
    }
  }

  private static String cookieValue(TestResponse res, String name) {
    return res.response().cookies().stream()
        .filter(c -> c.name().equals(name))
        .map(Cookie::value)
        .findFirst()
        .orElseThrow(() -> new AssertionError("missing cookie: " + name));
  }
}
