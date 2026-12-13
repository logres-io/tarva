package dev.seroni.passport;

import dev.seroni.ValueBased;
import dev.seroni.identity.PrincipalType;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Stored rotating refresh token with `familyId` tracking so replaying a rotated token revokes
/// the entire token family immediately.
@ValueBased
public record RefreshTokenRecord(
    String tokenHash,
    String familyId,
    String clientId,
    String subject,
    PrincipalType principalType,
    @Nullable String tenantId,
    Set<String> scopes,
    Set<String> roles,
    Instant expiresAt,
    boolean used,
    boolean revoked) {

  public RefreshTokenRecord {
    scopes = Set.copyOf(scopes);
    roles = Set.copyOf(roles);
  }
}
