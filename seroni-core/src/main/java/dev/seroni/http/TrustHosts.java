package dev.seroni.http;

import java.util.List;
import java.util.Locale;

/// Validates the incoming `Host` header against configured hostnames or wildcard patterns
/// (e.g. `example.com`, `*.example.com`), rejecting untrusted hosts with `400 Bad Request`.
public final class TrustHosts implements Middleware {

  private final List<String> patterns;

  private TrustHosts(List<String> patterns) {
    this.patterns = List.copyOf(patterns);
  }

  public static TrustHosts of(String... patterns) {
    return new TrustHosts(List.of(patterns));
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String rawHost = TrustProxies.host(request);
    if (rawHost == null || rawHost.isBlank()) {
      throw HttpException.badRequest("Missing Host header.");
    }
    String host = stripPort(rawHost).toLowerCase(Locale.ROOT);
    for (String pattern : patterns) {
      String p = pattern.toLowerCase(Locale.ROOT);
      if (p.equals(host)) {
        return next.handle(request);
      }
      if (p.startsWith("*.")) {
        String suffix = p.substring(1); // ".example.com"
        if (host.endsWith(suffix) && host.length() > suffix.length()) {
          return next.handle(request);
        }
      }
    }
    throw HttpException.badRequest("Untrusted Host header.");
  }

  private static String stripPort(String host) {
    if (host.startsWith("[")) {
      int end = host.indexOf(']');
      return end > 0 ? host.substring(0, end + 1) : host;
    }
    int colon = host.lastIndexOf(':');
    return colon > 0 ? host.substring(0, colon) : host;
  }
}
