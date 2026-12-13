package dev.seroni.passport;

import dev.seroni.ValueBased;
import dev.seroni.identity.PrincipalType;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

@ValueBased
public record AuthCodeRecord(
    String codeHash,
    String clientId,
    String redirectUri,
    String subject,
    PrincipalType principalType,
    @Nullable String tenantId,
    Set<String> scopes,
    Set<String> roles,
    String codeChallengeS256,
    Instant expiresAt,
    boolean consumed) {

  public AuthCodeRecord {
    scopes = Set.copyOf(scopes);
    roles = Set.copyOf(roles);
  }
}
