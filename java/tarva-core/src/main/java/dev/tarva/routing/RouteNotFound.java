package dev.tarva.routing;

import dev.tarva.ValueBased;

/// No route has this path.
@ValueBased
public record RouteNotFound() implements RouteMatch {

  static final RouteNotFound INSTANCE = new RouteNotFound();
}
