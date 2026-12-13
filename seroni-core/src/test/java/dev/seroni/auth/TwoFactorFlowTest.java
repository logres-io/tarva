package dev.seroni.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.crypt.Encrypter;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.identity.CustomerPrincipal;
import dev.seroni.session.SessionManager;
import dev.seroni.session.StartSession;
import dev.seroni.testing.TestClient;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class TwoFactorFlowTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final InstantSource CLOCK = InstantSource.fixed(NOW);

  @Test
  void requireTwoFactorEnforcesTotpChallengeAndSingleUseRecoveryCodes() {
    String totpSecret = Totp.generateSecret();
    List<String> plainRecovery = Totp.generateRecoveryCodes(3);
    AtomicReference<List<String>> storedRecoveryHashes =
        new AtomicReference<>(TwoFactor.hashRecoveryCodes(plainRecovery));

    CustomerPrincipal enrolledUser = new CustomerPrincipal(
        "cust_2fa", "ada@seroni.dev", "Ada", true, Set.of(), Set.of(), "hash", null);
    CustomerPrincipal plainUser = new CustomerPrincipal(
        "cust_plain", "bob@seroni.dev", "Bob", true, Set.of(), Set.of(), "hash", null);

    RequireTwoFactor require2fa =
        RequireTwoFactor.whenEnrolled(u -> enrolledUser.authIdentifier().equals(u.authIdentifier()));

    try (Application app = Application.configure(Env.of(Map.of(
            "APP_ENV", "testing",
            "APP_KEY", "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withMiddleware(m -> m.append(StartSession.INSTANCE))
        .withRouting(r -> {
          r.get("/dashboard", req -> Response.text("secret-dashboard")).middleware(require2fa);
          r.get("/api/vault", req -> Response.json(Map.of("ok", true))).middleware(require2fa);
          r.post("/two-factor-challenge", req -> {
            String code = req.query("code");
            if (code != null && TwoFactor.verifyChallenge(req.session(), totpSecret, code, CLOCK)) {
              return Response.text("verified");
            }
            return Response.text("invalid").withStatus(422);
          });
          r.post("/two-factor-recovery", req -> {
            String code = req.query("code");
            List<String> remaining = code == null
                ? null
                : TwoFactor.consumeRecoveryCode(
                    req.session(), code, storedRecoveryHashes.get(), CLOCK);
            if (remaining != null) {
              storedRecoveryHashes.set(remaining);
              return Response.text("recovered:" + remaining.size());
            }
            return Response.text("invalid").withStatus(422);
          });
        })
        .build()) {

      // Non-enrolled user passes straight through
      TestClient.of(app).actingAs(plainUser).get("/dashboard").assertOk().assertSee("secret-dashboard");

      // Enrolled user is redirected on HTML and gets 403 on JSON API before passing challenge
      TestClient browser = TestClient.of(app).actingAs(enrolledUser);
      browser.get("/dashboard").assertStatus(302);
      browser.getJson("/api/vault").assertStatus(403);

      // Wrong TOTP fails; valid TOTP unlocks session
      browser.post("/two-factor-challenge?code=000000", "").assertStatus(422);
      String validCode = Totp.codeAt(totpSecret, NOW);
      browser.post("/two-factor-challenge?code=" + validCode, "").assertOk().assertSee("verified");
      browser.get("/dashboard").assertOk().assertSee("secret-dashboard");
      browser.getJson("/api/vault").assertOk();

      // Fresh browser can use a recovery code exactly once
      TestClient browser2 = TestClient.of(app).actingAs(enrolledUser);
      browser2.get("/dashboard").assertStatus(302);
      browser2.post("/two-factor-recovery?code=" + plainRecovery.getFirst(), "")
          .assertOk()
          .assertSee("recovered:2");
      browser2.get("/dashboard").assertOk();

      // Reusing the consumed recovery code fails
      TestClient browser3 = TestClient.of(app).actingAs(enrolledUser);
      browser3.post("/two-factor-recovery?code=" + plainRecovery.getFirst(), "").assertStatus(422);
      assertThat(storedRecoveryHashes.get()).hasSize(2);
    }
  }
}
