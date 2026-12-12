package io.belac.larajava.validation;

import java.math.BigDecimal;

/// Laravel's English messages and the small helpers that fill them in. Messages are built only
/// when a check fails.
final class Messages {

  static final String REQUIRED = "The :attribute field is required.";
  static final String STRING = "The :attribute field must be a string.";
  static final String INTEGER = "The :attribute field must be an integer.";
  static final String NUMERIC = "The :attribute field must be a number.";
  static final String BOOLEAN = "The :attribute field must be true or false.";
  static final String DATE = "The :attribute field must be a valid date.";
  static final String UUID = "The :attribute field must be a valid UUID.";
  static final String INVALID = "The selected :attribute is invalid.";
  static final String LIST = "The :attribute field must be a list.";
  static final String ARRAY = "The :attribute field must be an array.";

  private Messages() {}

  /// The attribute as Laravel shows it: underscores as spaces (`first_name` → `first name`),
  /// dots kept (`author.name`).
  static String label(String key) {
    return key.indexOf('_') < 0 ? key : key.replace('_', ' ');
  }

  /// `template` with `:attribute` filled in for `key`.
  static String format(String template, String key) {
    return template.replace(":attribute", label(key));
  }

  /// A number as Laravel prints a rule's parameter: `5`, `2.5`.
  static String number(double value) {
    if (value == Math.rint(value) && Math.abs(value) < 1e15) {
      return Long.toString((long) value);
    }
    return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
  }

  /// Values joined as Laravel's `:values`: `a, b, c`.
  static String join(String[] values) {
    return String.join(", ", values);
  }
}
