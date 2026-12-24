package dev.tarva.auth;

import org.jspecify.annotations.Nullable;

/// Storage for password-reset tokens (keyed by lowercase email).
public interface PasswordTokenStore {

  void put(String email, PasswordTokenEntry entry);

  @Nullable PasswordTokenEntry find(String email);

  void delete(String email);

  /// Deletes `entry` and returns whether this call was the one that did, so that of two requests with
  /// the same reset link only one succeeds. The default is not safe against that: a store shared by
  /// several requests should do it in one atomic step.
  default boolean consume(String email, PasswordTokenEntry entry) {
    if (!entry.equals(find(email))) {
      return false;
    }
    delete(email);
    return true;
  }
}
