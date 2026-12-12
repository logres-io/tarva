package io.belac.larajava.validation;

/// Number checks on input text, with no regular expressions and no exceptions.
final class Numbers {

  private Numbers() {}

  /// An optionally signed run of digits: `42`, `-7`.
  static boolean isInteger(String s) {
    int i = s.startsWith("-") || s.startsWith("+") ? 1 : 0;
    if (i == s.length()) {
      return false;
    }
    for (; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  /// A number as PHP's `is_numeric` reads one: an optional sign, digits with an optional
  /// fraction (`1.5`, `.5`, `5.`), and an optional exponent (`1e3`). No `NaN`, no `Infinity`,
  /// no hexadecimal.
  static boolean isNumeric(String s) {
    int i = 0;
    int n = s.length();
    if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
      i++;
    }
    int digits = 0;
    while (i < n && isDigit(s.charAt(i))) {
      i++;
      digits++;
    }
    if (i < n && s.charAt(i) == '.') {
      i++;
      while (i < n && isDigit(s.charAt(i))) {
        i++;
        digits++;
      }
    }
    if (digits == 0) {
      return false;
    }
    if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
      i++;
      if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
        i++;
      }
      int exponent = 0;
      while (i < n && isDigit(s.charAt(i))) {
        i++;
        exponent++;
      }
      if (exponent == 0) {
        return false;
      }
    }
    return i == n;
  }

  /// Only the digits 0-9.
  static boolean isDigits(String s) {
    if (s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      if (!isDigit(s.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  /// The number of digits after the decimal point of a numeric text (`1.50` → 2), or -1 when
  /// it has an exponent.
  static int decimalPlaces(String s) {
    if (s.indexOf('e') >= 0 || s.indexOf('E') >= 0) {
      return -1;
    }
    int dot = s.indexOf('.');
    return dot < 0 ? 0 : s.length() - dot - 1;
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }
}
