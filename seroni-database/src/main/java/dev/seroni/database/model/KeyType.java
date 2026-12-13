package dev.seroni.database.model;

/// The type of a model's `id`.
public enum KeyType {
  /// A `long` the database assigns on insert; `0` means not saved.
  LONG,
  /// A `UUID` (v7) generated on create; `null` means not saved.
  UUID,
  /// A 26-character ULID generated on create (`@UlidKey String id`); `null`/empty means not saved.
  ULID;

  /// Whether the framework assigns the key before insert (UUID or ULID).
  public boolean isClientAssigned() {
    return this == UUID || this == ULID;
  }
}
