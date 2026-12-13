package dev.seroni.foundation;

import dev.seroni.ValueBased;
import java.time.InstantSource;

/// Services for the application tests.
@ValueBased
public record TestServices(String greeting, InstantSource clock) {

  static final ServiceKey<TestServices> KEY = ServiceKey.create("test-services");
}
