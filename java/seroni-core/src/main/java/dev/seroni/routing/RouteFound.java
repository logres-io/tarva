package dev.seroni.routing;

import dev.seroni.ValueBased;
import dev.seroni.http.Handler;
import dev.seroni.http.PathParams;

/// A route matched. `handler` is the route's middleware and handler as one chain.
@ValueBased
public record RouteFound(Route route, Handler handler, PathParams params) implements RouteMatch {}
