package dev.tarva.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.Redirect;
import dev.tarva.hash.Hash;
import dev.tarva.hash.Hasher;
import dev.tarva.http.Response;
import dev.tarva.session.Session;
import dev.tarva.session.SessionManager;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AuthAndPoliciesTest {

  private static Application buildApp(InMemoryUserProvider users, MutableClock clock) {
    return Application.configure(Env.of(Map.of(
            "APP_KEY", Encrypter.generateKey(),
            "APP_ENV", "testing",
            "APP_URL", "http://localhost",
            "SESSION_DRIVER", "memory")))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(Hasher.KEY, Hasher::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(PasswordBroker.KEY, PasswordBroker::boot)
        .withMiddleware(m -> m
            .webDefaults()
            .alias("auth.session", AuthSession.of(users))
            .alias("auth", Authenticate.INSTANCE)
            .alias("guest", RedirectIfAuthenticated.INSTANCE)
            .alias("verified", RequireVerifiedEmail.INSTANCE)
            .group("web_auth", "web", "auth.session"))
        .withRouting(r -> {
          r.middleware("web_auth").group(web -> {
            web.middleware("guest").group(guest -> {
              guest.get("/login", req -> Response.text("login-form")).name("login");
              guest.post("/login", req -> {
                String email = req.query("email");
                String password = req.query("password");
                boolean remember = "1".equals(req.query("remember"));
                Auth.attempt(email == null ? "" : email, password == null ? "" : password, remember);
                return Auth.redirectIntendedRoute("dashboard");
              });
              guest.get("/reset-password/{token}", req -> Response.text(
                  "reset:" + req.param("token") + ":" + req.query("email"))).name("password.reset");
            });

            web.middleware("auth").group(authed -> {
              authed.get("/dashboard", req -> Response.text("hi:" + req.user(TestUser.class).name()))
                  .name("dashboard");
              authed.get("/settings", req -> Response.text("settings:" + req.user(TestUser.class).email()));
              authed.post("/logout", req -> {
                Auth.logout();
                return Redirect.to("/");
              });
              authed.post("/password", req -> {
                Auth.updatePassword(req.query("new_password"));
                return Response.text("updated");
              });
              authed.get("/email/verify", req -> Response.text("please-verify"))
                  .name("verification.notice");
              authed.get("/email/verify/{id}/{hash}", req -> {
                EmailVerification.verify(req, users, TestUser.class);
                return Redirect.route("dashboard");
              }).name("verification.verify");
              authed.get("/billing", req -> Response.text("billing-ok"))
                  .middleware("verified");
            });

            // Authorization policy endpoints
            web.get("/admin", req -> {
              Auth.authorize(TestUser.class, user -> AuthResponse.allow(user.admin()));
              return Response.text("admin-ok");
            });
            web.get("/secret-project", req -> {
              Auth.authorize(TestUser.class, user -> user.admin()
                  ? AuthResponse.allow()
                  : AuthResponse.denyAsNotFound());
              return Response.text("secret-ok");
            });
            web.get("/post/{published}", req -> {
              boolean published = "true".equals(req.param("published"));
              Auth.authorizeGuest(TestUser.class, user ->
                  AuthResponse.allow(published || (user != null && user.admin())));
              return Response.text("post-ok");
            });
          });

          // Stateless API bearer guard
          r.prefix("/api")
              .middleware(AuthVia.of(req -> "valid-token".equals(req.bearerToken())
                  ? users.findById("1")
                  : null))
              .group(api -> api.get("/me", req -> Response.json(Map.of(
                  "id", req.user(TestUser.class).id(),
                  "name", req.user(TestUser.class).name()))));
        })
        .build();
  }

  @Test
  void loginRememberMeIntendedRedirectPasswordChangeLogoutAndMultiDeviceRevocation() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    Application app = buildApp(users, clock);
    try {
      String hashed = app.call(() -> Hash.make("secret123").value());
      TestUser ada = new TestUser(1L, "Ada", "ada@example.com", hashed, false, null, null);
      users.save(ada);

      TestClient browser1 = TestClient.of(app);

      // Guest visiting /settings is redirected to /login with intended URL saved.
      browser1.get("/settings").assertRedirect("/login");

      // Wrong password fails validation and redirects back to /login with error on email.
      browser1.from("/login")
          .post("/login?email=ada@example.com&password=wrong", "")
          .assertRedirect("/login")
          .assertSessionHasErrors("email")
          .assertGuest();

      // Unknown user also fails with identical error (constant-time dummy check).
      browser1.from("/login")
          .post("/login?email=nobody@example.com&password=secret123", "")
          .assertRedirect("/login")
          .assertSessionHasErrors("email")
          .assertGuest();

      // Correct password with remember=1 logs in, sets remember_web, and redirects to intended /settings!
      browser1.post("/login?email=ada@example.com&password=secret123&remember=1", "")
          .assertRedirect("/settings")
          .assertAuthenticatedAs(ada)
          .assertCookiePresent(Auth.REMEMBER_COOKIE);

      // Logged-in user visiting guest-only /login is sent to /dashboard.
      browser1.get("/login").assertRedirect("/dashboard");
      browser1.get("/dashboard").assertOk().assertSee("hi:Ada");

      // Remember-me cookie re-authenticates even after the session expires!
      clock.advance(Duration.ofMinutes(150));
      browser1.get("/dashboard").assertOk().assertSee("hi:Ada");

      // Second browser logs in too.
      TestClient browser2 = browser1.newBrowser();
      browser2.post("/login?email=ada@example.com&password=secret123", "")
          .assertRedirect("/dashboard");
      browser2.get("/dashboard").assertOk().assertSee("hi:Ada");

      // Browser 1 changes password -> Browser 1 stays logged in, Browser 2 is logged out!
      browser1.post("/password?new_password=brandnewpass", "").assertOk();
      browser1.get("/dashboard").assertOk().assertSee("hi:Ada");
      browser2.get("/dashboard").assertRedirect("/login");

      // Browser 1 logs out -> session invalidated and remember_web expired.
      browser1.post("/logout", "")
          .assertRedirect("/")
          .assertGuest()
          .assertCookieExpired(Auth.REMEMBER_COOKIE);
      browser1.get("/dashboard").assertRedirect("/login");
    } finally {
      app.close();
    }
  }

  @Test
  void statelessGuardActingAsPoliciesPasswordResetsAndEmailVerification() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    Application app = buildApp(users, clock);
    try {
      String hashed = app.call(() -> Hash.make("password123").value());
      TestUser member = new TestUser(1L, "Ada", "ada@example.com", hashed, false, null, null);
      TestUser admin = new TestUser(2L, "Grace", "grace@example.com", hashed, true, null, null);
      users.save(member);
      users.save(admin);

      TestClient client = TestClient.of(app);

      // Stateless bearer guard: missing/wrong token -> 401; valid token -> 200.
      client.getJson("/api/me").assertUnauthorized();
      client.withHeader("Authorization", "Bearer bad").getJson("/api/me").assertUnauthorized();
      client.withHeader("Authorization", "Bearer valid-token")
          .getJson("/api/me").assertOk().assertJsonPath("name", "Ada");

      // TestClient.actingAs bypasses guard and works on both API and web routes.
      client.newBrowser().actingAs(admin).getJson("/api/me").assertOk().assertJsonPath("name", "Grace");

      // Authorization policies: Ability auto-denies guests (403), denyAsNotFound returns 404,
      // GuestAbility decides for guests.
      client.newBrowser().get("/admin").assertForbidden();
      client.newBrowser().actingAs(member).get("/admin").assertForbidden();
      client.newBrowser().actingAs(admin).get("/admin").assertOk().assertSee("admin-ok");
      client.newBrowser().actingAs(member).get("/secret-project").assertNotFound();
      client.newBrowser().actingAs(admin).get("/secret-project").assertOk().assertSee("secret-ok");
      client.newBrowser().get("/post/true").assertOk().assertSee("post-ok");
      client.newBrowser().get("/post/false").assertForbidden();
      client.newBrowser().actingAs(admin).get("/post/false").assertOk();

      // Auth.withUser binds user in background jobs / commands.
      boolean canAdmin = Auth.withUser(admin, () -> Auth.can(TestUser.class, u -> AuthResponse.allow(u.admin())));
      assertThat(canAdmin).isTrue();

      // Email verification flow: unverified redirected to notice (or 403 for JSON).
      TestClient adaBrowser = client.newBrowser();
      adaBrowser.post("/login?email=ada@example.com&password=password123", "").assertRedirect("/dashboard");
      adaBrowser.get("/billing").assertRedirect("/email/verify");
      adaBrowser.getJson("/billing").assertForbidden();

      String verifyUrl = app.call(() -> EmailVerification.verificationUrl(member));
      URI verifyUri = URI.create(verifyUrl);
      String verifyTarget = verifyUri.getRawPath() + "?" + verifyUri.getRawQuery();
      // Tampered link fails with 403.
      adaBrowser.get(verifyTarget + "tamper").assertForbidden();
      // Valid link verifies email; second click is idempotent; /billing now succeeds!
      adaBrowser.get(verifyTarget).assertRedirect("/dashboard");
      adaBrowser.get(verifyTarget).assertRedirect("/dashboard");
      adaBrowser.get("/billing").assertOk().assertSee("billing-ok");

      // Password reset broker: unknown email -> null; throttle within 60s -> null; valid token
      // validates without consuming, resets password once, and rejects reuse.
      app.call(() -> {
        PasswordBroker broker = PasswordBroker.KEY.get();
        assertThat(broker.createResetUrl(users, "missing@example.com")).isNull();
        String resetUrl = broker.createResetUrl(users, "ada@example.com");
        assertThat(resetUrl).isNotNull().contains("/reset-password/").contains("email=ada%40example.com");
        // Throttled within 60s
        assertThat(broker.createResetUrl(users, "ada@example.com")).isNull();

        String path = URI.create(resetUrl).getPath();
        String token = path.substring("/reset-password/".length());
        assertThat(broker.validateToken(users, "ada@example.com", token)).isNotNull();
        TestUser updated = broker.resetPassword(users, "ada@example.com", token, "resetpass99");
        assertThat(Hash.check("resetpass99", updated.authPassword())).isTrue();
        // Single-use: second attempt fails.
        assertThat(broker.validateToken(users, "ada@example.com", token)).isNull();
        return null;
      });
    } finally {
      app.close();
    }
  }

  @Test
  void redirectIntendedRejectsBackslashProtocolRelativeExternalAndControlCharUrls() {
    try (Application app = Application.configure(Env.of(Map.of(
            "APP_KEY", Encrypter.generateKey(),
            "APP_ENV", "testing",
            "APP_URL", "http://localhost",
            "SESSION_DRIVER", "memory")))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withMiddleware(m -> m.webDefaults())
        .withRouting(r -> r.middleware("web").group(web -> {
          web.post("/set-intended", req -> {
            Session.current().put(Auth.SESSION_INTENDED_URL, req.text());
            return Response.text("saved");
          });
          web.get("/finish-login", req -> Auth.redirectIntended("/dashboard"));
        }))
        .build()) {
      TestClient browser = TestClient.of(app);

      browser.post("/set-intended", "/\\evil.com").assertOk();
      browser.get("/finish-login").assertRedirect("/dashboard");

      browser.post("/set-intended", "//evil.com").assertOk();
      browser.get("/finish-login").assertRedirect("/dashboard");

      browser.post("/set-intended", "https://evil.com").assertOk();
      browser.get("/finish-login").assertRedirect("/dashboard");

      browser.post("/set-intended", "/dashboard\r\nSet-Cookie: evil=1").assertOk();
      browser.get("/finish-login").assertRedirect("/dashboard");

      browser.post("/set-intended", "/dashboard?tab=1").assertOk();
      browser.get("/finish-login").assertRedirect("/dashboard?tab=1");
    }
  }
}
