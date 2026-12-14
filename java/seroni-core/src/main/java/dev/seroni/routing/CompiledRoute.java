package dev.seroni.routing;

import dev.seroni.ValueBased;
import dev.seroni.http.Handler;

/// A route ready to serve: its pattern, and its middleware and handler composed into one chain.
@ValueBased
record CompiledRoute(Route route, PathPattern pattern, Handler pipeline) {}
