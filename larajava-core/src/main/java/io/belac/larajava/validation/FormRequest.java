package io.belac.larajava.validation;

/// An [Input] record that can be validated: it says who may send it and which rules its fields
/// follow. Both methods are abstract, so forgetting the authorization is a compile error.
///
/// Both run on the bound record, so they may read its components; see [Validate] for the order.
public interface FormRequest {

  /// Whether the current caller may send this input. Runs before any rule.
  Authorization authorize();

  /// The rules of this input's fields.
  Rules rules();
}
