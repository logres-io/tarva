package dev.tarva.database.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// Per-[dev.tarva.database.Database] registry of named global query scopes applied automatically
/// to [ModelQuery] instances for each registered model class.
///
/// Lookup checks `scopes.isEmpty()` first so models without global scopes allocate nothing on the
/// hot path.
public final class GlobalScopes {

  private final ConcurrentHashMap<Class<?>, Map<String, UnaryOperator<ModelQuery<?>>>> scopes =
      new ConcurrentHashMap<>();

  public GlobalScopes() {}

  /// Registers or replaces the named global scope for `modelClass`.
  @SuppressWarnings("unchecked")
  public <T> void add(Class<T> modelClass, String name, UnaryOperator<ModelQuery<T>> scope) {
    Objects.requireNonNull(modelClass, "modelClass");
    Objects.requireNonNull(scope, "scope");
    if (name.isBlank()) {
      throw new IllegalArgumentException("global scope name must not be blank");
    }
    UnaryOperator<ModelQuery<?>> raw = (UnaryOperator<ModelQuery<?>>) (UnaryOperator<?>) scope;
    scopes.compute(
        modelClass,
        (k, existing) -> {
          Map<String, UnaryOperator<ModelQuery<?>>> next =
              existing == null ? new LinkedHashMap<>(4) : new LinkedHashMap<>(existing);
          next.put(name, raw);
          return Collections.unmodifiableMap(next);
        });
  }

  /// Removes the named global scope from `modelClass`. Returns `true` if a scope was removed.
  public boolean remove(Class<?> modelClass, String name) {
    if (scopes.isEmpty()) {
      return false;
    }
    boolean[] removed = new boolean[1];
    scopes.computeIfPresent(
        modelClass,
        (k, existing) -> {
          if (!existing.containsKey(name)) {
            return existing;
          }
          removed[0] = true;
          if (existing.size() == 1) {
            return null;
          }
          Map<String, UnaryOperator<ModelQuery<?>>> next = new LinkedHashMap<>(existing);
          next.remove(name);
          return Collections.unmodifiableMap(next);
        });
    return removed[0];
  }

  /// Removes all registered global scopes for `modelClass`.
  public void clear(Class<?> modelClass) {
    scopes.remove(modelClass);
  }

  /// Removes all registered global scopes across all model classes.
  public void clearAll() {
    scopes.clear();
  }

  /// Whether at least one global scope is registered for `modelClass`.
  public boolean hasScopes(Class<?> modelClass) {
    if (scopes.isEmpty()) {
      return false;
    }
    Map<String, UnaryOperator<ModelQuery<?>>> map = scopes.get(modelClass);
    return map != null && !map.isEmpty();
  }

  /// Snapshot of registered global scopes for `modelClass` in registration order, or `null` when
  /// none are registered.
  @SuppressWarnings("unchecked")
  <T> @Nullable Map<String, UnaryOperator<ModelQuery<T>>> forType(Class<T> modelClass) {
    if (scopes.isEmpty()) {
      return null;
    }
    Map<String, UnaryOperator<ModelQuery<?>>> raw = scopes.get(modelClass);
    if (raw == null || raw.isEmpty()) {
      return null;
    }
    return (Map<String, UnaryOperator<ModelQuery<T>>>) (Map<?, ?>) raw;
  }
}
