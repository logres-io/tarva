package io.belac.larajava.routing;

import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.Request;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/// Absolute and cryptographically signed URL generation, matching Laravel Go's `urls` package.
public final class Urls {

  private Urls() {}

  /// Absolute URL for a path (returns `path` unchanged if it already has an `http://` or
  /// `https://` scheme).
  public static String to(String path) {
    if (path.startsWith("http://") || path.startsWith("https://")) {
      return path;
    }
    String base = baseUrl();
    if (path.isEmpty() || path.equals("/")) {
      return base;
    }
    return path.startsWith("/") ? base + path : base + "/" + path;
  }

  /// Absolute URL for a named route.
  public static String route(String name, Object... namesAndValues) {
    return to(Current.urls().route(name, namesAndValues));
  }

  /// Absolute URL for a named route.
  public static String route(String name, Map<String, ?> params) {
    return to(Current.urls().route(name, params));
  }

  /// Absolute signed URL for a named route (signed with `APP_KEY`).
  public static String signedRoute(String name, Object... namesAndValues) {
    return signedRoute(name, toMap(namesAndValues));
  }

  /// Absolute signed URL for a named route.
  public static String signedRoute(String name, Map<String, ?> params) {
    rejectReserved(params);
    String unsigned = route(name, params);
    return appendSignature(unsigned);
  }

  /// Absolute signed URL that expires after `lifetime` from the application's clock.
  public static String temporarySignedRoute(
      String name, Duration lifetime, Object... namesAndValues) {
    return temporarySignedRouteUntil(
        name, Current.app().clock().instant().plus(lifetime), toMap(namesAndValues));
  }

  /// Absolute signed URL that expires at `expiresAt`.
  public static String temporarySignedRouteUntil(
      String name, Instant expiresAt, Object... namesAndValues) {
    return temporarySignedRouteUntil(name, expiresAt, toMap(namesAndValues));
  }

  /// Absolute signed URL that expires at `expiresAt`.
  public static String temporarySignedRouteUntil(
      String name, Instant expiresAt, Map<String, ?> params) {
    rejectReserved(params);
    Map<String, Object> withExpires = new LinkedHashMap<>(params);
    withExpires.put("expires", expiresAt.getEpochSecond());
    String unsigned = route(name, withExpires);
    return appendSignature(unsigned);
  }

  /// Verifies that `request` carries a valid, non-expired HMAC signature produced by `APP_KEY`
  /// (or `APP_PREVIOUS_KEYS`).
  public static boolean hasValidSignature(Request request) {
    if (!Encrypter.KEY.isBound()) {
      return false;
    }
    String rawQuery = request.rawQuery();
    if (rawQuery == null || rawQuery.isEmpty()) {
      return false;
    }
    String signature = null;
    String expiresRaw = null;
    StringBuilder kept = new StringBuilder(rawQuery.length());
    for (String pair : rawQuery.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String key = eq < 0 ? pair : pair.substring(0, eq);
      String val = eq < 0 ? "" : pair.substring(eq + 1);
      if ("signature".equals(key)) {
        signature = URLDecoder.decode(val, StandardCharsets.UTF_8);
        continue;
      }
      if ("expires".equals(key)) {
        expiresRaw = URLDecoder.decode(val, StandardCharsets.UTF_8);
      }
      if (!kept.isEmpty()) {
        kept.append('&');
      }
      kept.append(pair);
    }
    if (signature == null || signature.isEmpty()) {
      return false;
    }
    if (expiresRaw != null) {
      long epochSeconds;
      try {
        epochSeconds = Long.parseLong(expiresRaw);
      } catch (NumberFormatException e) {
        return false;
      }
      if (Instant.ofEpochSecond(epochSeconds).isBefore(Current.app().clock().instant())) {
        return false;
      }
    }
    String pathAndQuery = kept.isEmpty() ? request.path() : request.path() + "?" + kept;
    String fullUnsigned = baseUrlFor(request) + pathAndQuery;
    return Encrypter.KEY.get().verifyHmacHex(fullUnsigned, signature);
  }

  /// The full URL of `request` (`scheme://host/path?query`).
  public static String fullUrl(Request request) {
    String pathAndQuery = request.rawQuery() == null
        ? request.path()
        : request.path() + "?" + request.rawQuery();
    return baseUrlFor(request) + pathAndQuery;
  }

  private static String appendSignature(String unsigned) {
    String sig = Encrypter.KEY.get().hmacHex(unsigned);
    char sep = unsigned.indexOf('?') >= 0 ? '&' : '?';
    return unsigned + sep + "signature=" + sig;
  }

  private static String baseUrl() {
    if (Current.inRequest()) {
      return baseUrlFor(Current.request());
    }
    return configuredAppUrl();
  }

  private static String baseUrlFor(Request request) {
    String host = request.header("Host");
    if (host != null && !host.isBlank()) {
      String proto = request.header("X-Forwarded-Proto");
      String scheme = proto != null && "https".equalsIgnoreCase(proto.strip()) ? "https" : "http";
      return scheme + "://" + host.strip();
    }
    return configuredAppUrl();
  }

  private static String configuredAppUrl() {
    String url = Current.hasApp()
        ? Current.app().config().string("app.url", "http://localhost")
        : "http://localhost";
    while (url.endsWith("/")) {
      url = url.substring(0, url.length() - 1);
    }
    return url;
  }

  private static Map<String, Object> toMap(Object... namesAndValues) {
    if (namesAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("route parameters come in name, value pairs");
    }
    Map<String, Object> params = new LinkedHashMap<>();
    for (int i = 0; i < namesAndValues.length; i += 2) {
      params.put(String.valueOf(namesAndValues[i]), namesAndValues[i + 1]);
    }
    return params;
  }

  private static void rejectReserved(Map<String, ?> params) {
    for (String key : params.keySet()) {
      String lower = key.toLowerCase(Locale.ROOT);
      if ("signature".equals(lower) || "expires".equals(lower)) {
        throw new IllegalArgumentException(
            "'" + key + "' is reserved for signed URLs and cannot be used as a route parameter");
      }
    }
  }
}
