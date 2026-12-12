package io.belac.larajava.auth;

import org.jspecify.annotations.Nullable;

/// A user record that can authenticate with [Auth] and [AuthSession].
public interface Authenticatable {

  /// The stable string identifier stored in the session (for example `Long.toString(id)`).
  String authIdentifier();

  /// The stored bcrypt password hash.
  String authPassword();

  /// The stored "remember me" token, or `null` when none is set.
  default @Nullable String authRememberToken() {
    return null;
  }
}
