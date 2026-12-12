package io.belac.larajava.database.model;

/// The type of a model's `id`.
public enum KeyType {
  /// A `long` the database assigns on insert; `0` means not saved.
  LONG,
  /// A `UUID` (v7) generated on create; `null` means not saved.
  UUID
}
