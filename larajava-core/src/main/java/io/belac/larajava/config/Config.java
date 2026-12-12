package io.belac.larajava.config;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Typed settings over an [Env].
///
/// A dotted key maps to an environment variable in upper snake case: `app.name` is `APP_NAME`
/// and `http.max-body` is `HTTP_MAX_BODY`. Every lookup takes a default, except [#require],
/// so an app runs with an empty environment.
public final class Config {

  private final Env env;

  public Config(Env env) {
    this.env = env;
  }

  /// The environment variable a key reads: `http.max-body` → `HTTP_MAX_BODY`.
  public static String envName(String key) {
    StringBuilder sb = new StringBuilder(key.length());
    for (int i = 0; i < key.length(); i++) {
      char c = key.charAt(i);
      sb.append(c == '.' || c == '-' ? '_' : Character.toUpperCase(c));
    }
    return sb.toString();
  }

  public Env env() {
    return env;
  }

  /// The raw value, or null when unset or blank.
  public @Nullable String raw(String key) {
    String v = env.get(envName(key));
    return v == null || v.isBlank() ? null : v.strip();
  }

  public String string(String key, String fallback) {
    String v = raw(key);
    return v != null ? v : fallback;
  }

  /// A value that must be set.
  public String require(String key) {
    String v = raw(key);
    if (v == null) {
      throw new ConfigException(envName(key) + " must be set");
    }
    return v;
  }

  public int integer(String key, int fallback) {
    String v = raw(key);
    if (v == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(v);
    } catch (NumberFormatException e) {
      throw new ConfigException(envName(key) + " must be a whole number, not '" + v + "'");
    }
  }

  /// `true`, `1`, `yes` and `on` are true; `false`, `0`, `no` and `off` are false.
  public boolean bool(String key, boolean fallback) {
    String v = raw(key);
    if (v == null) {
      return fallback;
    }
    return switch (v.toLowerCase(Locale.ROOT)) {
      case "true", "1", "yes", "on" -> true;
      case "false", "0", "no", "off" -> false;
      default -> throw new ConfigException(envName(key) + " must be true or false, not '" + v + "'");
    };
  }

  /// `250ms`, `30s`, `5m`, `2h`, `1d`, or ISO-8601 such as `PT30S`.
  public Duration duration(String key, Duration fallback) {
    String v = raw(key);
    if (v == null) {
      return fallback;
    }
    String s = v.toLowerCase(Locale.ROOT);
    try {
      if (s.startsWith("p")) {
        return Duration.parse(v.toUpperCase(Locale.ROOT));
      }
      if (s.endsWith("ms")) {
        return Duration.ofMillis(Long.parseLong(s.substring(0, s.length() - 2).strip()));
      }
      long n = Long.parseLong(s.substring(0, s.length() - 1).strip());
      return switch (s.charAt(s.length() - 1)) {
        case 's' -> Duration.ofSeconds(n);
        case 'm' -> Duration.ofMinutes(n);
        case 'h' -> Duration.ofHours(n);
        case 'd' -> Duration.ofDays(n);
        default -> throw new NumberFormatException(v);
      };
    } catch (NumberFormatException | DateTimeParseException | StringIndexOutOfBoundsException e) {
      throw new ConfigException(envName(key) + " must be a duration such as 30s, not '" + v + "'");
    }
  }

  /// A size in bytes: `512`, `64kb`, `2mb`, `1gb` (powers of 1024).
  public long bytes(String key, long fallback) {
    String v = raw(key);
    if (v == null) {
      return fallback;
    }
    String s = v.toLowerCase(Locale.ROOT).replace(" ", "");
    long unit = 1;
    if (s.endsWith("kb")) {
      unit = 1024L;
    } else if (s.endsWith("mb")) {
      unit = 1024L * 1024;
    } else if (s.endsWith("gb")) {
      unit = 1024L * 1024 * 1024;
    }
    String digits = unit == 1 ? (s.endsWith("b") ? s.substring(0, s.length() - 1) : s)
        : s.substring(0, s.length() - 2);
    try {
      return Math.multiplyExact(Long.parseLong(digits), unit);
    } catch (NumberFormatException | ArithmeticException e) {
      throw new ConfigException(envName(key) + " must be a size such as 2mb, not '" + v + "'");
    }
  }

  /// `APP_ENV`, default `production`.
  public String environment() {
    return string("app.env", "production");
  }

  /// `APP_DEBUG`, default false. Adds exception details to error responses.
  public boolean debug() {
    return bool("app.debug", false);
  }

  /// `APP_NAME`, default `Larajava`.
  public String appName() {
    return string("app.name", "Larajava");
  }
}
