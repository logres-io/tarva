package io.belac.larajava.http;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// RFC 6265 `Cookie` and `Set-Cookie` header parsing and formatting.
public final class CookieCodec {

  private CookieCodec() {}

  /// Parses all incoming `Cookie` headers into a name-to-value map (first value wins per RFC 6265).
  public static Map<String, String> parseRequestCookies(Headers headers) {
    List<String> raw = headers.all("Cookie");
    if (raw.isEmpty()) {
      return Map.of();
    }
    Map<String, String> cookies = new LinkedHashMap<>();
    for (String header : raw) {
      int start = 0;
      int len = header.length();
      while (start < len) {
        int semi = header.indexOf(';', start);
        int end = semi < 0 ? len : semi;
        int eq = header.indexOf('=', start);
        if (eq > start && eq < end) {
          String name = header.substring(start, eq).strip();
          String value = header.substring(eq + 1, end).strip();
          if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
          }
          if (!name.isEmpty()) {
            cookies.putIfAbsent(name, value);
          }
        }
        start = end + 1;
      }
    }
    return cookies.isEmpty() ? Map.of() : Collections.unmodifiableMap(cookies);
  }

  /// Formats a [Cookie] as a `Set-Cookie` header value.
  public static String formatSetCookie(Cookie cookie) {
    StringBuilder sb = new StringBuilder(64);
    sb.append(cookie.name()).append('=').append(cookie.value());
    Duration maxAge = cookie.maxAge();
    if (maxAge != null) {
      sb.append("; Max-Age=").append(maxAge.toSeconds());
    }
    Instant expires = cookie.expires();
    if (expires != null) {
      sb.append("; Expires=")
          .append(DateTimeFormatter.RFC_1123_DATE_TIME.format(expires.atZone(ZoneOffset.UTC)));
    }
    String path = cookie.path();
    if (path != null && !path.isEmpty()) {
      sb.append("; Path=").append(path);
    }
    String domain = cookie.domain();
    if (domain != null && !domain.isEmpty()) {
      sb.append("; Domain=").append(domain);
    }
    if (cookie.secure()) {
      sb.append("; Secure");
    }
    if (cookie.httpOnly()) {
      sb.append("; HttpOnly");
    }
    SameSite sameSite = cookie.sameSite();
    if (sameSite != null) {
      sb.append("; SameSite=").append(sameSite.headerValue());
    }
    return sb.toString();
  }

  /// Parses a `Set-Cookie` header value back into a [Cookie], or returns null if malformed.
  public static @Nullable Cookie parseSetCookie(String header) {
    int firstSemi = header.indexOf(';');
    String pair = firstSemi < 0 ? header : header.substring(0, firstSemi);
    int eq = pair.indexOf('=');
    if (eq <= 0) {
      return null;
    }
    String name = pair.substring(0, eq).strip();
    String value = pair.substring(eq + 1).strip();
    if (name.isEmpty()) {
      return null;
    }
    Duration maxAge = null;
    Instant expires = null;
    String path = null;
    String domain = null;
    boolean secure = false;
    boolean httpOnly = false;
    SameSite sameSite = null;
    if (firstSemi >= 0) {
      int pos = firstSemi + 1;
      int len = header.length();
      while (pos < len) {
        int semi = header.indexOf(';', pos);
        int end = semi < 0 ? len : semi;
        String part = header.substring(pos, end).strip();
        pos = end + 1;
        if (part.isEmpty()) {
          continue;
        }
        int attrEq = part.indexOf('=');
        String attrName = (attrEq < 0 ? part : part.substring(0, attrEq)).strip()
            .toLowerCase(Locale.ROOT);
        String attrVal = attrEq < 0 ? "" : part.substring(attrEq + 1).strip();
        switch (attrName) {
          case "max-age" -> {
            try {
              maxAge = Duration.ofSeconds(Long.parseLong(attrVal));
            } catch (NumberFormatException ignored) {
              // ignore malformed Max-Age
            }
          }
          case "expires" -> {
            try {
              expires = ZonedDateTime.parse(attrVal, DateTimeFormatter.RFC_1123_DATE_TIME)
                  .toInstant();
            } catch (DateTimeParseException ignored) {
              // ignore malformed Expires
            }
          }
          case "path" -> path = attrVal;
          case "domain" -> domain = attrVal;
          case "secure" -> secure = true;
          case "httponly" -> httpOnly = true;
          case "samesite" -> {
            sameSite = switch (attrVal.toLowerCase(Locale.ROOT)) {
              case "lax" -> SameSite.LAX;
              case "strict" -> SameSite.STRICT;
              case "none" -> SameSite.NONE;
              default -> sameSite;
            };
          }
          default -> {}
        }
      }
    }
    return new Cookie(name, value, maxAge, expires, path, domain, secure, httpOnly, sameSite);
  }
}
