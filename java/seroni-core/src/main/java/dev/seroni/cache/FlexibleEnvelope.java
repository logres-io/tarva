package dev.seroni.cache;

import dev.seroni.ValueBased;

@ValueBased
record FlexibleEnvelope(long staleAfterMs, String payloadJson) {}
