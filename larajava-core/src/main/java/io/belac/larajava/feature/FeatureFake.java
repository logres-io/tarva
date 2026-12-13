package io.belac.larajava.feature;

import io.belac.larajava.foundation.Application;
import org.jspecify.annotations.Nullable;

/// Test double installing a fresh isolated [MemoryFeatureStore] onto an application's
/// [FeatureManager], restoring the previous store on [#close()].
public final class FeatureFake implements AutoCloseable {

  private final FeatureManager manager;
  private final FeatureStore previous;

  private FeatureFake(FeatureManager manager) {
    this.manager = manager;
    this.previous = manager.store();
    manager.useStore(new MemoryFeatureStore());
  }

  public static FeatureFake on(Application app) {
    FeatureManager[] ref = new FeatureManager[1];
    app.run(() -> ref[0] = FeatureManager.KEY.get());
    return new FeatureFake(ref[0]);
  }

  public FeatureFake activate(String name) {
    manager.activate(name);
    return this;
  }

  public FeatureFake activate(String name, @Nullable Object scope) {
    manager.activate(name, scope);
    return this;
  }

  public FeatureFake activate(String name, @Nullable Object scope, Object value) {
    manager.activate(name, scope, value);
    return this;
  }

  public FeatureFake deactivate(String name) {
    manager.deactivate(name);
    return this;
  }

  public FeatureFake deactivate(String name, @Nullable Object scope) {
    manager.deactivate(name, scope);
    return this;
  }

  public void assertActive(String name) {
    assertActive(name, null);
  }

  public void assertActive(String name, @Nullable Object scope) {
    if (!manager.active(name, scope)) {
      throw new AssertionError(
          "Expected feature '" + name + "' to be active for scope '" + FeatureManager.scopeKey(scope) + "'");
    }
  }

  public void assertInactive(String name) {
    assertInactive(name, null);
  }

  public void assertInactive(String name, @Nullable Object scope) {
    if (manager.active(name, scope)) {
      throw new AssertionError(
          "Expected feature '" + name + "' to be inactive for scope '" + FeatureManager.scopeKey(scope) + "'");
    }
  }

  @Override
  public void close() {
    manager.useStore(previous);
  }
}
