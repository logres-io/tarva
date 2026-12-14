package dev.seroni.identity;

import dev.seroni.ValueBased;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// First-class machine-to-machine / partner integration identity (replaces fabricating fake `User`
/// rows for OAuth2 `client_credentials` and webhook signing).
///
/// Supports zero-downtime dual-secret rotation: rotating a secret preserves
/// [#previousClientSecretHash()] until an administrator explicitly revokes it.
@ValueBased
public record ApplicationPrincipal(
    String principalId,
    String name,
    @Nullable String tenantId,
    String clientId,
    String clientSecretHash,
    @Nullable String previousClientSecretHash,
    @Nullable Instant secretRotatedAt,
    Set<String> scopes,
    Set<String> roles,
    boolean active,
    String webhookSigningAlgorithm,
    @Nullable String webhookSecretHash,
    @Nullable Instant secretExpiresAt,
    Instant createdAt) implements Principal {

  public ApplicationPrincipal {
    scopes = Set.copyOf(scopes);
    roles = Set.copyOf(roles);
  }

  @Override
  public PrincipalType principalType() {
    return PrincipalType.APPLICATION;
  }

  public boolean hasPreviousSecret() {
    return previousClientSecretHash != null;
  }

  @Override
  public String authPassword() {
    return clientSecretHash;
  }
}
