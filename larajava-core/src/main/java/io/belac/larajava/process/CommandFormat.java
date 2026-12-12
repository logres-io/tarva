package io.belac.larajava.process;

import java.util.List;

/// Formats command lines with safe single-quoting for arguments containing whitespace, and performs
/// wildcard `*` matching for [ProcessFake].
final class CommandFormat {

  private CommandFormat() {}

  static String format(List<String> argv) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < argv.size(); i++) {
      if (i > 0) {
        sb.append(' ');
      }
      String arg = argv.get(i);
      if (needsQuoting(arg)) {
        sb.append('\'').append(arg.replace("'", "'\\''")).append('\'');
      } else {
        sb.append(arg);
      }
    }
    return sb.toString();
  }

  private static boolean needsQuoting(String arg) {
    if (arg.isEmpty()) {
      return true;
    }
    for (int i = 0; i < arg.length(); i++) {
      char c = arg.charAt(i);
      if (Character.isWhitespace(c) || c == '\'' || c == '"' || c == '$' || c == '%' || c == '\\') {
        return true;
      }
    }
    return false;
  }

  static boolean glob(String pattern, String text) {
    int p = 0;
    int t = 0;
    int starIdx = -1;
    int match = 0;
    while (t < text.length()) {
      if (p < pattern.length() && pattern.charAt(p) == text.charAt(t)) {
        p++;
        t++;
      } else if (p < pattern.length() && pattern.charAt(p) == '*') {
        starIdx = p;
        match = t;
        p++;
      } else if (starIdx != -1) {
        p = starIdx + 1;
        match++;
        t = match;
      } else {
        return false;
      }
    }
    while (p < pattern.length() && pattern.charAt(p) == '*') {
      p++;
    }
    return p == pattern.length();
  }
}
