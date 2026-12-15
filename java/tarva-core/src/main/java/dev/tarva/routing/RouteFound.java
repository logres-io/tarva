package dev.tarva.routing;

import dev.tarva.ValueBased;
import dev.tarva.http.Handler;
import dev.tarva.http.PathParams;

/// A route matched. `handler` is the route's middleware and handler as one chain.
@ValueBased
public record RouteFound(Route route, Handler handler, PathParams params) implements RouteMatch {}
