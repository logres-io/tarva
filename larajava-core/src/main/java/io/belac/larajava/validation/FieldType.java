package io.belac.larajava.validation;

/// What a field holds, as far as the rules care: it picks the string, numeric or list wording
/// of `min`, `max`, `between`, `size`, `gt` and the like.
public enum FieldType {
  STRING,
  /// `long`, `int` and their boxes.
  INTEGER,
  /// `double`, `Double` and `BigDecimal`.
  NUMBER,
  BOOLEAN,
  /// `Instant` and `LocalDate`.
  DATE,
  UUID,
  ENUM,
  LIST,
  /// A nested `@Input` record (an object in JSON).
  INPUT;

  /// Whether sizes of this type are the value itself.
  boolean numeric() {
    return this == INTEGER || this == NUMBER;
  }

  /// Whether sizes of this type are item counts.
  boolean countable() {
    return this == LIST || this == INPUT;
  }
}
