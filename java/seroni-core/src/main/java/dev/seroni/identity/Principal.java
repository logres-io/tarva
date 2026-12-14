package dev.seroni.identity;

import dev.seroni.auth.Authenticatable;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// First-class sealed principal hierarchy separating B2C customers ([CustomerPrincipal]), B2B
/// enterprise/federated workforce users ([WorkforcePrincipal]), and M2M integration identities
/// ([ApplicationPrincipal]) so authorization policies can pattern-match exhaustively without
/// fabricating dummy user rows.
public sealed interface Principal extends Authenticatable
    permits CustomerPrincipal, WorkforcePrincipal, ApplicationPrincipal {

  String principalId();

  PrincipalType principalType();

  @Nullable String tenantId();

  Set<String> scopes();

  Set<String> roles();

  default boolean hasScope(String scope) {
    Set<String> s = scopes();
    return s.contains("*") || s.contains(scope);
  }

  default boolean hasRole(String role) {
    return roles().contains(role);
  }

  @Override
  default String authIdentifier() {
    return principalType().name().toLowerCase(java.util.Locale.ROOT) + ":" + principalId();
  }
}
