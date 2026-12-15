package dev.tarva.cache;

import dev.tarva.ValueBased;

@ValueBased
record FlexibleEnvelope(long staleAfterMs, String payloadJson) {}
