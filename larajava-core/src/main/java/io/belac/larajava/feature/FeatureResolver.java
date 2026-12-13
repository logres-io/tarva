package io.belac.larajava.feature;

import org.jspecify.annotations.Nullable;

/// Computes the initial value of a feature flag for a given scope (returning a `Boolean` or a rich
/// variant value such as a `String`, `Number`, or `Map`).
@FunctionalInterface
public interface FeatureResolver {

  @Nullable Object resolve(@Nullable Object scope);
}
