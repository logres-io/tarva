package dev.tarva.foundation;

import dev.tarva.ValueBased;

/// A JSON body for the application tests.
@ValueBased
public record GreetingBody(String greeting) {}
