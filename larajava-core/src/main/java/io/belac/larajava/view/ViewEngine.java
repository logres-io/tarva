package io.belac.larajava.view;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Pluggable template engine backend (for example `JteViewEngine` in `larajava-views`).
public interface ViewEngine {

  /// Whether this engine can resolve and render `name` (dot-notation, optional `namespace::`
  /// prefix, optional `#fragment` suffix).
  boolean exists(String name);

  /// Renders `name` with `params` and returns the rendered HTML string.
  String render(String name, Map<String, @Nullable Object> params);
}
