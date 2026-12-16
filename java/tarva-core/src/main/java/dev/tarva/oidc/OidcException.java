package dev.tarva.oidc;

import dev.tarva.http.HttpException;
import org.jspecify.annotations.Nullable;

/// Thrown when Enterprise OIDC discovery, state/nonce/PKCE verification, JWKS signature check, or
/// Entra tenant allowlist validation fails.
public final class OidcException extends HttpException {

  private static final long serialVersionUID = 1L;

  private final @Nullable String errorCode;

  public OidcException(String message) {
    this(message, null);
  }

  private OidcException(String message, @Nullable String errorCode) {
    super(401, message);
    this.errorCode = errorCode;
  }

  public static OidcException withCode(String errorCode, String message) {
    return new OidcException(message, errorCode);
  }

  /// Machine-readable error code when available (e.g. `state_mismatch`, `session_expired`,
  /// `provider_error`), or `null`.
  public @Nullable String errorCode() {
    return errorCode;
  }
}
