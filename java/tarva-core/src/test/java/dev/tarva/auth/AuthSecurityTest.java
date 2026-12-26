package dev.tarva.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.Redirect;
import dev.tarva.hash.Hash;
import dev.tarva.hash.Hasher;
import dev.tarva.http.Cookie;
import dev.tarva.cookie.EncryptCookies;
import dev.tarva.http.HttpException;
import dev.tarva.http.Response;
import dev.tarva.session.SessionManager;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import dev.tarva.testing.TestResponse;
import dev.tarva.validation.ValidationException;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class AuthSecurityTest {

  private static Application buildApp(
      InMemoryUserProvider users, MutableClock clock, Map<String, String> extraEnv) {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("APP_KEY", Encrypter.generateKey());
    env.put("APP_ENV", "testing");
    env.put("APP_URL", "http://localhost");
    env.put("SESSION_DRIVER", "memory");
    env.putAll(extraEnv);
    return Application.configure(Env.of(env))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(Hasher.KEY, Hasher::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(PasswordBroker.KEY, PasswordBroker::boot)
        .withMiddleware(m -> m
            .webDefaults()
            .alias("auth.session", AuthSession.of(users))
            .alias("auth", Authenticate.INSTANCE)
            .group("web_auth", "web", "auth.session"))
        .withRouting(r -> r.middleware("web_auth").group(web -> {
          web.get("/login", req -> Response.text("login-form")).name("login");
          web.post("/login", req -> {
            String email = req.query("email");
            String password = req.query("password");
            boolean remember = "1".equals(req.query("remember"));
            Auth.attempt(email == null ? "" : email, password == null ? "" : password, remember);
            return Redirect.to("/dashboard");
          });
          web.post("/logout", req -> {
            Auth.logout();
            return Response.text("logged-out");
          });
          web.get("/reset-password/{token}", req -> Response.text("reset"))
              .name("password.reset");

          web.get("/who", req -> Response.text(
              "id=" + Auth.id() + "|check=" + Auth.check() + "|guest=" + Auth.guest()));
          web.get("/require-user", req -> {
            TestUser user = Auth.requireUser(TestUser.class);
            return Response.text("user:" + user.id());
          });
          web.post("/validate-only", req -> {
            String email = req.query("email");
            String password = req.query("password");
            TestUser matched = Auth.validate(
                TestUser.class, email == null ? "" : email, password == null ? "" : password);
            return Response.text("matched=" + (matched == null ? "null" : matched.authIdentifier())
                + "|guest=" + Auth.guest());
          });
          web.post("/change-password", req -> {
            ChangePasswordForm form = req.validate(ChangePasswordForm.class);
            Auth.updatePassword(form.newPassword());
            return Response.text("changed");
          });
          web.get("/email/verify/{id}/{hash}", req -> {
            EmailVerification.verify(req, users, TestUser.class);
            return Response.text("verified");
          }).name("verification.verify");

          web.middleware("auth").group(authed -> {
            authed.get("/dashboard", req -> Response.text("hi:" + req.user(TestUser.class).name()));
          });

          // Route bypassing EncryptCookies so raw remember_web payload tampering reaches AuthSession directly.
          web.get("/raw-remember-check", req -> Response.text("id=" + Auth.id()))
              .withoutMiddleware(EncryptCookies.class);
        }))
        .build();
  }

  @Test
  void currentPasswordRuleValidatesAuthenticatedUserPasswordAndRejectsGuestsOrMismatch()
      throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    try (Application app = buildApp(users, clock, Map.of())) {
      String hashed = app.call(() -> Hash.make("old-secret-1").value());
      users.save(new TestUser(1L, "Ada", "ada@example.com", hashed, false, null, null));

      TestClient client = TestClient.of(app);

      // Guest fails currentPasswordRule with 422 JSON error
      client.postJson("/change-password", Map.of(
              "current_password", "old-secret-1",
              "new_password", "new-secret-2"))
          .assertUnprocessable()
          .assertInvalid("current_password");

      // Log in, then supply wrong current_password -> 422
      client.post("/login?email=ada@example.com&password=old-secret-1", "").assertRedirect("/dashboard");
      client.postJson("/change-password", Map.of(
              "current_password", "wrong-pass",
              "new_password", "new-secret-2"))
          .assertUnprocessable()
          .assertInvalid("current_password");

      // Correct current_password passes and updates password
      client.postJson("/change-password", Map.of(
              "current_password", "old-secret-1",
              "new_password", "new-secret-2"))
          .assertOk()
          .assertSee("changed");

      // Old password now fails currentPasswordRule; new password passes
      client.postJson("/change-password", Map.of(
              "current_password", "old-secret-1",
              "new_password", "brand-new-3"))
          .assertUnprocessable()
          .assertInvalid("current_password");
    }
  }

  @Test
  void validateIdAndRequireUserBehaveCorrectlyForGuestsAndAuthenticatedUsers() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    // Use 4 rounds for initial hash, then boot app with 5 rounds to test auto-rehash on validate.
    try (Application app = buildApp(users, clock, Map.of("BCRYPT_ROUNDS", "5"))) {
      String weakHash = Hasher.of(4, app.threads()).make("secret123").value();
      TestUser ada = new TestUser(42L, "Ada", "ada@example.com", weakHash, false, null, null);
      users.save(ada);

      TestClient client = TestClient.of(app);

      // Guest: Auth.id() is null, Auth.requireUser throws 401
      client.get("/who").assertOk().assertSee("id=null|check=false|guest=true");
      client.getJson("/require-user").assertUnauthorized();

      // Auth.validate checks credentials WITHOUT logging in, and upgrades hash rounds
      client.post("/validate-only?email=ada@example.com&password=wrong", "")
          .assertOk().assertSee("matched=null|guest=true");
      client.post("/validate-only?email=nobody@example.com&password=secret123", "")
          .assertOk().assertSee("matched=null|guest=true");
      client.post("/validate-only?email=ada@example.com&password=secret123", "")
          .assertOk().assertSee("matched=42|guest=true");
      assertThat(users.findById("42").authPassword()).isNotEqualTo(weakHash);

      // Authenticated via session: Auth.id() and Auth.requireUser return user
      client.post("/login?email=ada@example.com&password=secret123", "").assertRedirect("/dashboard");
      client.get("/who").assertOk().assertSee("id=42|check=true|guest=false");
      client.get("/require-user").assertOk().assertSee("user:42");

      // Scoped Auth.withUser binds id and requireUser outside HTTP requests
      String scopedId = Auth.withUser(ada, () -> Auth.id() + ":" + Auth.requireUser(TestUser.class).name());
      assertThat(scopedId).isEqualTo("42:Ada");
      assertThat(Auth.id()).isNull();
      assertThatThrownBy(() -> Auth.requireUser(TestUser.class))
          .isInstanceOf(HttpException.class)
          .satisfies(e -> assertThat(((HttpException) e).status()).isEqualTo(401));
    }
  }

  @Test
  void passwordBrokerRejectsExpiredWrongEmailAndReplayedSingleUseTokens() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    try (Application app = buildApp(users, clock, Map.of())) {
      String hashed = app.call(() -> Hash.make("initialpass").value());
      users.save(new TestUser(1L, "Ada", "ada@example.com", hashed, false, "rem-1", null));
      users.save(new TestUser(2L, "Bob", "bob@example.com", hashed, false, "rem-2", null));

      app.run(() -> {
        PasswordBroker broker = PasswordBroker.KEY.get();

        // 1. Valid token for Ada must NOT work with Bob's email
        String url1 = broker.createResetUrl(users, "ada@example.com");
        assertThat(url1).isNotNull();
        String token1 = extractResetToken(url1);

        assertThat(broker.validateToken(users, "bob@example.com", token1)).isNull();
        assertThatThrownBy(() -> broker.resetPassword(users, "bob@example.com", token1, "hijacked99"))
            .isInstanceOf(ValidationException.class);
        // Bob's password untouched
        assertThat(Hash.check("initialpass", users.findById("2").authPassword())).isTrue();

        // 2. Single-use consumption: Ada resets once, replay fails and remember token is cleared
        TestUser updated = broker.resetPassword(users, "ada@example.com", token1, "newpass123");
        assertThat(Hash.check("newpass123", updated.authPassword())).isTrue();
        assertThat(updated.authRememberToken()).isNull();

        assertThat(broker.validateToken(users, "ada@example.com", token1)).isNull();
        assertThatThrownBy(() -> broker.resetPassword(users, "ada@example.com", token1, "replay999"))
            .isInstanceOf(ValidationException.class);

        // 3. Expired token (> 60 minutes) is rejected by validateToken and resetPassword
        clock.advance(Duration.ofSeconds(61));
        String url2 = broker.createResetUrl(users, "ada@example.com");
        assertThat(url2).isNotNull();
        String token2 = extractResetToken(url2);

        clock.advance(Duration.ofMinutes(61));
        assertThat(broker.validateToken(users, "ada@example.com", token2)).isNull();
        assertThatThrownBy(() -> broker.resetPassword(users, "ada@example.com", token2, "latepass99"))
            .isInstanceOf(ValidationException.class);
      });
    }
  }

  @Test
  void emailVerificationRejectsExpiredLinksWrongUserIdAndChangedEmailHash() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    try (Application app = buildApp(users, clock, Map.of())) {
      String hashed = app.call(() -> Hash.make("secret123").value());
      TestUser ada = new TestUser(1L, "Ada", "ada@example.com", hashed, false, null, null);
      TestUser bob = new TestUser(2L, "Bob", "bob@example.com", hashed, false, null, null);
      users.save(ada);
      users.save(bob);

      String adaVerifyUrl = app.call(() -> EmailVerification.verificationUrl(ada));
      String adaTarget = toRelativeTarget(adaVerifyUrl);

      // Logged in as Bob clicking Ada's validly signed verification link -> 403!
      TestClient bobBrowser = TestClient.of(app);
      bobBrowser.post("/login?email=bob@example.com&password=secret123", "").assertRedirect("/dashboard");
      bobBrowser.get(adaTarget).assertForbidden();
      assertThat(users.findById("1").hasVerifiedEmail()).isFalse();
      assertThat(users.findById("2").hasVerifiedEmail()).isFalse();

      // Unauthenticated guest clicking valid link -> 401
      TestClient.of(app).getJson(adaTarget).assertUnauthorized();

      // Expired verification link (> 60 minutes) -> 403 even for Ada
      TestClient adaBrowser = TestClient.of(app);
      adaBrowser.post("/login?email=ada@example.com&password=secret123", "").assertRedirect("/dashboard");
      clock.advance(Duration.ofMinutes(61));
      adaBrowser.get(adaTarget).assertForbidden();
      assertThat(users.findById("1").hasVerifiedEmail()).isFalse();

      // Fresh link generated for Ada, then Ada's email changes before clicking -> hash mismatch -> 403
      String freshUrl = app.call(() -> EmailVerification.verificationUrl(users.findById("1")));
      users.save(new TestUser(1L, "Ada", "ada-new@example.com", hashed, false, null, null));
      adaBrowser.get(toRelativeTarget(freshUrl)).assertForbidden();
      assertThat(users.findById("1").hasVerifiedEmail()).isFalse();
    }
  }

  @Test
  void rememberCookieRejectsTamperingAndWorksOnSeveralDevicesUntilLogout() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    try (Application app = buildApp(users, clock, Map.of())) {
      String hashed = app.call(() -> Hash.make("secret123").value());
      users.save(new TestUser(1L, "Ada", "ada@example.com", hashed, false, null, null));

      // 1. Login with remember=1 captures encrypted remember_web cookie
      TestClient browser1 = TestClient.of(app);
      TestResponse loginRes1 = browser1
          .post("/login?email=ada@example.com&password=secret123&remember=1", "")
          .assertRedirect("/dashboard")
          .assertCookiePresent(Auth.REMEMBER_COOKIE);
      String encryptedRemember1 = cookieValue(loginRes1, Auth.REMEMBER_COOKIE);
      String storedToken1 = users.findById("1").authRememberToken();
      assertThat(storedToken1).isNotBlank();

      // 2. Tampered encrypted remember cookie on a fresh browser is rejected (guest)
      String tamperedEncrypted = encryptedRemember1.substring(0, encryptedRemember1.length() - 2) + "ZZ";
      TestClient.of(app)
          .withRawCookie(Auth.REMEMBER_COOKIE, tamperedEncrypted)
          .get("/dashboard")
          .assertRedirect("/login");

      // 3. Raw remember_web payload tampering (malformed, wrong id, wrong token, wrong fingerprint) rejected
      String validFp = app.call(() -> Auth.passwordFingerprint(hashed));
      TestClient.of(app)
          .withUnencryptedCookie(Auth.REMEMBER_COOKIE, "malformed-no-pipes")
          .get("/raw-remember-check")
          .assertOk().assertSee("id=null");
      TestClient.of(app)
          .withUnencryptedCookie(Auth.REMEMBER_COOKIE, "999|" + storedToken1 + "|" + validFp)
          .get("/raw-remember-check")
          .assertOk().assertSee("id=null");
      TestClient.of(app)
          .withUnencryptedCookie(Auth.REMEMBER_COOKIE, "1|wrong-token|" + validFp)
          .get("/raw-remember-check")
          .assertOk().assertSee("id=null");
      TestClient.of(app)
          .withUnencryptedCookie(Auth.REMEMBER_COOKIE, "1|" + storedToken1 + "|bad-fingerprint")
          .get("/raw-remember-check")
          .assertOk().assertSee("id=null");

      // 4. A second device is remembered next to the first
      TestClient browser2 = TestClient.of(app);
      TestResponse loginRes2 = browser2
          .post("/login?email=ada@example.com&password=secret123&remember=1", "")
          .assertRedirect("/dashboard");
      String encryptedRemember2 = cookieValue(loginRes2, Auth.REMEMBER_COOKIE);
      for (String cookie : List.of(encryptedRemember1, encryptedRemember2)) {
        TestClient.of(app)
            .withRawCookie(Auth.REMEMBER_COOKIE, cookie)
            .get("/dashboard")
            .assertOk().assertSee("hi:Ada");
      }

      // 5. Logout clears remember token -> replaying remember_web cookie afterwards fails!
      browser2.post("/logout", "").assertOk();
      assertThat(users.findById("1").authRememberToken()).isNull();
      for (String cookie : List.of(encryptedRemember1, encryptedRemember2)) {
        TestClient.of(app)
            .withRawCookie(Auth.REMEMBER_COOKIE, cookie)
            .get("/dashboard")
            .assertRedirect("/login");
      }

      // 6. The next login gets a new token, so the old cookies stay dead, as after a new password
      TestResponse loginRes3 = TestClient.of(app)
          .post("/login?email=ada@example.com&password=secret123&remember=1", "")
          .assertRedirect("/dashboard");
      String encryptedRemember3 = cookieValue(loginRes3, Auth.REMEMBER_COOKIE);
      assertThat(users.findById("1").authRememberToken()).isNotEqualTo(storedToken1);
      TestClient.of(app)
          .withRawCookie(Auth.REMEMBER_COOKIE, encryptedRemember1)
          .get("/dashboard")
          .assertRedirect("/login");
      users.updatePassword(
          users.findById("1"), app.call(() -> Hash.make("another-secret").value()));
      TestClient.of(app)
          .withRawCookie(Auth.REMEMBER_COOKIE, encryptedRemember3)
          .get("/dashboard")
          .assertRedirect("/login");
    }
  }

  @Test
  void authSessionInvalidatesExistingSessionWhenPasswordChangesExternally() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    InMemoryUserProvider users = new InMemoryUserProvider();
    try (Application app = buildApp(users, clock, Map.of())) {
      String hashed = app.call(() -> Hash.make("secret123").value());
      users.save(new TestUser(1L, "Ada", "ada@example.com", hashed, false, null, null));

      TestClient browser = TestClient.of(app);
      browser.post("/login?email=ada@example.com&password=secret123", "").assertRedirect("/dashboard");
      browser.get("/dashboard").assertOk().assertSee("hi:Ada");

      // Password changes externally (e.g., via PasswordBroker reset or admin action),
      // WITHOUT calling session store destroyOthers — AuthSession fingerprint check catches it!
      String newHashed = app.call(() -> Hash.make("externally-reset-pass").value());
      users.updatePassword(users.findById("1"), newHashed);

      // Next request with the previously-valid session is immediately rejected as guest!
      browser.get("/dashboard").assertRedirect("/login");
      browser.get("/who").assertOk().assertSee("id=null|check=false|guest=true");
    }
  }

  private static String extractResetToken(String resetUrl) {
    String path = URI.create(resetUrl).getPath();
    return path.substring("/reset-password/".length());
  }

  private static String toRelativeTarget(String url) {
    URI uri = URI.create(url);
    return uri.getRawPath() + "?" + uri.getRawQuery();
  }

  private static String cookieValue(TestResponse res, String name) {
    return res.response().cookies().stream()
        .filter(c -> c.name().equals(name))
        .map(Cookie::value)
        .findFirst()
        .orElseThrow(() -> new AssertionError("missing cookie: " + name));
  }
}
