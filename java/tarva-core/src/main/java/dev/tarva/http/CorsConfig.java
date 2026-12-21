package dev.tarva.http;

import dev.tarva.ValueBased;
import dev.tarva.config.Config;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Configuration for [HandleCors] middleware.
///
/// Supports exact origins, glob patterns (e.g. `*.preview.tarva.dev`, `*localhost*`),
/// regex patterns (`^...$`, `/.../`, `#...#`), Laravel-style `paths` scoping (`api/*`,
/// `sanctum/csrf-cookie`), and environment loading via [#fromConfig(Config)].
@ValueBased
public record CorsConfig(
    List<String> allowedOrigins,
    List<String> allowedOriginPatterns,
    List<String> paths,
    List<String> allowedMethods,
    List<String> allowedHeaders,
    List<String> exposedHeaders,
    boolean supportsCredentials,
    long maxAgeSeconds) {

  private static final List<String> DEFAULT_METHODS =
      List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD");
  private static final List<String> DEFAULT_ALL_PATHS = List.of("*");

  public CorsConfig {
    allowedOrigins = List.copyOf(allowedOrigins);
    allowedOriginPatterns = List.copyOf(allowedOriginPatterns);
    paths = List.copyOf(paths);
    allowedMethods = List.copyOf(allowedMethods);
    allowedHeaders = List.copyOf(allowedHeaders);
    exposedHeaders = List.copyOf(exposedHeaders);
    maxAgeSeconds = Math.max(0L, maxAgeSeconds);
  }

  /// Backwards-compatible constructor matching all paths with no separate regex/glob pattern list.
  public CorsConfig(
      List<String> allowedOrigins,
      List<String> allowedMethods,
      List<String> allowedHeaders,
      List<String> exposedHeaders,
      boolean supportsCredentials,
      long maxAgeSeconds) {
    this(
        allowedOrigins,
        List.of(),
        DEFAULT_ALL_PATHS,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public static CorsConfig permissive() {
    return new CorsConfig(
        List.of("*"),
        List.of(),
        DEFAULT_ALL_PATHS,
        DEFAULT_METHODS,
        List.of("*"),
        List.of(),
        false,
        86400L);
  }

  public static CorsConfig forOrigins(String... origins) {
    return new CorsConfig(
        List.of(origins),
        List.of(),
        DEFAULT_ALL_PATHS,
        DEFAULT_METHODS,
        List.of(
            "Authorization",
            "Content-Type",
            "Accept",
            "X-Requested-With",
            "X-CSRF-TOKEN",
            "X-XSRF-TOKEN"),
        List.of(),
        true,
        3600L);
  }

  /// Loads CORS settings from [Config]:
  /// - `CORS_ALLOWED_ORIGINS` (`cors.allowed-origins`) — CSV exact/glob origins
  /// - `CORS_ALLOWED_PATTERNS` (`cors.allowed-patterns`) and
  ///   `CORS_ALLOWED_ORIGIN_PATTERNS` (`cors.allowed-origin-patterns`) — CSV globs or regexes
  /// - `CORS_PATHS` (`cors.paths`) — CSV path globs (default `"*"`)
  /// - `CORS_ALLOWED_METHODS` (`cors.allowed-methods`) — CSV methods (default standard HTTP methods)
  /// - `CORS_ALLOWED_HEADERS` (`cors.allowed-headers`) — CSV headers (default `"*"`)
  /// - `CORS_EXPOSED_HEADERS` (`cors.exposed-headers`) — CSV headers (default empty)
  /// - `CORS_SUPPORTS_CREDENTIALS` (`cors.supports-credentials`) — default `false`
  /// - `CORS_MAX_AGE` (`cors.max-age`) — seconds (default `0`)
  public static CorsConfig fromConfig(Config config) {
    List<String> origins = parseCsv(config.raw("cors.allowed-origins"));
    List<String> patterns = new ArrayList<>();
    patterns.addAll(parseCsv(config.raw("cors.allowed-patterns")));
    patterns.addAll(parseCsv(config.raw("cors.allowed-origin-patterns")));

    List<String> paths = parseCsv(config.raw("cors.paths"));
    if (paths.isEmpty()) {
      paths = DEFAULT_ALL_PATHS;
    }
    List<String> methods = parseCsv(config.raw("cors.allowed-methods"));
    if (methods.isEmpty()) {
      methods = DEFAULT_METHODS;
    }
    List<String> headers = parseCsv(config.raw("cors.allowed-headers"));
    if (headers.isEmpty()) {
      headers = List.of("*");
    }
    List<String> exposed = parseCsv(config.raw("cors.exposed-headers"));
    boolean supportsCredentials = config.bool("cors.supports-credentials", false);
    long maxAgeSeconds = parseLong(config.raw("cors.max-age"), 0L);

    return new CorsConfig(
        origins, patterns, paths, methods, headers, exposed, supportsCredentials, maxAgeSeconds);
  }

  public CorsConfig withAllowedOrigins(List<String> allowedOrigins) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withAllowedOrigins(String... allowedOrigins) {
    return withAllowedOrigins(List.of(allowedOrigins));
  }

  public CorsConfig withAllowedOriginPatterns(List<String> allowedOriginPatterns) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withAllowedOriginPatterns(String... allowedOriginPatterns) {
    return withAllowedOriginPatterns(List.of(allowedOriginPatterns));
  }

  public CorsConfig withPaths(List<String> paths) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withPaths(String... paths) {
    return withPaths(List.of(paths));
  }

  public CorsConfig withAllowedMethods(List<String> allowedMethods) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withAllowedHeaders(List<String> allowedHeaders) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withExposedHeaders(List<String> exposedHeaders) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withSupportsCredentials(boolean supportsCredentials) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  public CorsConfig withMaxAgeSeconds(long maxAgeSeconds) {
    return new CorsConfig(
        allowedOrigins,
        allowedOriginPatterns,
        paths,
        allowedMethods,
        allowedHeaders,
        exposedHeaders,
        supportsCredentials,
        maxAgeSeconds);
  }

  private static List<String> parseCsv(@Nullable String value) {
    if (value == null || value.isBlank()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (String part : value.split(",")) {
      String trimmed = part.strip();
      if (!trimmed.isEmpty()) {
        out.add(trimmed);
      }
    }
    return out;
  }

  private static long parseLong(@Nullable String value, long fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    try {
      return Long.parseLong(value.strip());
    } catch (NumberFormatException ignored) {
      return fallback;
    }
  }
}
