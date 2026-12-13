package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Typed reference to a named route (`RouteRef`), checking parameter counts when generating URLs
/// or signed URLs:
///
/// ```java
/// static final RouteRef POSTS_SHOW = RouteRef.of("posts.show", "post");
/// String url = POSTS_SHOW.url(post.id());
/// ```
@ValueBased
public record RouteRef(String name, List<String> parameters) {

  public RouteRef {
    if (name.isBlank()) {
      throw new IllegalArgumentException("route name must not be blank");
    }
    parameters = List.copyOf(parameters);
  }

  public static RouteRef of(String name, String... parameterNames) {
    return new RouteRef(name, List.of(parameterNames));
  }

  /// Generates the route's URL with positional parameter values matching [#parameters()].
  public String url(Object... values) {
    return Urls.route(name, bind(values));
  }

  /// Generates a permanently signed URL for this route.
  public String signedUrl(Object... values) {
    return Urls.signedRoute(name, bind(values));
  }

  /// Generates a temporary signed URL valid for `ttl`.
  public String temporarySignedUrl(Duration ttl, Object... values) {
    return Urls.temporarySignedRoute(name, ttl, bind(values));
  }

  private Map<String, Object> bind(Object[] values) {
    if (values.length != parameters.size()) {
      throw new IllegalArgumentException(
          "route '" + name + "' expects " + parameters.size() + " parameter(s) " + parameters
              + ", got " + values.length);
    }
    if (values.length == 0) {
      return Map.of();
    }
    Map<String, Object> map = new LinkedHashMap<>(values.length * 2);
    for (int i = 0; i < values.length; i++) {
      map.put(parameters.get(i), values[i]);
    }
    return map;
  }
}
