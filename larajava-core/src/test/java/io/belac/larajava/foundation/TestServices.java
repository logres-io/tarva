package io.belac.larajava.foundation;

import io.belac.larajava.ValueBased;
import java.time.InstantSource;

/// Services for the application tests.
@ValueBased
public record TestServices(String greeting, InstantSource clock) {

  static final ServiceKey<TestServices> KEY = ServiceKey.create("test-services");
}
