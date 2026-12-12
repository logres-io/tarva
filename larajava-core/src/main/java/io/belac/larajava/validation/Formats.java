package io.belac.larajava.validation;

import java.util.regex.Pattern;

/// Format checks. Simple formats are checked by hand; the two that need regular expressions
/// compile them once, here.
final class Formats {

  /// The WHATWG (HTML `<input type=email>`) address syntax.
  private static final Pattern EMAIL = Pattern.compile(
      "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
          + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$");

  /// A scheme, `://`, optional credentials, a host (name, IPv4 or `[IPv6]`), an optional
  /// port, and an optional path, query and fragment without spaces.
  private static final Pattern URL = Pattern.compile(
      "^[A-Za-z][A-Za-z0-9+.-]*://(?:[^\\s/?#@]+@)?"
          + "(?:\\[[0-9A-Fa-f:.]+\\]|[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]*[\\p{L}\\p{N}])?"
          + "(?:\\.[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]*[\\p{L}\\p{N}])?)*\\.?)"
          + "(?::[0-9]{1,5})?(?:[/?#]\\S*)?$");

  private Formats() {}

  static boolean isEmail(String s) {
    return EMAIL.matcher(s).matches();
  }

  static boolean isUrl(String s) {
    return URL.matcher(s).matches();
  }

  /// `8-4-4-4-12` hexadecimal digits, any version.
  static boolean isUuid(String s) {
    if (s.length() != 36) {
      return false;
    }
    for (int i = 0; i < 36; i++) {
      char c = s.charAt(i);
      boolean dash = i == 8 || i == 13 || i == 18 || i == 23;
      if (dash ? c != '-' : Character.digit(c, 16) < 0) {
        return false;
      }
    }
    return true;
  }

  /// `#` and 3, 4, 6 or 8 hexadecimal digits.
  static boolean isHexColor(String s) {
    int n = s.length() - 1;
    if (s.isEmpty() || s.charAt(0) != '#' || (n != 3 && n != 4 && n != 6 && n != 8)) {
      return false;
    }
    for (int i = 1; i < s.length(); i++) {
      if (Character.digit(s.charAt(i), 16) < 0) {
        return false;
      }
    }
    return true;
  }

  /// Four decimal octets, 0-255, without leading zeros.
  static boolean isIpv4(String s) {
    return isIpv4(s, 0, s.length());
  }

  private static boolean isIpv4(String s, int from, int to) {
    int parts = 0;
    int i = from;
    while (i <= to) {
      int end = s.indexOf('.', i);
      if (end < 0 || end > to) {
        end = to;
      }
      int len = end - i;
      if (len < 1 || len > 3 || (len > 1 && s.charAt(i) == '0')) {
        return false;
      }
      int value = 0;
      for (int j = i; j < end; j++) {
        char c = s.charAt(j);
        if (c < '0' || c > '9') {
          return false;
        }
        value = value * 10 + (c - '0');
      }
      if (value > 255) {
        return false;
      }
      parts++;
      i = end + 1;
      if (end == to) {
        break;
      }
    }
    return parts == 4 && i == to + 1;
  }

  /// Eight groups of up to four hexadecimal digits, with at most one `::` standing for one or
  /// more zero groups, and optionally an IPv4 address as the last 32 bits.
  static boolean isIpv6(String s) {
    int n = s.length();
    if (n < 2) {
      return false;
    }
    int groups = 0;
    boolean compressed = false;
    int i = 0;
    if (s.startsWith("::")) {
      compressed = true;
      i = 2;
      if (i == n) {
        return true;
      }
    } else if (s.charAt(0) == ':') {
      return false;
    }
    while (i < n) {
      int end = s.indexOf(':', i);
      if (end < 0) {
        end = n;
      }
      if (end == i) {
        return false;
      }
      if (end == n && s.indexOf('.', i) >= 0) {
        if (!isIpv4(s, i, n)) {
          return false;
        }
        groups += 2;
        break;
      }
      if (end - i > 4) {
        return false;
      }
      for (int j = i; j < end; j++) {
        if (Character.digit(s.charAt(j), 16) < 0) {
          return false;
        }
      }
      groups++;
      if (end == n) {
        break;
      }
      if (end + 1 < n && s.charAt(end + 1) == ':') {
        if (compressed) {
          return false;
        }
        compressed = true;
        i = end + 2;
        if (i == n) {
          break;
        }
      } else if (end + 1 == n) {
        return false;
      } else {
        i = end + 1;
      }
    }
    return compressed ? groups < 8 : groups == 8;
  }
}
