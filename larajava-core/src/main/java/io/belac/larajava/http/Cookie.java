package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// An outgoing HTTP cookie (`Set-Cookie`), immutable.
///
/// Defaults match Laravel's safe settings: `Path=/`, `HttpOnly`, `SameSite=Lax`.
@ValueBased
public record Cookie(
    String name,
    String value,
    @Nullable Duration maxAge,
    @Nullable Instant expires,
    @Nullable String path,
    @Nullable String domain,
    boolean secure,
    boolean httpOnly,
    @Nullable SameSite sameSite) {

  private static final Duration FOREVER = Duration.ofDays(400);

  public Cookie {
    if (name.isEmpty()) {
      throw new IllegalArgumentException("cookie name must not be empty");
    }
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (c <= 0x20 || c >= 0x7f || c == ';' || c == '=' || c == ',') {
        throw new IllegalArgumentException("invalid character in cookie name: '" + name + "'");
      }
    }
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '\r' || c == '\n' || c == ';') {
        throw new IllegalArgumentException("invalid character in cookie value for '" + name + "'");
      }
    }
  }

  /// A cookie kept for `lifetime`. Passing `Duration.ZERO` creates a browser-session cookie.
  public static Cookie of(String name, String value, Duration lifetime) {
    Duration age = lifetime.isZero() ? null : lifetime;
    return new Cookie(name, value, age, null, "/", null, false, true, SameSite.LAX);
  }

  /// A cookie kept until the visitor closes their browser.
  public static Cookie session(String name, String value) {
    return new Cookie(name, value, null, null, "/", null, false, true, SameSite.LAX);
  }

  /// A cookie kept for 400 days, the longest lifetime browsers allow.
  public static Cookie forever(String name, String value) {
    return new Cookie(name, value, FOREVER, null, "/", null, false, true, SameSite.LAX);
  }

  /// An expired cookie that instructs the browser to delete `name`.
  public static Cookie forget(String name) {
    return new Cookie(name, "", Duration.ZERO, Instant.EPOCH, "/", null, false, true, SameSite.LAX);
  }

  public Cookie withValue(String newValue) {
    return new Cookie(name, newValue, maxAge, expires, path, domain, secure, httpOnly, sameSite);
  }

  public Cookie withMaxAge(@Nullable Duration newMaxAge) {
    return new Cookie(name, value, newMaxAge, expires, path, domain, secure, httpOnly, sameSite);
  }

  public Cookie withExpires(@Nullable Instant newExpires) {
    return new Cookie(name, value, maxAge, newExpires, path, domain, secure, httpOnly, sameSite);
  }

  public Cookie withPath(@Nullable String newPath) {
    return new Cookie(name, value, maxAge, expires, newPath, domain, secure, httpOnly, sameSite);
  }

  public Cookie withDomain(@Nullable String newDomain) {
    return new Cookie(name, value, maxAge, expires, path, newDomain, secure, httpOnly, sameSite);
  }

  public Cookie withSecure(boolean isSecure) {
    return new Cookie(name, value, maxAge, expires, path, domain, isSecure, httpOnly, sameSite);
  }

  public Cookie withHttpOnly(boolean isHttpOnly) {
    return new Cookie(name, value, maxAge, expires, path, domain, secure, isHttpOnly, sameSite);
  }

  public Cookie withSameSite(@Nullable SameSite newSameSite) {
    return new Cookie(name, value, maxAge, expires, path, domain, secure, httpOnly, newSameSite);
  }

  /// Whether this cookie instructs the browser to expire / delete it immediately.
  public boolean isExpired() {
    if (maxAge != null && (maxAge.isZero() || maxAge.isNegative())) {
      return true;
    }
    return expires != null && !expires.isAfter(Instant.EPOCH);
  }

  /// Whether two cookies identify the same browser slot: equal name, path and domain.
  public boolean sameIdentity(Cookie other) {
    return name.equals(other.name)
        && Objects.equals(path, other.path)
        && Objects.equals(domain, other.domain);
  }

  /// Formats this cookie as an HTTP `Set-Cookie` header value.
  public String toSetCookieHeader() {
    return CookieCodec.formatSetCookie(this);
  }
}
