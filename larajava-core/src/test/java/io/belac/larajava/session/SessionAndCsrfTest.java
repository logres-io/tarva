package io.belac.larajava.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.Lottery;
import io.belac.larajava.foundation.Redirect;
import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.PreventRequestForgery;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionAndCsrfTest {

  private static Application webApp(Map<String, String> envMap, MutableClock clock) {
    Map<String, String> env = new java.util.LinkedHashMap<>();
    env.put("APP_KEY", Encrypter.generateKey());
    env.put("APP_ENV", "testing");
    env.put("SESSION_DRIVER", "memory");
    env.putAll(envMap);
    return Application.configure(Env.of(env))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withMiddleware(m -> m
            .webDefaults()
            .replace(PreventRequestForgery.class,
                PreventRequestForgery.defaults().except("webhooks/*")))
        .withRouting(r -> r.middleware("web").group(web -> {
          web.get("/token", req -> Response.text(req.session().token()));
          web.post("/put", req -> {
            req.session().put("settings.theme", "dark");
            req.session().put("settings.locale", "fr");
            req.session().put("count", 3);
            return Response.text("saved");
          });
          web.get("/read", req -> {
            SessionSettings settings = req.session().get("settings", SessionSettings.class);
            Integer count = req.session().get("count", Integer.class);
            return Response.text((settings == null ? "none" : settings.theme() + ":" + settings.locale())
                + ":" + count + ":" + req.session().string("status"));
          });
          web.post("/flash", req -> Redirect.to("/read").with("status", "Post published!"));
          web.get("/flash-now", req -> {
            req.session().now("banner", "Only here");
            return Response.text("now=" + req.session().string("banner"));
          });
          web.get("/check-now", req -> Response.text("now=" + req.session().string("banner")));
          web.get("/keep", req -> {
            req.session().keep("status");
            return Response.text("kept=" + req.session().string("status"));
          });
          web.post("/pull-coupon", req -> {
            String coupon = req.session().pull("coupon", String.class);
            return Redirect.to("/read").with("status", "used:" + coupon);
          });
          web.post("/flush", req -> {
            String before = req.session().token();
            req.session().flush();
            return Response.text(before.equals(req.session().token()) ? "token-kept" : "token-lost");
          });
          web.post("/regenerate", req -> {
            String oldId = req.session().id();
            String oldToken = req.session().token();
            req.session().regenerate();
            return Response.text(oldId + "->" + req.session().id()
                + ":" + (!oldToken.equals(req.session().token())));
          });
          web.post("/invalidate", req -> {
            req.session().invalidate();
            return Response.text("invalidated:" + req.session().id());
          });
          web.post("/webhooks/stripe", req -> Response.text("hook-ok"));
          web.post("/no-csrf", req -> Response.text("bypassed"))
              .withoutMiddleware(PreventRequestForgery.class);
          web.get("/signup", req -> Response.text(
              "old_email=" + req.session().old("email")
                  + "|old_password=" + req.session().old("password")
                  + "|err_email=" + req.session().errors().first("email")
                  + "|err_password=" + req.session().errors().first("password")));
          web.post("/signup", req -> {
            WebSignupForm form = req.validate(WebSignupForm.class);
            return Redirect.to("/done").with("status", "welcome " + form.email());
          });
          web.post("/overflow", req -> {
            req.session().put("blob", "x".repeat(5000));
            return Response.text("big");
          });
          web.get("/abort-check", req -> {
            HttpException.abortIf("yes".equals(req.query("fail")), 403, "Denied.");
            HttpException.abortUnless(req.query("ok") != null, 400, "Missing ok.");
            return Response.text("allowed");
          });
        }))
        .build();
  }

  @Test
  void persistsTypedDotNotationDataFlashLifecycleAndRegenerationInMemoryStore() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = webApp(Map.of("SESSION_DRIVER", "memory", "SESSION_ENCRYPT", "true"), clock);
    try {
      TestClient client = TestClient.of(app);

      // Put nested dot-notation values and read them back as a typed record.
      client.post("/put", "").assertOk()
          .assertSessionHas("settings.theme", "dark")
          .assertSessionHas("count", 3);
      client.get("/read").assertOk().assertSee("dark:fr:3:null");

      // Flash survives next request, kept once with keep(), then expires.
      client.post("/flash", "").assertRedirect("/read")
          .assertSessionHas("status", "Post published!");
      client.get("/keep").assertOk().assertSee("kept=Post published!");
      client.get("/read").assertOk().assertSee("dark:fr:3:Post published!");
      client.get("/read").assertOk().assertSee("dark:fr:3:null");

      // now() lives only for the current request.
      client.get("/flash-now").assertOk().assertSee("now=Only here");
      client.get("/check-now").assertOk().assertSee("now=null");

      // withSession + pull removes key and flashes result.
      client.newBrowser()
          .withSession(Map.of("coupon", "WELCOME10"))
          .post("/pull-coupon", "")
          .assertRedirect("/read")
          .assertSessionHas("status", "used:WELCOME10")
          .assertSessionMissing("coupon");

      // flush() clears user data while keeping the CSRF token.
      client.post("/flush", "").assertOk().assertSee("token-kept");
      client.get("/read").assertOk().assertSee("none:null:null");

      // regenerate() changes ID and CSRF token while preserving data; old ID is destroyed.
      client.post("/put", "").assertOk();
      String beforeId = client.get("/token").text();
      client.post("/regenerate", "").assertOk().assertSee(":true");
      assertThat(client.get("/token").text()).isNotEqualTo(beforeId);
      client.get("/read").assertOk().assertSee("dark:fr:3");

      // invalidate() clears all data and rotates ID.
      client.post("/invalidate", "").assertOk();
      client.get("/read").assertOk().assertSee("none:null:null");

      // Session expires after SESSION_LIFETIME (120 minutes).
      client.post("/put", "").assertOk();
      clock.advance(Duration.ofMinutes(121));
      client.get("/read").assertOk().assertSee("none:null:null");
    } finally {
      app.close();
    }
  }

  @Test
  void supportsFileDriverAndCookieDriverWith4KbLimit(@TempDir Path dir) {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application fileApp = webApp(Map.of(
        "SESSION_DRIVER", "file",
        "SESSION_FILES", dir.toString()), clock);
    try {
      TestClient client = TestClient.of(fileApp);
      client.post("/put", "").assertOk();
      client.get("/read").assertOk().assertSee("dark:fr:3");
      clock.advance(Duration.ofMinutes(125));
      client.get("/read").assertOk().assertSee("none:null:null");
    } finally {
      fileApp.close();
    }

    Application cookieApp = webApp(Map.of("SESSION_DRIVER", "cookie"), clock);
    try {
      TestClient client = TestClient.of(cookieApp);
      client.post("/put", "").assertOk();
      client.get("/read").assertOk().assertSee("dark:fr:3");

      // Cookie driver enforces 4 KB limit in testing/debug mode (500 from StartSession).
      client.post("/overflow", "").assertStatus(500);

      // Cookie driver also honors SESSION_LIFETIME via embedded expires_at.
      clock.advance(Duration.ofMinutes(125));
      client.get("/read").assertOk().assertSee("none:null:null");
    } finally {
      cookieApp.close();
    }
  }

  @Test
  void enforcesCsrfProtectionWithSecFetchSiteTokensXsrfCookieAndExclusions() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = webApp(Map.of(), clock);
    try {
      TestClient client = TestClient.of(app);

      // GET issues session and XSRF-TOKEN cookie (HttpOnly=false).
      TestResponse getToken = client.get("/token").assertOk().assertCookiePresent("XSRF-TOKEN");
      String csrfToken = getToken.text();
      Cookie xsrfCookie = getToken.response().cookies().stream()
          .filter(c -> c.name().equals("XSRF-TOKEN")).findFirst().orElseThrow();
      assertThat(xsrfCookie.httpOnly()).isFalse();

      // Without Sec-Fetch-Site and without token -> 403 + X-CSRF-Error: token-mismatch.
      client.withoutHeader("Sec-Fetch-Site")
          .post("/put", "")
          .assertForbidden()
          .assertHeader("X-CSRF-Error", "token-mismatch");

      // Cross-site Sec-Fetch-Site without token -> 403.
      client.withHeader("Sec-Fetch-Site", "cross-site")
          .post("/put", "")
          .assertForbidden()
          .assertHeader("X-CSRF-Error", "token-mismatch");

      // Same-site rejected by default when allowSameSite is false.
      client.withHeader("Sec-Fetch-Site", "same-site")
          .post("/put", "")
          .assertForbidden();

      // Valid X-CSRF-TOKEN header passes without Sec-Fetch-Site.
      client.withoutHeader("Sec-Fetch-Site")
          .withHeader("X-CSRF-TOKEN", csrfToken)
          .post("/put", "")
          .assertOk();

      // Valid encrypted X-XSRF-TOKEN header (echoing cookie like Axios/Inertia) passes.
      client.withoutHeader("Sec-Fetch-Site")
          .withHeader("X-XSRF-TOKEN", xsrfCookie.value())
          .post("/put", "")
          .assertOk();

      // Valid _token form field passes without Sec-Fetch-Site.
      client.withoutHeader("Sec-Fetch-Site")
          .postForm("/put", Map.of("_token", csrfToken))
          .assertOk();

      // Excluded glob pattern and per-route withoutMiddleware bypass CSRF.
      client.withoutHeader("Sec-Fetch-Site").post("/webhooks/stripe", "").assertOk();
      client.withoutHeader("Sec-Fetch-Site").post("/no-csrf", "").assertOk();
    } finally {
      app.close();
    }
  }

  @Test
  void validationFailureOnWebRouteRedirectsBackWithErrorsAndSanitizedOldInput() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = webApp(Map.of(), clock);
    try {
      TestClient client = TestClient.of(app);

      // Visit the form page first so session records previousUrl = /signup.
      client.get("/signup").assertOk();

      // Submit invalid form -> 302 redirect back to /signup with flashed errors and old input.
      client.postForm("/signup", Map.of("email", "not-an-email", "password", "short"))
          .assertRedirect("/signup")
          .assertSessionHasErrors("email", "password");

      // Next request reads flashed errors and old email, while password was stripped!
      client.get("/signup")
          .assertOk()
          .assertSee("old_email=not-an-email")
          .assertSee("old_password=null")
          .assertSee("err_email=The email field must be a valid email address.")
          .assertSee("err_password=The password field must be at least 8 characters.");

      // Following request has no stale errors or old input.
      client.get("/signup")
          .assertOk()
          .assertSee("old_email=null")
          .assertSee("err_email=null");

      // JSON client still gets 422 JSON even on a web route.
      client.postJson("/signup", Map.of("email", "bad", "password", "123"))
          .assertUnprocessable()
          .assertInvalid("email")
          .assertInvalid("password");
    } finally {
      app.close();
    }
  }

  @Test
  void abortIfAbortUnlessAndLotteryBehaveAsExpected() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = webApp(Map.of(), clock);
    try {
      TestClient client = TestClient.of(app);
      client.get("/abort-check?fail=yes").assertForbidden().assertSee("Denied.");
      client.get("/abort-check").assertStatus(400);
      client.get("/abort-check?ok=1").assertOk().assertSee("allowed");
    } finally {
      app.close();
    }

    assertThat(Lottery.odds(0, 100).wins()).isFalse();
    assertThat(Lottery.odds(100, 100).wins()).isTrue();
    assertThatThrownBy(() -> Lottery.odds(-1, 10)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Lottery.odds(1, 0)).isInstanceOf(IllegalArgumentException.class);
  }
}
