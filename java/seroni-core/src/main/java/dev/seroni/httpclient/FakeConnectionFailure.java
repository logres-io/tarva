package dev.seroni.httpclient;

import dev.seroni.ValueBased;

/// Simulates a network connection error or timeout in [HttpFake].
@ValueBased
public record FakeConnectionFailure(String message, boolean timeout) implements FakeAnswer {}
