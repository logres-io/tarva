package dev.seroni.httpclient;

import dev.seroni.ValueBased;
import java.util.function.Function;

/// Dynamic fake answer computing a [FakeAnswer] from the [RecordedRequest].
@ValueBased
public record FakeCallback(Function<RecordedRequest, FakeAnswer> handler) implements FakeAnswer {}
