package dev.seroni.database.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.config.Env;
import dev.seroni.crypto.pq.SigningAlgorithm;
import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.crypto.pq.SigningKeyRing;
import dev.seroni.database.Database;
import dev.seroni.foundation.Application;
import dev.seroni.identity.ApplicationIdentityService;
import dev.seroni.identity.IssuedApplicationIdentity;
import dev.seroni.identity.RotatedClientSecret;
import dev.seroni.identity.WorkforcePrincipal;
import dev.seroni.passport.IssuedPersonalAccessToken;
import dev.seroni.passport.IssuedToken;
import dev.seroni.passport.PassportClaims;
import dev.seroni.passport.PassportException;
import dev.seroni.passport.PassportManager;
import dev.seroni.passport.PersonalAccessTokenRecord;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DatabaseIdentityAndPassportStoreTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final InstantSource CLOCK = InstantSource.fixed(NOW);

  @Test
  void databaseBackedApplicationIdentitiesAndPassportFullLifecycleInSqlite(@TempDir Path dir) {
    try (Application app = Application.configure(
            Env.of(Map.of("DATABASE_URL", "sqlite:" + dir.resolve("auth.db"))))
        .withServices(Database.KEY, Database::boot)
        .build()) {
      app.run(() -> {
        DatabaseApplicationIdentityStore.createTable();
        DatabasePassportStore.createTables();

        DatabaseApplicationIdentityStore identityStore = new DatabaseApplicationIdentityStore();
        DatabasePassportStore passportStore = new DatabasePassportStore();
        ApplicationIdentityService appService =
            new ApplicationIdentityService(identityStore, CLOCK);

        // 1. ApplicationIdentity CRUD, tenant query, dual-secret rotation & revocation in SQLite
        IssuedApplicationIdentity issued = appService.create(
            "Partner Sync", "tenant_acme", Set.of("orders:read", "orders:write"),
            Set.of("service"), "ML-DSA-65", null);
        String appId = issued.principal().principalId();
        String clientId = issued.principal().clientId();

        assertThat(identityStore.findByTenant("tenant_acme")).hasSize(1);
        assertThat(appService.authenticate(clientId, issued.plainClientSecret())).isNotNull();

        RotatedClientSecret rotated = appService.rotateSecret(appId);
        assertThat(appService.authenticate(clientId, issued.plainClientSecret())).isNotNull();
        assertThat(appService.authenticate(clientId, rotated.plainClientSecret())).isNotNull();
        assertThatThrownBy(() -> appService.rotateSecret(appId))
            .isInstanceOf(IllegalStateException.class);

        appService.revokePreviousSecret(appId);
        assertThat(appService.authenticate(clientId, issued.plainClientSecret())).isNull();
        assertThat(appService.authenticate(clientId, rotated.plainClientSecret())).isNotNull();

        // 2. Passport OAuth2 client_credentials, PKCE S256, refresh family revocation, JTI & PATs
        SigningKeyPair pqKey =
            SigningKeyPair.generate("db-pq-1", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, CLOCK);
        PassportManager passport = new PassportManager(
            "https://auth.seroni.test",
            SigningKeyRing.of(pqKey),
            passportStore,
            appService,
            CLOCK,
            Duration.ofMinutes(15),
            Duration.ofDays(7));

        IssuedToken m2m = passport.issueClientCredentialsToken(
            clientId, rotated.plainClientSecret(), Set.of("orders:read"));
        assertThat(passport.verifyAccessToken(m2m.accessToken()).scopes())
            .containsExactly("orders:read");

        WorkforcePrincipal staff = new WorkforcePrincipal(
            "wf_9", "tenant_acme", "entra", "oid-9", "grace@acme.com", "Grace", true,
            Set.of("orders:read", "orders:export"), Set.of("admin"), Map.of());
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        String code = passport.createAuthorizationCode(
            "web-app", "https://app.acme.test/cb", staff, Set.of("orders:read"),
            PassportManager.pkceS256(verifier));

        IssuedToken first = passport.exchangeAuthorizationCode(
            "web-app", "https://app.acme.test/cb", code, verifier);
        // Single-use auth code cannot be redeemed a second time
        assertThatThrownBy(() -> passport.exchangeAuthorizationCode(
                "web-app", "https://app.acme.test/cb", code, verifier))
            .isInstanceOf(PassportException.class);

        // Refresh rotation + family-wide replay revocation in SQLite
        IssuedToken second = passport.refresh(first.refreshToken());
        assertThatThrownBy(() -> passport.refresh(first.refreshToken()))
            .isInstanceOf(PassportException.class);
        assertThatThrownBy(() -> passport.refresh(second.refreshToken()))
            .isInstanceOf(PassportException.class);

        // JTI revocation & pruning
        PassportClaims claims = passport.verifyAccessToken(second.accessToken());
        passport.revokeAccessToken(claims);
        assertThatThrownBy(() -> passport.verifyAccessToken(second.accessToken()))
            .isInstanceOf(PassportException.class);
        assertThat(passportStore.pruneExpiredRevokedJtis(NOW.plus(Duration.ofHours(1)))).isEqualTo(1);
        assertThat(passportStore.isAccessTokenRevoked(claims.jti())).isFalse();

        // Personal Access Token persistence + touch + revoke
        IssuedPersonalAccessToken pat = passport.createPersonalAccessToken(
            staff, "CI Deploy", Set.of("orders:read"), Duration.ofDays(14));
        PersonalAccessTokenRecord verified = passport.verifyPersonalAccessToken(pat.plainTextToken());
        assertThat(verified.subject()).isEqualTo("wf_9");
        assertThat(passportStore.findPersonalAccessToken(verified.id()).lastUsedAt()).isEqualTo(NOW);

        passport.revokePersonalAccessToken(verified.id());
        assertThatThrownBy(() -> passport.verifyPersonalAccessToken(pat.plainTextToken()))
            .isInstanceOf(PassportException.class);

        // Delete application identity
        identityStore.delete(appId);
        assertThat(identityStore.findById(appId)).isNull();
      });
    }
  }
}
