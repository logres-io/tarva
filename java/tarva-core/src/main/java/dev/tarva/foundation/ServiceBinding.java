package dev.tarva.foundation;

import dev.tarva.ValueBased;

/// A built service and its key.
@ValueBased
record ServiceBinding<S>(ServiceKey<S> key, S value) {

  ScopedValue.Carrier bind(ScopedValue.Carrier carrier) {
    return carrier.where(key.scoped(), value);
  }
}
