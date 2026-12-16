package dev.tarva.routing;

import dev.tarva.ValueBased;
import dev.tarva.http.Middleware;
import java.util.Set;

/// A resolved route middleware paired with the alias and group names that produced it.
@ValueBased
record ResolvedMiddleware(Middleware middleware, Set<String> names) {

  ResolvedMiddleware {
    names = Set.copyOf(names);
  }
}
