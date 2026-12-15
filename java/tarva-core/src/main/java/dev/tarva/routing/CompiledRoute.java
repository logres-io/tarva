package dev.tarva.routing;

import dev.tarva.ValueBased;
import dev.tarva.http.Handler;

/// A route ready to serve: its pattern, and its middleware and handler composed into one chain.
@ValueBased
record CompiledRoute(Route route, PathPattern pattern, Handler pipeline) {}
