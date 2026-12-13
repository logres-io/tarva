package io.belac.larajava.feature;

import io.belac.larajava.auth.Authenticatable;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/// Manages feature flag definitions, per-scope resolution, caching, and overrides (matching
/// Laravel Pennant's `FeatureManager`). Bound via [FeatureManager#KEY].
public final class FeatureManager {

  public static final ServiceKey<FeatureManager> KEY = ServiceKey.create("features");

  static final String GLOBAL_SCOPE = "__global__";

  private final ConcurrentHashMap<String, FeatureResolver> definitions = new ConcurrentHashMap<>();
  private volatile FeatureStore store;

  public FeatureManager(FeatureStore store) {
    this.store = store;
  }

  public static FeatureManager boot(BootContext ctx) {
    return new FeatureManager(new MemoryFeatureStore());
  }

  public FeatureStore store() {
    return store;
  }

  public FeatureManager useStore(FeatureStore newStore) {
    this.store = newStore;
    return this;
  }

  public FeatureManager define(String name, FeatureResolver resolver) {
    definitions.put(name, resolver);
    return this;
  }

  public FeatureManager define(String name, BooleanSupplier resolver) {
    definitions.put(name, scope -> resolver.getAsBoolean());
    return this;
  }

  public <T> FeatureManager defineFor(String name, Class<T> scopeType, Predicate<T> predicate) {
    definitions.put(
        name, scope -> scopeType.isInstance(scope) && predicate.test(scopeType.cast(scope)));
    return this;
  }

  public boolean active(String name) {
    return active(name, null);
  }

  public boolean active(String name, @Nullable Object scope) {
    return isTruthy(value(name, scope));
  }

  public boolean inactive(String name) {
    return !active(name, null);
  }

  public boolean inactive(String name, @Nullable Object scope) {
    return !active(name, scope);
  }

  public @Nullable Object value(String name) {
    return value(name, null);
  }

  public @Nullable Object value(String name, @Nullable Object scope) {
    String key = scopeKey(scope);
    FeatureStore activeStore = store;
    if (activeStore.has(name, key)) {
      return activeStore.get(name, key);
    }
    FeatureResolver resolver = definitions.get(name);
    if (resolver == null) {
      return Boolean.FALSE;
    }
    Object resolved = resolver.resolve(scope);
    activeStore.set(name, key, resolved);
    return resolved;
  }

  public void activate(String name) {
    activate(name, null, Boolean.TRUE);
  }

  public void activate(String name, @Nullable Object scope) {
    activate(name, scope, Boolean.TRUE);
  }

  public void activate(String name, @Nullable Object scope, Object value) {
    store.set(name, scopeKey(scope), value);
  }

  public void deactivate(String name) {
    deactivate(name, null);
  }

  public void deactivate(String name, @Nullable Object scope) {
    store.set(name, scopeKey(scope), Boolean.FALSE);
  }

  public void forget(String name) {
    forget(name, null);
  }

  public void forget(String name, @Nullable Object scope) {
    store.delete(name, scopeKey(scope));
  }

  public void purge(String... names) {
    if (names.length == 0) {
      store.purgeAll();
      return;
    }
    for (String name : names) {
      store.purge(name);
    }
  }

  public Map<String, @Nullable Object> all(@Nullable Object scope) {
    String key = scopeKey(scope);
    for (String name : definitions.keySet()) {
      value(name, scope);
    }
    return store.allForScope(key);
  }

  public ScopedFeatureInteraction forScope(@Nullable Object scope) {
    return new ScopedFeatureInteraction(this, scope);
  }

  public <T extends @Nullable Object> T when(
      String name,
      @Nullable Object scope,
      Supplier<T> whenActive,
      Supplier<T> whenInactive) {
    return active(name, scope) ? whenActive.get() : whenInactive.get();
  }

  public static String scopeKey(@Nullable Object scope) {
    if (scope == null) {
      return GLOBAL_SCOPE;
    }
    if (scope instanceof FeatureScope fs) {
      return fs.featureScopeKey();
    }
    if (scope instanceof Authenticatable auth) {
      return "user:" + auth.authIdentifier();
    }
    if (scope instanceof String s) {
      return s;
    }
    return scope.getClass().getSimpleName() + ":" + scope;
  }

  static boolean isTruthy(@Nullable Object value) {
    if (value == null) {
      return false;
    }
    if (value instanceof Boolean b) {
      return b;
    }
    if (value instanceof String s) {
      return !s.isEmpty() && !"false".equalsIgnoreCase(s);
    }
    return true;
  }
}
