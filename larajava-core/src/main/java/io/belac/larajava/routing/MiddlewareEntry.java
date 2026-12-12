package io.belac.larajava.routing;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Middleware;
import org.jspecify.annotations.Nullable;

/// A middleware a route asks for: by alias or group name, resolved when routes compile, or as
/// an instance.
@ValueBased
record MiddlewareEntry(@Nullable String name, @Nullable Middleware instance) {

  static MiddlewareEntry named(String name) {
    return new MiddlewareEntry(name, null);
  }

  static MiddlewareEntry of(Middleware instance) {
    return new MiddlewareEntry(null, instance);
  }

  /// How `route:list` shows it.
  String describe() {
    if (name != null) {
      return name;
    }
    String simple = instance == null ? "" : instance.getClass().getSimpleName();
    return simple.isEmpty() || simple.contains("$$Lambda") ? "closure" : simple;
  }
}
