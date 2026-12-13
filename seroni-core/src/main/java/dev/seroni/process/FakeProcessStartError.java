package dev.seroni.process;

import dev.seroni.ValueBased;

/// Simulates a binary failing to start (for example missing executable) in [ProcessFake].
@ValueBased
public record FakeProcessStartError(String message) implements ProcessAnswer {}
