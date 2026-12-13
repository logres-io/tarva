package io.belac.larajava.oauth;

import org.jspecify.annotations.Nullable;

/// Thrown when an OAuth authorization callback fails validation, state verification, or token
/// exchange.
public final class OAuthException extends RuntimeException {

  public OAuthException(String message) {
    super(message);
  }

  public OAuthException(String message, @Nullable Throwable cause) {
    super(message, cause);
  }
}
