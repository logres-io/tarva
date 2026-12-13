package io.belac.larajava.feature;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-memory [FeatureStore] used by default.
public final class MemoryFeatureStore implements FeatureStore {

  private static final Object NULL_SENTINEL = new Object();

  private final ConcurrentHashMap<String, ConcurrentHashMap<String, Object>> store =
      new ConcurrentHashMap<>();

  @Override
  public boolean has(String feature, String scopeKey) {
    ConcurrentHashMap<String, Object> byScope = store.get(feature);
    return byScope != null && byScope.containsKey(scopeKey);
  }

  @Override
  public @Nullable Object get(String feature, String scopeKey) {
    ConcurrentHashMap<String, Object> byScope = store.get(feature);
    if (byScope == null) {
      return null;
    }
    Object v = byScope.get(scopeKey);
    return v == NULL_SENTINEL ? null : v;
  }

  @Override
  public void set(String feature, String scopeKey, @Nullable Object value) {
    store
        .computeIfAbsent(feature, k -> new ConcurrentHashMap<>())
        .put(scopeKey, value == null ? NULL_SENTINEL : value);
  }

  @Override
  public void delete(String feature, String scopeKey) {
    ConcurrentHashMap<String, Object> byScope = store.get(feature);
    if (byScope != null) {
      byScope.remove(scopeKey);
    }
  }

  @Override
  public void purge(String feature) {
    store.remove(feature);
  }

  @Override
  public void purgeAll() {
    store.clear();
  }

  @Override
  public Map<String, @Nullable Object> allForScope(String scopeKey) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    store.forEach(
        (feature, byScope) -> {
          Object v = byScope.get(scopeKey);
          if (v != null) {
            out.put(feature, v == NULL_SENTINEL ? null : v);
          }
        });
    return Collections.unmodifiableMap(out);
  }
}
