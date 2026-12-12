package io.belac.larajava.auth;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Loads and updates users for [AuthSession], [PasswordBroker] and [EmailVerification].
public interface UserProvider<U extends Authenticatable> {

  /// Finds a user by their [#authIdentifier()], or returns `null` when missing or inactive.
  @Nullable U findById(String id);

  /// Finds a user by their login credential (email or configured username), or returns `null`.
  @Nullable U findByCredentials(String login);

  /// Persists a newly hashed password for `user`.
  void updatePassword(U user, String hashedPassword);

  /// Persists or clears the user's remember-me token.
  void updateRememberToken(U user, @Nullable String token);

  /// Marks the user's email address as verified at `verifiedAt`.
  default void markEmailAsVerified(U user, Instant verifiedAt) {}
}
