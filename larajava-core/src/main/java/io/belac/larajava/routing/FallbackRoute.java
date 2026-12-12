package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Handler;

/// A fallback for the unmatched paths under a prefix, with its middleware composed.
@ValueBased
record FallbackRoute(String prefix, Handler pipeline) {

  /// Whether the fallback answers for a path. The fallback at the root leaves `/api` alone:
  /// an unknown API path gets a JSON `404` without the web middleware, unless a fallback is
  /// declared under `/api` itself.
  boolean covers(String normalizedPath) {
    if (prefix.equals("/")) {
      return !normalizedPath.equals("/api") && !normalizedPath.startsWith("/api/");
    }
    return normalizedPath.equals(prefix)
        || (normalizedPath.startsWith(prefix) && normalizedPath.charAt(prefix.length()) == '/');
  }
}
