package dev.seroni.http;

import dev.seroni.ValueBased;
import java.util.List;

/// Configuration for [HandleCors] middleware.
@ValueBased
public record CorsConfig(
    List<String> allowedOrigins,
    List<String> allowedMethods,
    List<String> allowedHeaders,
    List<String> exposedHeaders,
    boolean supportsCredentials,
    long maxAgeSeconds) {

  public CorsConfig {
    allowedOrigins = List.copyOf(allowedOrigins);
    allowedMethods = List.copyOf(allowedMethods);
    allowedHeaders = List.copyOf(allowedHeaders);
    exposedHeaders = List.copyOf(exposedHeaders);
  }

  public static CorsConfig permissive() {
    return new CorsConfig(
        List.of("*"),
        List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"),
        List.of("*"),
        List.of(),
        false,
        86400L);
  }

  public static CorsConfig forOrigins(String... origins) {
    return new CorsConfig(
        List.of(origins),
        List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"),
        List.of("Authorization", "Content-Type", "Accept", "X-Requested-With", "X-CSRF-TOKEN", "X-XSRF-TOKEN"),
        List.of(),
        true,
        3600L);
  }
}
