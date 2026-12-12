package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;

/// Simulates a network connection error or timeout in [HttpFake].
@ValueBased
public record FakeConnectionFailure(String message, boolean timeout) implements FakeAnswer {}
