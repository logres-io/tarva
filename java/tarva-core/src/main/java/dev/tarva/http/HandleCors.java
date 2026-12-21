package dev.tarva.http;

import dev.tarva.config.Config;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/// CORS middleware matching Laravel's `HandleCors`: scopes by configured paths, matches exact,
/// glob, and regex origin patterns, answers `OPTIONS` preflight requests, and attaches
/// `Access-Control-*` headers and `Vary: Origin` on matching origins.
public final class HandleCors implements Middleware {

  private static final String DEFAULT_ALLOW_METHODS =
      "GET, POST, PUT, PATCH, DELETE, OPTIONS, HEAD";

  private final CorsConfig config;
  private final List<Pattern> pathPatterns;
  private final List<Pattern> originPatterns;
  private final boolean matchAllPaths;
  private final boolean wildcardOrigin;

  public HandleCors(CorsConfig config) {
    this.config = config;
    this.matchAllPaths =
        config.paths().isEmpty()
            || config.paths().stream().anyMatch(p -> "*".equals(p.strip()));
    List<Pattern> compiledPaths = new ArrayList<>(config.paths().size());
    if (!this.matchAllPaths) {
      for (String path : config.paths()) {
        compiledPaths.add(compileGlob(path));
      }
    }
    this.pathPatterns = List.copyOf(compiledPaths);

    List<Pattern> compiledOrigins =
        new ArrayList<>(config.allowedOrigins().size() + config.allowedOriginPatterns().size());
    for (String origin : config.allowedOrigins()) {
      compiledOrigins.add(compileOriginPattern(origin));
    }
    for (String pattern : config.allowedOriginPatterns()) {
      compiledOrigins.add(compileOriginPattern(pattern));
    }
    this.originPatterns = List.copyOf(compiledOrigins);
    this.wildcardOrigin =
        config.allowedOrigins().stream().anyMatch(p -> "*".equals(p.strip()))
            || config.allowedOriginPatterns().stream().anyMatch(p -> "*".equals(p.strip()));
  }

  /// Creates middleware configured from [Config] via [CorsConfig#fromConfig(Config)].
  public static HandleCors fromConfig(Config config) {
    return new HandleCors(CorsConfig.fromConfig(config));
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String origin = request.header("Origin");
    if (origin == null
        || origin.isBlank()
        || !pathMatches(request.path())
        || !originAllowed(origin)) {
      return next.handle(request);
    }

    if (request.method() == Method.OPTIONS
        && request.header("Access-Control-Request-Method") != null) {
      String allowMethods = config.allowedMethods().contains("*")
          ? DEFAULT_ALLOW_METHODS
          : String.join(", ", config.allowedMethods());
      Response preflight = applyOriginHeaders(Response.noContent(), origin)
          .withHeader("Access-Control-Allow-Methods", allowMethods);
      String reqHeaders = request.header("Access-Control-Request-Headers");
      String allowHeaders = config.allowedHeaders().contains("*")
          ? ((reqHeaders != null && !reqHeaders.isBlank()) ? reqHeaders : "*")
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
    String allowOrigin = (!config.supportsCredentials() && wildcardOrigin)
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

  private boolean pathMatches(String rawPath) {
    if (matchAllPaths) {
      return true;
    }
    String normalized = rawPath == null ? "" : rawPath.strip();
    while (normalized.startsWith("/")) {
      normalized = normalized.substring(1);
    }
    for (Pattern pattern : pathPatterns) {
      if (pattern.matcher(normalized).matches()) {
        return true;
      }
    }
    return false;
  }

  private boolean originAllowed(String origin) {
    String candidate = origin.strip();
    for (Pattern pattern : originPatterns) {
      if (pattern.matcher(candidate).matches()) {
        return true;
      }
    }
    return false;
  }

  private static Pattern compileOriginPattern(String raw) {
    String s = raw.strip();
    if ("*".equals(s)) {
      return Pattern.compile(".*");
    }
    if (s.startsWith("^")) {
      return Pattern.compile(s, Pattern.CASE_INSENSITIVE);
    }
    if (s.length() >= 2
        && ((s.startsWith("/") && s.endsWith("/")) || (s.startsWith("#") && s.endsWith("#")))) {
      return Pattern.compile(s.substring(1, s.length() - 1), Pattern.CASE_INSENSITIVE);
    }
    return compileGlob(s);
  }

  private static Pattern compileGlob(String raw) {
    String s = raw.strip();
    while (s.startsWith("/")) {
      s = s.substring(1);
    }
    StringBuilder regex = new StringBuilder("^");
    int start = 0;
    while (true) {
      int star = s.indexOf('*', start);
      if (star < 0) {
        if (start < s.length()) {
          regex.append(Pattern.quote(s.substring(start)));
        }
        break;
      }
      if (star > start) {
        regex.append(Pattern.quote(s.substring(start, star)));
      }
      regex.append(".*");
      start = star + 1;
    }
    regex.append("$");
    return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE);
  }
}
