package io.belac.larajava.feature;

/// Implemented by domain models or principals that supply an explicit feature-flag scope key
/// (for example `"team:42"`).
public interface FeatureScope {

  String featureScopeKey();
}
