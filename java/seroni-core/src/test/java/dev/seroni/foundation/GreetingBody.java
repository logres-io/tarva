package dev.seroni.foundation;

import dev.seroni.ValueBased;

/// A JSON body for the application tests.
@ValueBased
public record GreetingBody(String greeting) {}
