package dev.seroni.passport;

import dev.seroni.ValueBased;
import dev.seroni.identity.PrincipalType;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Stored Personal Access Token (Sanctum-compatible opaque token backed by SHA-256 hash).
@ValueBased
public record PersonalAccessTokenRecord(
    String id,
    String name,
    String tokenHash,
    String subject,
    PrincipalType principalType,
    @Nullable String tenantId,
    Set<String> abilities,
    Set<String> roles,
    @Nullable Instant expiresAt,
    @Nullable Instant lastUsedAt,
    Instant createdAt) {

  public PersonalAccessTokenRecord {
    abilities = Set.copyOf(abilities);
    roles = Set.copyOf(roles);
  }

  public boolean can(String ability) {
    return abilities.contains("*") || abilities.contains(ability);
  }
}
