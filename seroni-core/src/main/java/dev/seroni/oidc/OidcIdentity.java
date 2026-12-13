package dev.seroni.oidc;

import dev.seroni.ValueBased;
import dev.seroni.identity.WorkforcePrincipal;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Verified B2B enterprise identity returned by [OidcManager#handleCallback(String, dev.seroni.http.Request)].
@ValueBased
public record OidcIdentity(
    String providerCode,
    String issuer,
    String subject,
    @Nullable String tenantId,
    String email,
    @Nullable String name,
    Set<String> rawRoles,
    Set<String> mappedRoles,
    Map<String, String> claims,
    String accessToken,
    @Nullable String idToken) {

  public OidcIdentity {
    rawRoles = Set.copyOf(rawRoles);
    mappedRoles = Set.copyOf(mappedRoles);
    claims = Map.copyOf(claims);
  }

  /// Converts this verified OIDC identity into a federated B2B [WorkforcePrincipal].
  public WorkforcePrincipal toWorkforcePrincipal(
      String principalId, String seroniTenantId, Set<String> scopes) {
    Set<String> effectiveRoles = mappedRoles.isEmpty() ? rawRoles : mappedRoles;
    return new WorkforcePrincipal(
        principalId,
        seroniTenantId,
        providerCode,
        subject,
        email,
        name,
        true,
        scopes,
        effectiveRoles,
        claims);
  }
}
