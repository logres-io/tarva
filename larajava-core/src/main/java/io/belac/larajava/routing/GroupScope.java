package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import java.util.ArrayList;
import java.util.List;

/// What a route group adds to the routes inside it.
@ValueBased
record GroupScope(String prefix, String namePrefix, List<MiddlewareEntry> middleware) {

  static final GroupScope ROOT = new GroupScope("", "", List.of());

  GroupScope {
    middleware = List.copyOf(middleware);
  }

  /// This scope with an inner group's settings added after it.
  GroupScope nest(GroupScope inner) {
    List<MiddlewareEntry> all = new ArrayList<>(middleware);
    all.addAll(inner.middleware);
    return new GroupScope(
        PathPattern.join(prefix, inner.prefix), namePrefix + inner.namePrefix, all);
  }
}
