package dev.tarva.oauth;

import org.jspecify.annotations.Nullable;

/// Thrown when an OAuth authorization callback fails validation, state verification, or token
/// exchange.
public final class OAuthException extends RuntimeException {

  private final @Nullable String errorCode;

  public OAuthException(String message) {
    this(message, null, null);
  }

  public OAuthException(String message, @Nullable Throwable cause) {
    this(message, null, cause);
  }

  private OAuthException(String message, @Nullable String errorCode, @Nullable Throwable cause) {
    super(message, cause);
    this.errorCode = errorCode;
  }

  public static OAuthException withCode(String errorCode, String message) {
    return new OAuthException(message, errorCode, null);
  }

  /// Machine-readable error code when available (e.g. `state_mismatch`, `session_expired`,
  /// `provider_error`), or `null`.
  public @Nullable String errorCode() {
    return errorCode;
  }
}
