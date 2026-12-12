package io.belac.larajava.config;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Parses a `.env` file.
///
/// Supported, line by line:
/// - `KEY=value`, with an optional `export ` prefix; blank lines and `#` comments are skipped.
/// - Unquoted values are trimmed, and ` #` starts an inline comment.
/// - `'single quoted'` values are taken literally.
/// - `"double quoted"` values understand `\n`, `\t`, `\"`, `\\` and `\$`.
/// - `${NAME}` in unquoted and double-quoted values expands to an earlier key in the file, or
///   to the process environment, or to nothing.
final class DotEnv {

  private DotEnv() {}

  static Map<String, String> parse(String content, Map<String, String> processEnv) {
    Map<String, String> out = new LinkedHashMap<>();
    String[] lines = content.split("\r?\n", -1);
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].strip();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      if (line.startsWith("export ")) {
        line = line.substring("export ".length()).stripLeading();
      }
      int eq = line.indexOf('=');
      if (eq < 1) {
        throw new ConfigException(".env line " + (i + 1) + " is not KEY=value");
      }
      String key = line.substring(0, eq).strip();
      if (!validKey(key)) {
        throw new ConfigException(".env line " + (i + 1) + " has an invalid key: " + key);
      }
      String raw = line.substring(eq + 1).stripLeading();
      out.put(key, value(raw, i + 1, out, processEnv));
    }
    return out;
  }

  private static String value(
      String raw, int lineNumber, Map<String, String> seen, Map<String, String> processEnv) {
    if (raw.startsWith("'")) {
      int end = raw.indexOf('\'', 1);
      if (end < 0) {
        throw new ConfigException(".env line " + lineNumber + " has an unclosed single quote");
      }
      return raw.substring(1, end);
    }
    if (raw.startsWith("\"")) {
      int end = closingDoubleQuote(raw);
      if (end < 0) {
        throw new ConfigException(".env line " + lineNumber + " has an unclosed double quote");
      }
      return expand(raw.substring(1, end), true, seen, processEnv);
    }
    int comment = raw.indexOf(" #");
    String text = comment >= 0 ? raw.substring(0, comment) : raw;
    return expand(text.strip(), false, seen, processEnv);
  }

  private static int closingDoubleQuote(String raw) {
    for (int i = 1; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == '\\') {
        i++;
      } else if (c == '"') {
        return i;
      }
    }
    return -1;
  }

  private static String expand(
      String text, boolean escapes, Map<String, String> seen, Map<String, String> processEnv) {
    StringBuilder sb = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (escapes && c == '\\' && i + 1 < text.length()) {
        char n = text.charAt(++i);
        switch (n) {
          case 'n' -> sb.append('\n');
          case 't' -> sb.append('\t');
          case 'r' -> sb.append('\r');
          default -> sb.append(n);
        }
      } else if (c == '$' && i + 1 < text.length() && text.charAt(i + 1) == '{') {
        int close = text.indexOf('}', i + 2);
        if (close < 0) {
          sb.append(c);
          continue;
        }
        String name = text.substring(i + 2, close);
        String found = lookup(name, seen, processEnv);
        if (found != null) {
          sb.append(found);
        }
        i = close;
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  private static @Nullable String lookup(
      String name, Map<String, String> seen, Map<String, String> processEnv) {
    String v = seen.get(name);
    return v != null ? v : processEnv.get(name);
  }

  private static boolean validKey(String key) {
    for (int i = 0; i < key.length(); i++) {
      char c = key.charAt(i);
      boolean ok =
          c == '_'
              || (c >= 'A' && c <= 'Z')
              || (c >= 'a' && c <= 'z')
              || (i > 0 && (c == '.' || (c >= '0' && c <= '9')));
      if (!ok) {
        return false;
      }
    }
    return !key.isEmpty();
  }
}
