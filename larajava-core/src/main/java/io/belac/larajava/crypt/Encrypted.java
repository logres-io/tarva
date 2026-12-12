package io.belac.larajava.crypt;

import io.belac.larajava.ValueBased;

/// A decrypted secret value whose string form is redacted and which refuses JSON serialization so
/// secrets never leak into logs or API responses by accident.
@ValueBased
public record Encrypted<T>(T value, boolean usesPreviousKey) {

  /// Wraps a plain value encrypted under the current key.
  public static <T> Encrypted<T> of(T value) {
    return new Encrypted<>(value, false);
  }

  @Override
  public String toString() {
    return "Encrypted([redacted])";
  }
}
