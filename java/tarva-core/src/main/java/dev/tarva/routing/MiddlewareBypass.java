package dev.tarva.routing;

import dev.tarva.ValueBased;
import dev.tarva.http.Middleware;
import java.util.LinkedHashSet;
import java.util.Set;

/// Scoped per-request middleware bypass rules bound by `TestClient.withoutMiddleware(...)`.
@ValueBased
public record MiddlewareBypass(
    boolean bypassAll,
    Set<Class<?>> excludedClasses,
    Set<String> excludedAliases) {

  /// Bound on the request thread when `TestClient.withoutMiddleware(...)` is active.
  public static final ScopedValue<MiddlewareBypass> CURRENT = ScopedValue.newInstance();

  /// Empty bypass configuration (all middleware runs normally).
  public static final MiddlewareBypass NONE = new MiddlewareBypass(false, Set.of(), Set.of());

  /// Bypass configuration skipping all global and route middleware.
  public static final MiddlewareBypass ALL = new MiddlewareBypass(true, Set.of(), Set.of());

  public MiddlewareBypass {
    excludedClasses = Set.copyOf(excludedClasses);
    excludedAliases = Set.copyOf(excludedAliases);
  }

  /// Whether no middleware bypasses are configured.
  public boolean isEmpty() {
    return !bypassAll && excludedClasses.isEmpty() && excludedAliases.isEmpty();
  }

  /// Returns a new [MiddlewareBypass] adding `classes` to the excluded set.
  public MiddlewareBypass withExcludedClasses(Class<?>... classes) {
    if (bypassAll || classes.length == 0) {
      return this;
    }
    Set<Class<?>> next = new LinkedHashSet<>(excludedClasses);
    for (Class<?> c : classes) {
      next.add(c);
    }
    return new MiddlewareBypass(false, next, excludedAliases);
  }

  /// Returns a new [MiddlewareBypass] adding `aliases` to the excluded set.
  public MiddlewareBypass withExcludedAliases(String... aliases) {
    if (bypassAll || aliases.length == 0) {
      return this;
    }
    Set<String> next = new LinkedHashSet<>(excludedAliases);
    for (String alias : aliases) {
      next.add(alias);
    }
    return new MiddlewareBypass(false, excludedClasses, next);
  }

  /// Whether `middleware` (resolved through `aliases`) should be skipped on this request.
  public boolean matches(Middleware middleware, Set<String> aliases) {
    if (bypassAll) {
      return true;
    }
    for (Class<?> type : excludedClasses) {
      if (type.isInstance(middleware)) {
        return true;
      }
    }
    for (String alias : aliases) {
      if (excludedAliases.contains(alias)) {
        return true;
      }
      int colon = alias.indexOf(':');
      if (colon > 0 && excludedAliases.contains(alias.substring(0, colon))) {
        return true;
      }
    }
    return false;
  }
}
