package dev.tarva.validation;

import dev.tarva.support.Str;
import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/// Additional format, digit, date-format, and object-key rules (`timezone`, `json`, `base64`,
/// `ulid`, `macAddress`, `dateFormat`, `urlSchemes`, `minDigits`, `maxDigits`, `digitsBetween`,
/// `requiredKeys`, `allowedKeys`).
final class ExtraFormatRules {

  private static final Pattern MAC_PATTERN =
      Pattern.compile("^([0-9A-Fa-f]{2})([:-])(?:[0-9A-Fa-f]{2}\\2){4}[0-9A-Fa-f]{2}$");
  private static final Pattern BASE64_CHARS = Pattern.compile("^[A-Za-z0-9+/]*={0,2}$");

  static final Rule TIMEZONE =
      NamedRule.of(
          "timezone",
          ctx -> {
            String t = ctx.text();
            if (t == null || !ZoneId.getAvailableZoneIds().contains(t)) {
              ctx.fail("The :attribute field must be a valid timezone.");
            }
          });

  static final Rule JSON =
      NamedRule.of(
          "json",
          ctx -> {
            String t = ctx.text();
            if (t == null || !Str.isJson(t)) {
              ctx.fail("The :attribute field must be a valid JSON string.");
            }
          });

  static final Rule BASE64 =
      NamedRule.of(
          "base64",
          ctx -> {
            String t = ctx.text();
            if (t == null || t.isEmpty() || t.length() % 4 != 0 || !BASE64_CHARS.matcher(t).matches()) {
              ctx.fail("The :attribute field must be a valid base64 string.");
              return;
            }
            try {
              Base64.getDecoder().decode(t);
            } catch (IllegalArgumentException e) {
              ctx.fail("The :attribute field must be a valid base64 string.");
            }
          });

  static final Rule ULID =
      NamedRule.of(
          "ulid",
          ctx -> {
            String t = ctx.text();
            if (t == null || !Str.isUlid(t)) {
              ctx.fail("The :attribute field must be a valid ULID.");
            }
          });

  static final Rule MAC_ADDRESS =
      NamedRule.of(
          "macAddress",
          ctx -> {
            String t = ctx.text();
            if (t == null || !MAC_PATTERN.matcher(t).matches()) {
              ctx.fail("The :attribute field must be a valid MAC address.");
            }
          });

  private ExtraFormatRules() {}

  static Rule dateFormat(String pattern) {
    DateTimeFormatter fmt =
        DateTimeFormatter.ofPattern(pattern, Locale.ROOT).withResolverStyle(ResolverStyle.SMART);
    return NamedRule.of(
        "dateFormat",
        ctx -> {
          String t = ctx.text();
          if (t == null) {
            ctx.fail("The :attribute field must match the format " + pattern + ".");
            return;
          }
          try {
            java.time.temporal.TemporalAccessor parsed = fmt.parse(t);
            if (!fmt.format(parsed).equals(t)) {
              ctx.fail("The :attribute field must match the format " + pattern + ".");
            }
          } catch (DateTimeParseException e) {
            ctx.fail("The :attribute field must match the format " + pattern + ".");
          }
        });
  }

  static Rule urlSchemes(String... schemes) {
    Set<String> allowed = new LinkedHashSet<>();
    for (String s : schemes) {
      allowed.add(s.toLowerCase(Locale.ROOT));
    }
    return NamedRule.of(
        "urlSchemes",
        ctx -> {
          String t = ctx.text();
          if (t == null || !Formats.isUrl(t)) {
            ctx.fail("The :attribute field must be a valid URL.");
            return;
          }
          try {
            String scheme = URI.create(t).getScheme();
            if (scheme == null || !allowed.contains(scheme.toLowerCase(Locale.ROOT))) {
              ctx.fail("The :attribute field must use an allowed URL scheme.");
            }
          } catch (IllegalArgumentException e) {
            ctx.fail("The :attribute field must be a valid URL.");
          }
        });
  }

  static Rule minDigits(int min) {
    if (min < 1) {
      throw new IllegalArgumentException("minDigits must be >= 1");
    }
    return NamedRule.of(
        "minDigits",
        ctx -> {
          int digits = countIntegerDigits(ctx.text());
          if (digits < min) {
            ctx.fail("The :attribute field must have at least " + min + " digits.");
          }
        });
  }

  static Rule maxDigits(int max) {
    if (max < 1) {
      throw new IllegalArgumentException("maxDigits must be >= 1");
    }
    return NamedRule.of(
        "maxDigits",
        ctx -> {
          int digits = countIntegerDigits(ctx.text());
          if (digits < 0 || digits > max) {
            ctx.fail("The :attribute field must not have more than " + max + " digits.");
          }
        });
  }

  static Rule digitsBetween(int min, int max) {
    if (min < 1 || max < min) {
      throw new IllegalArgumentException("digitsBetween requires 1 <= min <= max");
    }
    return NamedRule.of(
        "digitsBetween",
        ctx -> {
          int digits = countIntegerDigits(ctx.text());
          if (digits < min || digits > max) {
            ctx.fail("The :attribute field must be between " + min + " and " + max + " digits.");
          }
        });
  }

  static Rule requiredKeys(String... keys) {
    Set<String> required = Set.of(keys);
    return NamedRule.of(
        "requiredKeys",
        ctx -> {
          InputData v = ctx.value();
          if (v == null || !v.isObject()) {
            ctx.fail("The :attribute field must contain required keys.");
            return;
          }
          for (String k : required) {
            if (v.get(k) == null) {
              ctx.fail("The :attribute field must contain entries for: " + String.join(", ", keys) + ".");
              return;
            }
          }
        });
  }

  static Rule allowedKeys(String... keys) {
    Set<String> allowed = Set.of(keys);
    return NamedRule.of(
        "allowedKeys",
        ctx -> {
          InputData v = ctx.value();
          if (v == null || !v.isObject()) {
            ctx.fail("The :attribute field must be an object.");
            return;
          }
          for (String k : v.keys()) {
            if (!allowed.contains(k)) {
              ctx.fail("The :attribute field contains an unexpected key: " + k + ".");
              return;
            }
          }
        });
  }

  private static int countIntegerDigits(String text) {
    if (text == null || text.isEmpty()) {
      return -1;
    }
    int start = (text.charAt(0) == '-' || text.charAt(0) == '+') ? 1 : 0;
    if (start >= text.length()) {
      return -1;
    }
    int count = 0;
    for (int i = start; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c < '0' || c > '9') {
        return -1;
      }
      count++;
    }
    return count;
  }
}
