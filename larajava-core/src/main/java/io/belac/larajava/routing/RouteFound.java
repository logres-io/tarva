package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.PathParams;

/// A route matched. `handler` is the route's middleware and handler as one chain.
@ValueBased
public record RouteFound(Route route, Handler handler, PathParams params) implements RouteMatch {}
