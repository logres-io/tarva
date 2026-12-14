package dev.seroni.identity;

import dev.seroni.foundation.ServiceKey;
import dev.seroni.support.Str;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Manages first-class [ApplicationPrincipal] lifecycles: creation, constant-time secret
/// authentication, zero-downtime dual-secret rotation, previous-secret revocation, and scope
/// updates.
public final class ApplicationIdentityService {

  public static final ServiceKey<ApplicationIdentityService> KEY =
      ServiceKey.create("application-identities");

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
  private static final HexFormat HEX = HexFormat.of();

  private final ApplicationIdentityStore store;
  private final InstantSource clock;

  public ApplicationIdentityService(ApplicationIdentityStore store, InstantSource clock) {
    this.store = store;
    this.clock = clock;
  }

  /// Creates a new [ApplicationPrincipal] with freshly generated `clientId`, high-entropy
  /// `clientSecret`, and webhook signing secret (only SHA-256 hashes are stored).
  public IssuedApplicationIdentity create(
      String name,
      @Nullable String tenantId,
      Set<String> scopes,
      Set<String> roles,
      String webhookSigningAlgorithm,
      @Nullable Instant secretExpiresAt) {
    String id = Str.ulid(clock);
    String clientId = "app_" + randomToken(18);
    String plainSecret = "sk_" + randomToken(32);
    String plainWebhookSecret = "whsec_" + randomToken(32);
    ApplicationPrincipal principal = new ApplicationPrincipal(
        id,
        name,
        tenantId,
        clientId,
        sha256Hex(plainSecret),
        null,
        null,
        scopes,
        roles,
        true,
        webhookSigningAlgorithm,
        sha256Hex(plainWebhookSecret),
        secretExpiresAt,
        clock.instant());
    store.save(principal);
    return new IssuedApplicationIdentity(principal, plainSecret, plainWebhookSecret);
  }

  /// Authenticates an [ApplicationPrincipal] by `clientId` and `plainSecret`, accepting either
  /// the active secret or a grace-period rotated previous secret in constant time.
  public @Nullable ApplicationPrincipal authenticate(String clientId, String plainSecret) {
    ApplicationPrincipal p = store.findByClientId(clientId);
    if (p == null || !p.active()) {
      return null;
    }
    if (p.secretExpiresAt() != null && clock.instant().isAfter(p.secretExpiresAt())) {
      return null;
    }
    String candidateHash = sha256Hex(plainSecret);
    boolean matchesCurrent = constantTimeEquals(p.clientSecretHash(), candidateHash);
    boolean matchesPrevious = p.previousClientSecretHash() != null
        && constantTimeEquals(p.previousClientSecretHash(), candidateHash);
    return (matchesCurrent || matchesPrevious) ? p : null;
  }

  /// Issues a new client secret while keeping the replaced secret valid until
  /// [#revokePreviousSecret(String)] is called. Refuses a second rotation while a previous secret
  /// is still active so an admin cannot silently drop a partner still migrating.
  public RotatedClientSecret rotateSecret(String id) {
    ApplicationPrincipal existing = require(id);
    if (existing.hasPreviousSecret()) {
      throw new IllegalStateException(
          "cannot rotate secret for '" + existing.name()
              + "' while a previous secret is still active; revoke the previous secret first");
    }
    String plainSecret = "sk_" + randomToken(32);
    ApplicationPrincipal updated = new ApplicationPrincipal(
        existing.principalId(),
        existing.name(),
        existing.tenantId(),
        existing.clientId(),
        sha256Hex(plainSecret),
        existing.clientSecretHash(),
        clock.instant(),
        existing.scopes(),
        existing.roles(),
        existing.active(),
        existing.webhookSigningAlgorithm(),
        existing.webhookSecretHash(),
        existing.secretExpiresAt(),
        existing.createdAt());
    store.save(updated);
    return new RotatedClientSecret(updated, plainSecret);
  }

  /// Permanently revokes the grace-period previous client secret after rotation completes.
  public ApplicationPrincipal revokePreviousSecret(String id) {
    ApplicationPrincipal existing = require(id);
    ApplicationPrincipal updated = new ApplicationPrincipal(
        existing.principalId(),
        existing.name(),
        existing.tenantId(),
        existing.clientId(),
        existing.clientSecretHash(),
        null,
        null,
        existing.scopes(),
        existing.roles(),
        existing.active(),
        existing.webhookSigningAlgorithm(),
        existing.webhookSecretHash(),
        existing.secretExpiresAt(),
        existing.createdAt());
    store.save(updated);
    return updated;
  }

  /// Activates or deactivates an [ApplicationPrincipal].
  public ApplicationPrincipal setActive(String id, boolean active) {
    ApplicationPrincipal existing = require(id);
    ApplicationPrincipal updated = new ApplicationPrincipal(
        existing.principalId(),
        existing.name(),
        existing.tenantId(),
        existing.clientId(),
        existing.clientSecretHash(),
        existing.previousClientSecretHash(),
        existing.secretRotatedAt(),
        existing.scopes(),
        existing.roles(),
        active,
        existing.webhookSigningAlgorithm(),
        existing.webhookSecretHash(),
        existing.secretExpiresAt(),
        existing.createdAt());
    store.save(updated);
    return updated;
  }

  public ApplicationPrincipal updateScopes(String id, Set<String> scopes) {
    ApplicationPrincipal existing = require(id);
    ApplicationPrincipal updated = new ApplicationPrincipal(
        existing.principalId(),
        existing.name(),
        existing.tenantId(),
        existing.clientId(),
        existing.clientSecretHash(),
        existing.previousClientSecretHash(),
        existing.secretRotatedAt(),
        scopes,
        existing.roles(),
        existing.active(),
        existing.webhookSigningAlgorithm(),
        existing.webhookSecretHash(),
        existing.secretExpiresAt(),
        existing.createdAt());
    store.save(updated);
    return updated;
  }

  public ApplicationPrincipal require(String id) {
    ApplicationPrincipal p = store.findById(id);
    if (p == null) {
      throw new IllegalArgumentException("unknown application identity: " + id);
    }
    return p;
  }

  public ApplicationIdentityStore store() {
    return store;
  }

  public static String sha256Hex(String value) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HEX.formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  public static boolean constantTimeEquals(String a, String b) {
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }

  public static String randomToken(int numBytes) {
    byte[] buf = new byte[numBytes];
    RANDOM.nextBytes(buf);
    return B64_URL.encodeToString(buf);
  }
}
