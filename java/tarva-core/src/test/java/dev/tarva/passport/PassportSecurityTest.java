package dev.tarva.passport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.auth.Auth;
import dev.tarva.auth.AuthVia;
import dev.tarva.config.Env;
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.crypto.pq.SigningKeyRing;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.identity.ApplicationIdentityService;
import dev.tarva.identity.IssuedApplicationIdentity;
import dev.tarva.identity.MemoryApplicationIdentityStore;
import dev.tarva.identity.Principal;
import dev.tarva.identity.WorkforcePrincipal;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class PassportSecurityTest {

  private static final Instant START = Instant.parse("2026-06-01T12:00:00Z");

  private static WorkforcePrincipal sampleUser(Set<String> scopes) {
    return new WorkforcePrincipal(
        "wf_10",
        "tenant_acme",
        "entra",
        "oid-10",
        "ada@acme.test",
        "Ada",
        true,
        scopes,
        Set.of("engineer"),
        Map.of());
  }

  private static PassportManager newPassport(
      MutableClock clock, ApplicationIdentityService appService) {
    SigningKeyPair key = SigningKeyPair.generate("k1", SigningAlgorithm.ED25519, clock);
    return new PassportManager(
        "https://auth.tarva.test",
        SigningKeyRing.of(key),
        new MemoryPassportStore(),
        appService,
        clock,
        Duration.ofMinutes(10),
        Duration.ofHours(2));
  }

  @Test
  void rejectsExpiredAccessTokensAndTamperedSignatures() {
    MutableClock clock = new MutableClock(START);
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), clock);
    IssuedApplicationIdentity appId = appService.create(
        "Sync Bot", "tenant_acme", Set.of("orders:read"), Set.of("svc"), "Ed25519", null);
    PassportManager passport = newPassport(clock, appService);

    IssuedToken issued = passport.issueClientCredentialsToken(
        appId.principal().clientId(), appId.plainClientSecret(), Set.of("orders:read"));
    assertThat(passport.verifyAccessToken(issued.accessToken()).subject())
        .isEqualTo(appId.principal().principalId());

    // Tampered token signature is rejected
    String[] parts = issued.accessToken().split("\\.");
    String tampered = parts[0] + "." + parts[1] + ".AAAA" + parts[2].substring(4);
    assertThatThrownBy(() -> passport.verifyAccessToken(tampered))
        .isInstanceOf(PassportException.class);

    // Advance past 10-minute access token TTL -> rejected
    clock.advance(Duration.ofMinutes(10).plusSeconds(1));
    assertThatThrownBy(() -> passport.verifyAccessToken(issued.accessToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("expired");
  }

  @Test
  void rejectsExpiredReplayedMismatchedAndWrongPkceAuthorizationCodes() {
    MutableClock clock = new MutableClock(START);
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), clock);
    PassportManager passport = newPassport(clock, appService);
    WorkforcePrincipal user = sampleUser(Set.of("reports:read", "reports:write"));

    String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    String challenge = PassportManager.pkceS256(verifier);

    // 1. Expired authorization code (> 5 min TTL)
    String expiredCode = passport.createAuthorizationCode(
        "web-app", "https://app.test/cb", user, Set.of("reports:read"), challenge);
    clock.advance(Duration.ofMinutes(5).plusSeconds(1));
    assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
            "web-app", "https://app.test/cb", expiredCode, verifier))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("expired");

    // 2. Mismatched redirect_uri rejected (and consumes code)
    String codeForRedirect = passport.createAuthorizationCode(
        "web-app", "https://app.test/cb", user, Set.of("reports:read"), challenge);
    assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
            "web-app", "https://evil.test/cb", codeForRedirect, verifier))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("mismatch");

    // 3. Mismatched client_id rejected
    String codeForClient = passport.createAuthorizationCode(
        "web-app", "https://app.test/cb", user, Set.of("reports:read"), challenge);
    assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
            "other-client", "https://app.test/cb", codeForClient, verifier))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("mismatch");

    // 4. Wrong PKCE code_verifier rejected
    String codeForPkce = passport.createAuthorizationCode(
        "web-app", "https://app.test/cb", user, Set.of("reports:read"), challenge);
    assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
            "web-app", "https://app.test/cb", codeForPkce, "completely-wrong-verifier"))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("PKCE");

    // 5. Blank PKCE code_challenge rejected at creation
    assertThatThrownBy(() -> passport.createAuthorizationCode(
            "web-app", "https://app.test/cb", user, Set.of("reports:read"), "   "))
        .isInstanceOf(PassportException.class);

    // 6. Single-use authorization code replay rejected
    String singleUseCode = passport.createAuthorizationCode(
        "web-app", "https://app.test/cb", user, Set.of("reports:read"), challenge);
    IssuedToken first = passport.exchangeAuthorizationCode(
        "web-app", "https://app.test/cb", singleUseCode, verifier);
    assertThat(first.accessToken()).isNotBlank();
    assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
            "web-app", "https://app.test/cb", singleUseCode, verifier))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("invalid or expired");
  }

  @Test
  void rejectsExpiredRefreshTokensAndRevokesEntireFamilyOnReuse() {
    MutableClock clock = new MutableClock(START);
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), clock);
    PassportManager passport = newPassport(clock, appService);
    WorkforcePrincipal user = sampleUser(Set.of("reports:read"));

    String verifier = "verifier-refresh-test-0123456789abcdef";
    String challenge = PassportManager.pkceS256(verifier);

    // 1. Expired refresh token (> 2 hours)
    String code1 = passport.createAuthorizationCode(
        "spa", "https://spa.test/cb", user, Set.of("reports:read"), challenge);
    IssuedToken tok1 = passport.exchangeAuthorizationCode(
        "spa", "https://spa.test/cb", code1, verifier);
    clock.advance(Duration.ofHours(2).plusSeconds(1));
    assertThatThrownBy(() -> passport.refresh(tok1.refreshToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("expired");

    // 2. Refresh-token rotation and family-wide revocation on reuse
    String code2 = passport.createAuthorizationCode(
        "spa", "https://spa.test/cb", user, Set.of("reports:read"), challenge);
    IssuedToken gen0 = passport.exchangeAuthorizationCode(
        "spa", "https://spa.test/cb", code2, verifier);
    IssuedToken gen1 = passport.refresh(gen0.refreshToken());
    IssuedToken gen2 = passport.refresh(gen1.refreshToken());

    // Replaying gen0 triggers family reuse revocation
    assertThatThrownBy(() -> passport.refresh(gen0.refreshToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("reuse");

    // Latest descendant gen2 in the same family is now revoked too!
    assertThatThrownBy(() -> passport.refresh(gen2.refreshToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("revoked");
  }

  @Test
  void rejectsRevokedExpiredAndMalformedPersonalAccessTokens() {
    MutableClock clock = new MutableClock(START);
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), clock);
    PassportManager passport = newPassport(clock, appService);
    WorkforcePrincipal user = sampleUser(Set.of("reports:read"));

    // Malformed PATs
    assertThatThrownBy(() -> passport.verifyPersonalAccessToken("not-a-pat"))
        .isInstanceOf(PassportException.class);
    assertThatThrownBy(() -> passport.verifyPersonalAccessToken(PassportManager.PAT_PREFIX + "no-sep"))
        .isInstanceOf(PassportException.class);

    // Valid PAT, then wrong secret
    IssuedPersonalAccessToken pat1 = passport.createPersonalAccessToken(
        user, "CI", Set.of("reports:read"), Duration.ofMinutes(30));
    assertThat(passport.verifyPersonalAccessToken(pat1.plainTextToken()).id())
        .isEqualTo(pat1.token().id());
    assertThatThrownBy(() -> passport.verifyPersonalAccessToken(
            PassportManager.PAT_PREFIX + pat1.token().id() + "_wrongsecret"))
        .isInstanceOf(PassportException.class);

    // Revoked PAT rejected
    passport.revokePersonalAccessToken(pat1.token().id());
    assertThatThrownBy(() -> passport.verifyPersonalAccessToken(pat1.plainTextToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("revoked");

    // Expired PAT rejected
    IssuedPersonalAccessToken pat2 = passport.createPersonalAccessToken(
        user, "Short", Set.of("reports:read"), Duration.ofMinutes(5));
    clock.advance(Duration.ofMinutes(5).plusSeconds(1));
    assertThatThrownBy(() -> passport.verifyPersonalAccessToken(pat2.plainTextToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("expired");
  }

  @Test
  void enforcesRequireScopesAnyAndRejectsClientCredentialsScopeEscalationWith403() {
    MutableClock clock = new MutableClock(START);
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), clock);
    IssuedApplicationIdentity readerApp = appService.create(
        "Read Only Bot", "tenant_acme", Set.of("inventory:read"), Set.of("svc"), "Ed25519", null);
    PassportManager passport = newPassport(clock, appService);

    // Client requests escalated scope "admin:delete" alongside "inventory:read" -> only allowed scope is granted
    IssuedToken escalatedAttempt = passport.issueClientCredentialsToken(
        readerApp.principal().clientId(),
        readerApp.plainClientSecret(),
        Set.of("inventory:read", "admin:delete"));
    assertThat(escalatedAttempt.scopes()).containsExactly("inventory:read");
    assertThat(escalatedAttempt.scopes()).doesNotContain("admin:delete");

    // Client requests ONLY an unallowed scope -> granted set is empty
    IssuedToken pureEscalation = passport.issueClientCredentialsToken(
        readerApp.principal().clientId(),
        readerApp.plainClientSecret(),
        Set.of("admin:delete"));
    assertThat(pureEscalation.scopes()).isEmpty();

    WorkforcePrincipal editor = sampleUser(Set.of("articles:edit"));
    IssuedPersonalAccessToken editorPat = passport.createPersonalAccessToken(
        editor, "Editor", Set.of("articles:edit"), Duration.ofHours(1));
    IssuedPersonalAccessToken viewerPat = passport.createPersonalAccessToken(
        editor, "Viewer", Set.of("articles:read"), Duration.ofHours(1));

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withClock(clock)
        .withRouting(r -> {
          passport.routes(r);
          r.middleware(AuthVia.of(new PassportGuard(passport))).group(api -> {
            api.get("/api/inventory", req -> Response.text("inv-ok"))
                .middleware(RequireScopes.all("inventory:read"));
            api.delete("/api/admin/wipe", req -> Response.text("wiped"))
                .middleware(RequireScopes.all("admin:delete"));
            api.post("/api/articles/publish", req -> Response.text(
                    "by:" + Auth.requireUser(Principal.class).principalId()))
                .middleware(RequireScopes.any("articles:edit", "articles:publish"));
          });
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // Escalated client_credentials token works on allowed route, gets 403 on admin route!
      client.withToken(escalatedAttempt.accessToken())
          .get("/api/inventory")
          .assertOk()
          .assertSee("inv-ok");
      client.withToken(escalatedAttempt.accessToken())
          .delete("/api/admin/wipe")
          .assertStatus(403);
      client.withToken(pureEscalation.accessToken())
          .delete("/api/admin/wipe")
          .assertStatus(403);

      // RequireScopes.any allows token with one of the scopes, rejects token with neither (403), and rejects guests (401)
      client.withToken(editorPat.plainTextToken())
          .post("/api/articles/publish", "")
          .assertOk()
          .assertSee("by:wf_10");
      client.withToken(viewerPat.plainTextToken())
          .post("/api/articles/publish", "")
          .assertStatus(403);
      client.post("/api/articles/publish", "")
          .assertStatus(401);

      // Expired access token rejected with 401 by PassportGuard
      clock.advance(Duration.ofMinutes(15));
      client.withToken(escalatedAttempt.accessToken())
          .get("/api/inventory")
          .assertStatus(401);
    }
  }
}
