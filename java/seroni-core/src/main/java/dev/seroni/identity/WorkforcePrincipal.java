package dev.seroni.identity;

import dev.seroni.ValueBased;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// A B2B tenant-scoped workforce principal, typically federated through an Enterprise OIDC
/// Identity Provider (Microsoft Entra ID, FlowCatalyst, Okta, etc.).
@ValueBased
public record WorkforcePrincipal(
    String principalId,
    String tenantId,
    String identityProviderId,
    String externalSubject,
    String email,
    @Nullable String name,
    boolean federated,
    Set<String> scopes,
    Set<String> roles,
    Map<String, String> claims) implements Principal {

  public WorkforcePrincipal {
    scopes = Set.copyOf(scopes);
    roles = Set.copyOf(roles);
    claims = Map.copyOf(claims);
  }

  @Override
  public PrincipalType principalType() {
    return PrincipalType.WORKFORCE;
  }

  /// True when credentials live at the external IdP (Entra, FlowCatalyst, Okta) rather than
  /// locally, so password-management UIs should defer to the IdP.
  public boolean managesCredentialsExternally() {
    return federated;
  }

  @Override
  public String authPassword() {
    return "";
  }
}
