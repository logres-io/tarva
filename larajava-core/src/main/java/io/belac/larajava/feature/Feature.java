package io.belac.larajava.feature;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/// Static facade forwarding to the active [FeatureManager] (matching Laravel Pennant's
/// `Feature::` facade).
public final class Feature {

  private Feature() {}

  public static void define(String name, FeatureResolver resolver) {
    FeatureManager.KEY.get().define(name, resolver);
  }

  public static void define(String name, BooleanSupplier resolver) {
    FeatureManager.KEY.get().define(name, resolver);
  }

  public static <T> void defineFor(String name, Class<T> scopeType, Predicate<T> predicate) {
    FeatureManager.KEY.get().defineFor(name, scopeType, predicate);
  }

  public static boolean active(String name) {
    return FeatureManager.KEY.get().active(name);
  }

  public static boolean active(String name, @Nullable Object scope) {
    return FeatureManager.KEY.get().active(name, scope);
  }

  public static boolean inactive(String name) {
    return FeatureManager.KEY.get().inactive(name);
  }

  public static boolean inactive(String name, @Nullable Object scope) {
    return FeatureManager.KEY.get().inactive(name, scope);
  }

  public static @Nullable Object value(String name) {
    return FeatureManager.KEY.get().value(name);
  }

  public static @Nullable Object value(String name, @Nullable Object scope) {
    return FeatureManager.KEY.get().value(name, scope);
  }

  public static void activate(String name) {
    FeatureManager.KEY.get().activate(name);
  }

  public static void activate(String name, @Nullable Object scope) {
    FeatureManager.KEY.get().activate(name, scope);
  }

  public static void activate(String name, @Nullable Object scope, Object value) {
    FeatureManager.KEY.get().activate(name, scope, value);
  }

  public static void deactivate(String name) {
    FeatureManager.KEY.get().deactivate(name);
  }

  public static void deactivate(String name, @Nullable Object scope) {
    FeatureManager.KEY.get().deactivate(name, scope);
  }

  public static void forget(String name) {
    FeatureManager.KEY.get().forget(name);
  }

  public static void forget(String name, @Nullable Object scope) {
    FeatureManager.KEY.get().forget(name, scope);
  }

  public static void purge(String... names) {
    FeatureManager.KEY.get().purge(names);
  }

  public static ScopedFeatureInteraction forScope(@Nullable Object scope) {
    return FeatureManager.KEY.get().forScope(scope);
  }

  public static <T extends @Nullable Object> T when(
      String name, Supplier<T> whenActive, Supplier<T> whenInactive) {
    return FeatureManager.KEY.get().when(name, null, whenActive, whenInactive);
  }

  public static <T extends @Nullable Object> T when(
      String name,
      @Nullable Object scope,
      Supplier<T> whenActive,
      Supplier<T> whenInactive) {
    return FeatureManager.KEY.get().when(name, scope, whenActive, whenInactive);
  }
}
