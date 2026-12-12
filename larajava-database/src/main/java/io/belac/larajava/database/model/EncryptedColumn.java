package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// A column descriptor for an `Encrypted<T>` or `PasswordHash` column. Intentionally exposes ONLY
/// [#isNull()] and [#isNotNull()] (no `eq`, `lt`, `like`), so filtering on ciphertext fails at
/// compile time, matching Laravel Rust.
@ValueBased
public record EncryptedColumn<M>(String name) {

  public Predicate<M> isNull() {
    return new NullPredicate<>(name, false);
  }

  public Predicate<M> isNotNull() {
    return new NullPredicate<>(name, true);
  }
}
