package io.belac.larajava.validation;

/// Normalization transforms applied to string fields during input binding, before validation rules
/// run (matching Laravel Rust's `#[transform(..)]` and Laravel Go's `transform` tag).
public enum TransformKind {
  LOWERCASE,
  UPPERCASE,
  TRIM,
  SQUISH
}
