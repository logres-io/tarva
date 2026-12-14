package dev.seroni.passport;

import dev.seroni.ValueBased;
import dev.seroni.identity.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Verified claims extracted from a Seroni Passport access token (signed with `Ed25519`,
/// `ML-DSA-44`/`65`/`87`, or `Ed25519+ML-DSA-65`).
@ValueBased
public record PassportClaims(
    String jti,
    String issuer,
    String subject,
    PrincipalType principalType,
    @Nullable String tenantId,
    @Nullable String clientId,
    List<String> audience,
    Set<String> scopes,
    Set<String> roles,
    Instant issuedAt,
    Instant expiresAt,
    Map<String, Object> extra) {

  public PassportClaims {
    audience = List.copyOf(audience);
    scopes = Set.copyOf(scopes);
    roles = Set.copyOf(roles);
    extra = Map.copyOf(extra);
  }

  public boolean hasScope(String scope) {
    return scopes.contains("*") || scopes.contains(scope);
  }
}
