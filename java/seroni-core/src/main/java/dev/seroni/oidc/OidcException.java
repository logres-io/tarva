package dev.seroni.oidc;

import dev.seroni.http.HttpException;

/// Thrown when Enterprise OIDC discovery, state/nonce/PKCE verification, JWKS signature check, or
/// Entra tenant allowlist validation fails.
public final class OidcException extends HttpException {

  private static final long serialVersionUID = 1L;

  public OidcException(String message) {
    super(401, message);
  }
}
