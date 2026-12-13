package dev.seroni.passport;

import dev.seroni.ValueBased;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// OAuth2 token response returned by `client_credentials`, `authorization_code`, and
/// `refresh_token` grants.
@ValueBased
public record IssuedToken(
    String tokenType,
    String accessToken,
    long expiresIn,
    @Nullable String refreshToken,
    Set<String> scopes,
    String algorithm) {

  public IssuedToken {
    scopes = Set.copyOf(scopes);
  }
}
