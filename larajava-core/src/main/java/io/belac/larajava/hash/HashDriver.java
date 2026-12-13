package io.belac.larajava.hash;

/// Password hashing algorithm selected via `HASH_DRIVER` (`bcrypt` or `argon2id`).
public enum HashDriver {
  BCRYPT,
  ARGON2ID
}
