package dev.seroni.foundation;

import dev.seroni.ValueBased;

/// A built service and its key.
@ValueBased
record ServiceBinding<S>(ServiceKey<S> key, S value) {

  ScopedValue.Carrier bind(ScopedValue.Carrier carrier) {
    return carrier.where(key.scoped(), value);
  }
}
