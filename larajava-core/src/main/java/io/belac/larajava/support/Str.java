package io.belac.larajava.support;

import io.belac.larajava.json.Json;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.InstantSource;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// String helpers matching Laravel's `Str` / Laravel Go's `strings` package.
public final class Str {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final String ALPHANUM =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
  private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
  private static final Pattern NON_ASCII = Pattern.compile("[^\\p{ASCII}]");
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");
  private static final Pattern UUID_PATTERN = Pattern.compile(
      "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
  private static final Pattern ULID_PATTERN = Pattern.compile("^[0-7][0-9A-HJKMNP-TV-Z]{25}$");

  private Str() {}

  public static String studly(String value) {
    StringBuilder out = new StringBuilder(value.length());
    boolean cap = true;
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '_' || c == '-' || Character.isWhitespace(c)) {
        cap = true;
      } else if (cap) {
        out.append(Character.toUpperCase(c));
        cap = false;
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  public static String camel(String value) {
    String s = studly(value);
    return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
  }

  public static String snake(String value) {
    return snake(value, '_');
  }

  public static String kebab(String value) {
    return snake(value, '-');
  }

  public static String snake(String value, char delimiter) {
    StringBuilder out = new StringBuilder(value.length() + 4);
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '-' || c == '_' || Character.isWhitespace(c)) {
        if (!out.isEmpty() && out.charAt(out.length() - 1) != delimiter) {
          out.append(delimiter);
        }
      } else if (Character.isUpperCase(c)) {
        if (!out.isEmpty() && out.charAt(out.length() - 1) != delimiter) {
          boolean prevLower = i > 0 && Character.isLowerCase(value.charAt(i - 1));
          boolean nextLower = i + 1 < value.length() && Character.isLowerCase(value.charAt(i + 1));
          if (prevLower || nextLower) {
            out.append(delimiter);
          }
        }
        out.append(Character.toLowerCase(c));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  public static String title(String value) {
    StringBuilder out = new StringBuilder(value.length());
    boolean cap = true;
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (Character.isWhitespace(c)) {
        out.append(c);
        cap = true;
      } else if (cap) {
        out.append(Character.toUpperCase(c));
        cap = false;
      } else {
        out.append(Character.toLowerCase(c));
      }
    }
    return out.toString();
  }

  public static String headline(String value) {
    return title(snake(value, ' '));
  }

  public static String slug(String value) {
    return slug(value, "-");
  }

  public static String slug(String value, String separator) {
    String normalized = Normalizer.normalize(value, Normalizer.Form.NFD);
    String ascii = NON_ASCII.matcher(normalized).replaceAll("");
    StringBuilder out = new StringBuilder(ascii.length());
    boolean sep = false;
    for (int i = 0; i < ascii.length(); i++) {
      char c = Character.toLowerCase(ascii.charAt(i));
      if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
        if (sep && !out.isEmpty()) {
          out.append(separator);
        }
        out.append(c);
        sep = false;
      } else if (c == ' ' || c == '-' || c == '_' || c == '/' || c == '.') {
        sep = true;
      }
    }
    return out.toString();
  }

  public static String squish(String value) {
    return WHITESPACE.matcher(value.strip()).replaceAll(" ");
  }

  public static String limit(String value, int maxLength) {
    return limit(value, maxLength, "...");
  }

  public static String limit(String value, int maxLength, String end) {
    if (value.length() <= maxLength) {
      return value;
    }
    return value.substring(0, Math.max(0, maxLength)).stripTrailing() + end;
  }

  public static String words(String value, int wordCount) {
    return words(value, wordCount, "...");
  }

  public static String words(String value, int wordCount, String end) {
    String trimmed = squish(value);
    if (trimmed.isEmpty()) {
      return "";
    }
    String[] parts = trimmed.split(" ");
    if (parts.length <= wordCount) {
      return trimmed;
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < wordCount; i++) {
      if (i > 0) {
        sb.append(' ');
      }
      sb.append(parts[i]);
    }
    return sb.append(end).toString();
  }

  public static String mask(String value, char character, int index) {
    return mask(value, character, index, value.length());
  }

  public static String mask(String value, char character, int index, int length) {
    int n = value.length();
    if (n == 0 || length == 0) {
      return value;
    }
    int start = index < 0 ? Math.max(0, n + index) : Math.min(n, index);
    int end = length < 0 ? Math.max(start, n + length) : Math.min(n, start + length);
    StringBuilder sb = new StringBuilder(n);
    sb.append(value, 0, start);
    for (int i = start; i < end; i++) {
      sb.append(character);
    }
    sb.append(value, end, n);
    return sb.toString();
  }

  public static String before(String value, String search) {
    if (search.isEmpty()) {
      return value;
    }
    int idx = value.indexOf(search);
    return idx < 0 ? value : value.substring(0, idx);
  }

  public static String beforeLast(String value, String search) {
    if (search.isEmpty()) {
      return value;
    }
    int idx = value.lastIndexOf(search);
    return idx < 0 ? value : value.substring(0, idx);
  }

  public static String after(String value, String search) {
    if (search.isEmpty()) {
      return value;
    }
    int idx = value.indexOf(search);
    return idx < 0 ? value : value.substring(idx + search.length());
  }

  public static String afterLast(String value, String search) {
    if (search.isEmpty()) {
      return value;
    }
    int idx = value.lastIndexOf(search);
    return idx < 0 ? value : value.substring(idx + search.length());
  }

  public static String between(String value, String from, String to) {
    if (from.isEmpty() || to.isEmpty()) {
      return value;
    }
    return beforeLast(after(value, from), to);
  }

  /// Glob wildcard match (`*` matches any sequence of characters), as Laravel's `Str::is`.
  public static boolean isMatch(String pattern, String value) {
    if (pattern.equals(value)) {
      return true;
    }
    StringBuilder regex = new StringBuilder("^");
    for (int i = 0; i < pattern.length(); i++) {
      char c = pattern.charAt(i);
      if (c == '*') {
        regex.append(".*");
      } else {
        if ("\\^$.|?+()[]{}".indexOf(c) >= 0) {
          regex.append('\\');
        }
        regex.append(c);
      }
    }
    regex.append('$');
    return Pattern.compile(regex.toString(), Pattern.DOTALL).matcher(value).matches();
  }

  public static String random(int length) {
    if (length < 0) {
      throw new IllegalArgumentException("length must not be negative");
    }
    StringBuilder sb = new StringBuilder(length);
    for (int i = 0; i < length; i++) {
      sb.append(ALPHANUM.charAt(RANDOM.nextInt(ALPHANUM.length())));
    }
    return sb.toString();
  }

  public static UUID uuid() {
    return UUID.randomUUID();
  }

  /// Time-ordered RFC 9562 UUID v7 using `clock`.
  public static UUID orderedUuid(InstantSource clock) {
    long millis = clock.instant().toEpochMilli();
    byte[] rand = new byte[10];
    RANDOM.nextBytes(rand);
    long msb = (millis << 16) | 0x7000L | (((rand[0] & 0x0FL) << 8) | (rand[1] & 0xFFL));
    long lsb = 0x8000000000000000L;
    for (int i = 2; i < 10; i++) {
      lsb |= (rand[i] & 0xFFL) << ((9 - i) * 8);
    }
    return new UUID(msb, lsb);
  }

  /// Lexicographically sortable 26-character Crockford Base32 ULID using `clock`.
  public static String ulid(InstantSource clock) {
    long millis = clock.instant().toEpochMilli();
    char[] chars = new char[26];
    for (int i = 9; i >= 0; i--) {
      chars[i] = CROCKFORD[(int) (millis & 31L)];
      millis >>>= 5;
    }
    byte[] rand = new byte[10];
    RANDOM.nextBytes(rand);
    long hi = ((rand[0] & 0xFFL) << 32) | ((rand[1] & 0xFFL) << 24)
        | ((rand[2] & 0xFFL) << 16) | ((rand[3] & 0xFFL) << 8) | (rand[4] & 0xFFL);
    long lo = ((rand[5] & 0xFFL) << 32) | ((rand[6] & 0xFFL) << 24)
        | ((rand[7] & 0xFFL) << 16) | ((rand[8] & 0xFFL) << 8) | (rand[9] & 0xFFL);
    for (int i = 17; i >= 10; i--) {
      chars[i] = CROCKFORD[(int) (hi & 31L)];
      hi >>>= 5;
    }
    for (int i = 25; i >= 18; i--) {
      chars[i] = CROCKFORD[(int) (lo & 31L)];
      lo >>>= 5;
    }
    return new String(chars);
  }

  public static boolean isUuid(@Nullable String value) {
    return value != null && UUID_PATTERN.matcher(value).matches();
  }

  public static boolean isUlid(@Nullable String value) {
    return value != null && ULID_PATTERN.matcher(value.toUpperCase(Locale.ROOT)).matches();
  }

  public static boolean isJson(@Nullable String value) {
    if (value == null || value.isBlank()) {
      return false;
    }
    try {
      Json.mapper().readTree(value);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }
}
