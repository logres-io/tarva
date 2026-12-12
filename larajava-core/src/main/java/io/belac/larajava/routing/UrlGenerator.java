package io.belac.larajava.routing;

import io.belac.larajava.http.UrlCodec;
import java.util.LinkedHashMap;
import java.util.Map;

/// Builds paths from route names, so renaming a path never breaks a link:
///
/// ```java
/// urls.route("posts.show", "post", 42);              // /posts/42
/// urls.route("posts.index", "page", 2);              // /posts?page=2
/// ```
///
/// Values that are not route parameters go into the query string.
public final class UrlGenerator {

  private final Map<String, CompiledRoute> named;

  UrlGenerator(Map<String, CompiledRoute> named) {
    this.named = named;
  }

  public boolean has(String name) {
    return named.containsKey(name);
  }

  /// The path for a named route, from alternating parameter names and values.
  public String route(String name, Object... namesAndValues) {
    if (namesAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("route parameters come in name, value pairs");
    }
    Map<String, Object> params = new LinkedHashMap<>();
    for (int i = 0; i < namesAndValues.length; i += 2) {
      params.put(String.valueOf(namesAndValues[i]), namesAndValues[i + 1]);
    }
    return route(name, params);
  }

  /// The path for a named route.
  public String route(String name, Map<String, ?> params) {
    CompiledRoute c = named.get(name);
    if (c == null) {
      throw new IllegalArgumentException("no route is named '" + name + "'");
    }
    Map<String, String> pathValues = new LinkedHashMap<>();
    StringBuilder query = new StringBuilder();
    for (Map.Entry<String, ?> e : params.entrySet()) {
      String value = String.valueOf(e.getValue());
      if (c.pattern().paramNames().contains(e.getKey())) {
        pathValues.put(e.getKey(), value);
      } else {
        query.append(query.isEmpty() ? '?' : '&')
            .append(UrlCodec.encodeQuery(e.getKey()))
            .append('=')
            .append(UrlCodec.encodeQuery(value));
      }
    }
    return c.pattern().expand(pathValues, name) + query;
  }
}
