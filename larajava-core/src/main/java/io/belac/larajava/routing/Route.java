package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Method;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A registered route, as `route:list` shows it.
@ValueBased
public record Route(
    List<Method> methods, String uri, @Nullable String name, List<String> middleware) {

  public Route {
    methods = List.copyOf(methods);
    middleware = List.copyOf(middleware);
  }
}
