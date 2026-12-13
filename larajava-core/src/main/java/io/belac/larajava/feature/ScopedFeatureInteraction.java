package io.belac.larajava.feature;

import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/// Fluent feature-flag accessor bound to a specific scope (matching Laravel Pennant's
/// `Feature::for($user)`).
public final class ScopedFeatureInteraction {

  private final FeatureManager manager;
  private final @Nullable Object scope;

  ScopedFeatureInteraction(FeatureManager manager, @Nullable Object scope) {
    this.manager = manager;
    this.scope = scope;
  }

  public boolean active(String name) {
    return manager.active(name, scope);
  }

  public boolean inactive(String name) {
    return manager.inactive(name, scope);
  }

  public @Nullable Object value(String name) {
    return manager.value(name, scope);
  }

  public void activate(String name) {
    manager.activate(name, scope);
  }

  public void activate(String name, Object value) {
    manager.activate(name, scope, value);
  }

  public void deactivate(String name) {
    manager.deactivate(name, scope);
  }

  public void forget(String name) {
    manager.forget(name, scope);
  }

  public Map<String, @Nullable Object> all() {
    return manager.all(scope);
  }

  public <T extends @Nullable Object> T when(
      String name, Supplier<T> whenActive, Supplier<T> whenInactive) {
    return manager.when(name, scope, whenActive, whenInactive);
  }
}
