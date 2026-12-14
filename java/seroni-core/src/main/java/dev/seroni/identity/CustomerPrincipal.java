package dev.seroni.identity;

import dev.seroni.ValueBased;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// A B2C customer principal (local credentials, consumer social login, self-signup).
@ValueBased
public record CustomerPrincipal(
    String principalId,
    String email,
    @Nullable String name,
    boolean emailVerified,
    Set<String> scopes,
    Set<String> roles,
    @Nullable String passwordHash,
    @Nullable String rememberToken) implements Principal {

  public CustomerPrincipal {
    scopes = Set.copyOf(scopes);
    roles = Set.copyOf(roles);
  }

  @Override
  public PrincipalType principalType() {
    return PrincipalType.CUSTOMER;
  }

  @Override
  public @Nullable String tenantId() {
    return null;
  }

  @Override
  public String authPassword() {
    return passwordHash == null ? "" : passwordHash;
  }

  @Override
  public @Nullable String authRememberToken() {
    return rememberToken;
  }
}
