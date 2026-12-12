package io.belac.larajava.hash;

import io.belac.larajava.ValueBased;

/// A stored bcrypt password hash whose `toString()` is always redacted and which refuses JSON
/// serialization so hashes never leak onto responses by accident (matching Laravel Rust).
@ValueBased
public record PasswordHash(String value) {

  public static PasswordHash of(String value) {
    return new PasswordHash(value);
  }

  @Override
  public String toString() {
    return "PasswordHash([redacted])";
  }
}
