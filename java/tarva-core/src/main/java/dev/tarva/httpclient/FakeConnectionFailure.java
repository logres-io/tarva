package dev.tarva.httpclient;

import dev.tarva.ValueBased;

/// Simulates a network connection error or timeout in [HttpFake].
@ValueBased
public record FakeConnectionFailure(String message, boolean timeout) implements FakeAnswer {}
