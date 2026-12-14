package dev.seroni.http;

import java.util.Locale;

/// CORS middleware matching Laravel's `HandleCors`: answers `OPTIONS` preflight requests and
/// attaches `Access-Control-*` headers and `Vary: Origin` on matching origins.
public final class HandleCors implements Middleware {

  private final CorsConfig config;

  public HandleCors(CorsConfig config) {
    this.config = config;
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String origin = request.header("Origin");
    if (origin == null || origin.isBlank() || !originAllowed(origin)) {
      return next.handle(request);
    }

    if (request.method() == Method.OPTIONS
        && request.header("Access-Control-Request-Method") != null) {
      Response preflight = applyOriginHeaders(Response.noContent(), origin)
          .withHeader("Access-Control-Allow-Methods", String.join(", ", config.allowedMethods()));
      String allowHeaders = config.allowedHeaders().contains("*")
          ? (request.header("Access-Control-Request-Headers") != null
              ? request.header("Access-Control-Request-Headers")
              : "*")
          : String.join(", ", config.allowedHeaders());
      preflight = preflight.withHeader("Access-Control-Allow-Headers", allowHeaders);
      if (config.maxAgeSeconds() > 0) {
        preflight = preflight.withHeader("Access-Control-Max-Age", Long.toString(config.maxAgeSeconds()));
      }
      return preflight;
    }

    Response response = next.handle(request);
    response = applyOriginHeaders(response, origin);
    if (!config.exposedHeaders().isEmpty()) {
      response = response.withHeader(
          "Access-Control-Expose-Headers", String.join(", ", config.exposedHeaders()));
    }
    return response;
  }

  private Response applyOriginHeaders(Response response, String origin) {
    String allowOrigin = (!config.supportsCredentials() && config.allowedOrigins().contains("*"))
        ? "*"
        : origin;
    Response out = response.withHeader("Access-Control-Allow-Origin", allowOrigin);
    if (config.supportsCredentials()) {
      out = out.withHeader("Access-Control-Allow-Credentials", "true");
    }
    String existingVary = out.header("Vary");
    if (existingVary == null || existingVary.isBlank()) {
      out = out.withHeader("Vary", "Origin");
    } else if (!existingVary.toLowerCase(Locale.ROOT).contains("origin")) {
      out = out.withHeader("Vary", existingVary + ", Origin");
    }
    return out;
  }

  private boolean originAllowed(String origin) {
    for (String pattern : config.allowedOrigins()) {
      if ("*".equals(pattern) || pattern.equalsIgnoreCase(origin)) {
        return true;
      }
      if (pattern.startsWith("*.") && origin.toLowerCase(Locale.ROOT).endsWith(pattern.substring(1).toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }
}
