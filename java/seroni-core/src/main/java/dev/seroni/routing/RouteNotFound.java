package dev.seroni.routing;

import dev.seroni.ValueBased;

/// No route has this path.
@ValueBased
public record RouteNotFound() implements RouteMatch {

  static final RouteNotFound INSTANCE = new RouteNotFound();
}
