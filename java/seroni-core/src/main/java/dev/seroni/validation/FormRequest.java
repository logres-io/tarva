package dev.seroni.validation;

import java.util.Map;

/// An [Input] record that can be validated: it says who may send it and which rules its fields
/// follow. Both methods are abstract, so forgetting the authorization is a compile error.
///
/// Both run on the bound record, so they may read its components; see [Validate] for the order.
public interface FormRequest {

  /// Whether the current caller may send this input. Runs before any rule.
  Authorization authorize();

  /// The rules of this input's fields.
  Rules rules();

  /// Optional custom error messages keyed by `"field.rule"` (for example `"email.email"`) or
  /// `"field"`. Supports `:attribute` substitution.
  default Map<String, String> messages() {
    return Map.of();
  }

  /// Optional custom human-readable attribute labels keyed by field name (for example
  /// `"email" -> "email address"`).
  default Map<String, String> attributes() {
    return Map.of();
  }

  /// Named error bag for web redirects and Inertia visits (defaults to `"default"`).
  default String errorBag() {
    return "default";
  }
}
