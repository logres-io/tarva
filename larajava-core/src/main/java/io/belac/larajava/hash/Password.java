package io.belac.larajava.hash;

import io.belac.larajava.ValueBased;

/// A plaintext password wrapped so its `toString()` is always redacted and Jackson refuses to
/// serialize it into a JSON response (matching Laravel Rust's `Password`).
@ValueBased
public record Password(String value) {

  public static Password of(String value) {
    return new Password(value);
  }

  @Override
  public String toString() {
    return "Password([redacted])";
  }
}
