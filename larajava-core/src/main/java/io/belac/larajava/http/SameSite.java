package io.belac.larajava.http;

import io.belac.larajava.config.ConfigException;
import java.util.Locale;

/// The `SameSite` attribute of an HTTP cookie.
public enum SameSite {
  LAX("Lax"),
  STRICT("Strict"),
  NONE("None");

  private final String headerValue;

  SameSite(String headerValue) {
    this.headerValue = headerValue;
  }

  public String headerValue() {
    return headerValue;
  }

  /// Parses `lax`, `strict` or `none` (case-insensitive).
  public static SameSite parse(String value) {
    return switch (value.strip().toLowerCase(Locale.ROOT)) {
      case "lax" -> LAX;
      case "strict" -> STRICT;
      case "none" -> NONE;
      default -> throw new ConfigException(
          "SameSite must be lax, strict or none, not '" + value + "'");
    };
  }
}
