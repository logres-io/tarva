package dev.seroni.routing;

import dev.seroni.ValueBased;
import dev.seroni.http.Method;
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
