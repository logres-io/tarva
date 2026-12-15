package dev.tarva.foundation;

import dev.tarva.ValueBased;
import java.util.function.Function;

/// How to build one set of services at boot.
@ValueBased
record ServiceRegistration<S>(ServiceKey<S> key, Function<BootContext, S> factory) {

  ServiceBinding<S> build(BootContext context) {
    S value = factory.apply(context);
    if (value == null) {
      throw new IllegalStateException("the factory for " + key + " returned null");
    }
    context.put(key, value);
    return new ServiceBinding<>(key, value);
  }
}
