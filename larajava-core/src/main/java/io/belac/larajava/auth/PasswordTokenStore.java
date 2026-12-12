package io.belac.larajava.auth;

import org.jspecify.annotations.Nullable;

/// Storage for password-reset tokens (keyed by lowercase email).
public interface PasswordTokenStore {

  void put(String email, PasswordTokenEntry entry);

  @Nullable PasswordTokenEntry find(String email);

  void delete(String email);
}
