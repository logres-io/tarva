package io.belac.larajava.foundation;

import io.belac.larajava.ValueBased;

/// A JSON body for the application tests.
@ValueBased
public record GreetingBody(String greeting) {}
