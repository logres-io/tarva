package dev.seroni.httpclient;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// A recorded outbound request paired with its faked [ClientResponse] (or null on connection error).
@ValueBased
public record RecordedExchange(RecordedRequest request, @Nullable ClientResponse response) {}
