package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Handler;

/// A route ready to serve: its pattern, and its middleware and handler composed into one chain.
@ValueBased
record CompiledRoute(Route route, PathPattern pattern, Handler pipeline) {}
