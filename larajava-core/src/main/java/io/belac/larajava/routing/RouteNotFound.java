package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;

/// No route has this path.
@ValueBased
public record RouteNotFound() implements RouteMatch {

  static final RouteNotFound INSTANCE = new RouteNotFound();
}
