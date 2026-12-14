package dev.seroni.passport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.auth.Auth;
import dev.seroni.auth.AuthVia;
import dev.seroni.config.Env;
import dev.seroni.crypto.pq.SigningAlgorithm;
import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.crypto.pq.SigningKeyRing;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.identity.ApplicationIdentityService;
import dev.seroni.identity.ApplicationPrincipal;
import dev.seroni.identity.CustomerPrincipal;
import dev.seroni.identity.IssuedApplicationIdentity;
import dev.seroni.identity.MemoryApplicationIdentityStore;
import dev.seroni.identity.Principal;
import dev.seroni.identity.PrincipalType;
import dev.seroni.identity.RotatedClientSecret;
import dev.seroni.identity.WorkforcePrincipal;
import dev.seroni.testing.TestClient;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class IdentityAndPassportTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final InstantSource CLOCK = InstantSource.fixed(NOW);

  @Test
  void sealedPrincipalExhaustivelySplitsB2cB2bAndApplicationIdentities() {
    CustomerPrincipal customer = new CustomerPrincipal(
        "cust_1", "ada@example.com", "Ada", true, Set.of("orders:read"), Set.of("buyer"), "hash", null);
    WorkforcePrincipal workforce = new WorkforcePrincipal(
        "wf_1", "tenant_acme", "entra", "oid-99", "bob@acme.com", "Bob", true,
        Set.of("admin:read"), Set.of("admin"), Map.of("tid", "tenant_acme"));
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), CLOCK);
    IssuedApplicationIdentity issued = appService.create(
        "Billing Worker", "tenant_acme", Set.of("invoices:write"), Set.of("service"), "ML-DSA-65", null);
    Principal m2m = issued.principal();

    assertThat(describe(customer)).isEqualTo("B2C:cust_1");
    assertThat(describe(workforce)).isEqualTo("B2B:wf_1:external=true");
    assertThat(describe(m2m)).isEqualTo("M2M:" + m2m.principalId());
    assertThat(workforce.managesCredentialsExternally()).isTrue();
    assertThat(customer.principalType()).isEqualTo(PrincipalType.CUSTOMER);
    assertThat(m2m.principalType()).isEqualTo(PrincipalType.APPLICATION);
  }

  @Test
  void applicationIdentitySupportsZeroDowntimeDualSecretRotationAndSafetyGuard() {
    ApplicationIdentityService service =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), CLOCK);
    IssuedApplicationIdentity created = service.create(
        "ERP Sync", "tenant_1", Set.of("orders:read", "orders:write"), Set.of("svc"), "ML-DSA-65", null);

    String clientId = created.principal().clientId();
    String secret1 = created.plainClientSecret();
    assertThat(created.principal().clientSecretHash()).isNotEqualTo(secret1);
    assertThat(service.authenticate(clientId, secret1)).isNotNull();
    assertThat(service.authenticate(clientId, "sk_wrong")).isNull();

    // Rotate secret: both old and new secrets work during the migration grace period
    RotatedClientSecret rotated = service.rotateSecret(created.principal().principalId());
    String secret2 = rotated.plainClientSecret();
    assertThat(secret2).isNotEqualTo(secret1);
    assertThat(service.authenticate(clientId, secret1)).isNotNull();
    assertThat(service.authenticate(clientId, secret2)).isNotNull();

    // Refuses a second rotation until the previous secret is explicitly revoked
    assertThatThrownBy(() -> service.rotateSecret(created.principal().principalId()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("previous secret");

    // Revoking previous secret invalidates secret1 while keeping secret2 working
    service.revokePreviousSecret(created.principal().principalId());
    assertThat(service.authenticate(clientId, secret1)).isNull();
    assertThat(service.authenticate(clientId, secret2)).isNotNull();

    // Deactivation blocks authentication completely
    service.setActive(created.principal().principalId(), false);
    assertThat(service.authenticate(clientId, secret2)).isNull();
  }

  @Test
  void passportClientCredentialsPkceRefreshReplayDetectionAndPatWithPqKeys() {
    ApplicationIdentityService appService =
        new ApplicationIdentityService(new MemoryApplicationIdentityStore(), CLOCK);
    IssuedApplicationIdentity appIdentity = appService.create(
        "Warehouse Bot", "tenant_acme", Set.of("inventory:read", "inventory:write"),
        Set.of("svc"), "ML-DSA-65", null);

    SigningKeyPair pqKey = SigningKeyPair.generate("passport-pq-1", SigningAlgorithm.ML_DSA_65, CLOCK);
    SigningKeyPair hybridKey =
        SigningKeyPair.generate("passport-hyb-1", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, CLOCK);
    PassportManager passport = new PassportManager(
        "https://auth.seroni.test",
        SigningKeyRing.of(pqKey),
        new MemoryPassportStore(),
        appService,
        CLOCK,
        Duration.ofMinutes(15),
        Duration.ofDays(7));

    // 1. Client credentials mints an ML-DSA-65 signed JWS token
    IssuedToken m2mToken = passport.issueClientCredentialsToken(
        appIdentity.principal().clientId(), appIdentity.plainClientSecret(), Set.of("inventory:read"));
    assertThat(m2mToken.algorithm()).isEqualTo("ML-DSA-65");
    PassportClaims m2mClaims = passport.verifyAccessToken(m2mToken.accessToken());
    assertThat(m2mClaims.principalType()).isEqualTo(PrincipalType.APPLICATION);
    assertThat(m2mClaims.scopes()).containsExactly("inventory:read");
    assertThat(m2mClaims.tenantId()).isEqualTo("tenant_acme");

    // 2. Rotate active signing key to hybrid Ed25519+ML-DSA-65; old ML-DSA-65 token still verifies
    passport.rotateSigningKey(hybridKey);
    assertThat(passport.verifyAccessToken(m2mToken.accessToken()).subject())
        .isEqualTo(appIdentity.principal().principalId());

    // 3. Authorization Code + PKCE S256 -> hybrid access token + rotating refresh token
    WorkforcePrincipal staff = new WorkforcePrincipal(
        "wf_42", "tenant_acme", "entra", "oid-42", "carol@acme.com", "Carol", true,
        Set.of("reports:read", "reports:export"), Set.of("analyst"), Map.of());
    String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    String challenge = PassportManager.pkceS256(verifier);
    String code = passport.createAuthorizationCode(
        "spa-client", "https://app.acme.test/cb", staff, Set.of("reports:read"), challenge);

    // Wrong PKCE verifier fails
    assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
            "spa-client", "https://app.acme.test/cb", code, "wrong-verifier"))
        .isInstanceOf(PassportException.class);

    // Fresh code with valid verifier succeeds
    String code2 = passport.createAuthorizationCode(
        "spa-client", "https://app.acme.test/cb", staff, Set.of("reports:read"), challenge);
    IssuedToken authToken = passport.exchangeAuthorizationCode(
        "spa-client", "https://app.acme.test/cb", code2, verifier);
    assertThat(authToken.algorithm()).isEqualTo("Ed25519+ML-DSA-65");
    assertThat(authToken.refreshToken()).isNotBlank();

    // Refresh rotation succeeds once; replaying the old refresh token revokes the entire family!
    IssuedToken refreshed = passport.refresh(authToken.refreshToken());
    assertThat(refreshed.refreshToken()).isNotEqualTo(authToken.refreshToken());
    assertThatThrownBy(() -> passport.refresh(authToken.refreshToken()))
        .isInstanceOf(PassportException.class)
        .hasMessageContaining("reuse");
    // Even the newer refresh token from the same family is now revoked
    assertThatThrownBy(() -> passport.refresh(refreshed.refreshToken()))
        .isInstanceOf(PassportException.class);

    // 4. JTI revocation
    PassportClaims refreshedClaims = passport.verifyAccessToken(refreshed.accessToken());
    passport.revokeAccessToken(refreshedClaims);
    assertThatThrownBy(() -> passport.verifyAccessToken(refreshed.accessToken()))
        .isInstanceOf(PassportException.class);

    // 5. Personal Access Token + HTTP guard + RequireScopes middleware + JWKS & /oauth/token endpoints
    IssuedPersonalAccessToken pat =
        passport.createPersonalAccessToken(staff, "CLI Token", Set.of("reports:read"), Duration.ofDays(30));
    assertThat(pat.plainTextToken()).startsWith(PassportManager.PAT_PREFIX);

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withRouting(r -> {
          passport.routes(r);
          r.middleware(AuthVia.of(new PassportGuard(passport)))
              .group(api -> {
                api.get("/api/reports", req -> {
                  Principal p = Auth.user(Principal.class);
                  return Response.json(Map.of("sub", p.principalId(), "type", p.principalType().name()));
                }).middleware(RequireScopes.all("reports:read"));
                api.post("/api/reports/export", req -> Response.text("exported"))
                    .middleware(RequireScopes.all("reports:export"));
              });
        })
        .build()) {
      TestClient client = TestClient.of(app);

      // JWKS publishes both keys
      client.get("/.well-known/jwks.json")
          .assertOk()
          .assertSee("passport-pq-1")
          .assertSee("passport-hyb-1");

      // Token endpoint issues PQ/hybrid tokens over HTTP
      var tokenResp = client.postJson(
          "/oauth/token",
          Map.of(
              "grant_type", "client_credentials",
              "client_id", appIdentity.principal().clientId(),
              "client_secret", appIdentity.plainClientSecret(),
              "scope", "inventory:read"));
      tokenResp.assertOk().assertSee("Ed25519+ML-DSA-65");

      // PAT authenticates permitted route and is blocked with 403 on missing scope
      client.withHeader("Authorization", "Bearer " + pat.plainTextToken())
          .get("/api/reports")
          .assertOk()
          .assertSee("wf_42")
          .assertSee("WORKFORCE");

      client.withHeader("Authorization", "Bearer " + pat.plainTextToken())
          .postJson("/api/reports/export", Map.of())
          .assertStatus(403);

      // Unauthenticated gets 401
      client.get("/api/reports").assertStatus(401);
    }
  }

  private static String describe(Principal principal) {
    return switch (principal) {
      case CustomerPrincipal c -> "B2C:" + c.principalId();
      case WorkforcePrincipal w -> "B2B:" + w.principalId() + ":external=" + w.managesCredentialsExternally();
      case ApplicationPrincipal a -> "M2M:" + a.principalId();
    };
  }
}
