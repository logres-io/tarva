package dev.tarva.process;

import dev.tarva.ValueBased;

/// Simulates a binary failing to start (for example missing executable) in [ProcessFake].
@ValueBased
public record FakeProcessStartError(String message) implements ProcessAnswer {}
