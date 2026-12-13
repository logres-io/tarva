package io.belac.larajava.feature;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Backing store caching resolved feature-flag values per `(feature, scopeKey)` pair.
public interface FeatureStore {

  /// Returns `true` if a value is stored for `(feature, scopeKey)`.
  boolean has(String feature, String scopeKey);

  /// Returns the stored value for `(feature, scopeKey)`, or `null` if unset.
  @Nullable Object get(String feature, String scopeKey);

  /// Stores `value` for `(feature, scopeKey)`.
  void set(String feature, String scopeKey, @Nullable Object value);

  /// Removes the stored value for `(feature, scopeKey)` so it will be re-resolved next time.
  void delete(String feature, String scopeKey);

  /// Removes all stored values for `feature` across every scope.
  void purge(String feature);

  /// Removes all stored values for all features across every scope.
  void purgeAll();

  /// Returns all stored feature values for `scopeKey`.
  Map<String, @Nullable Object> allForScope(String scopeKey);
}
