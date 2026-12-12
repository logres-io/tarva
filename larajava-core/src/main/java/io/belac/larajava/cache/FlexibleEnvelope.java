package io.belac.larajava.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record FlexibleEnvelope(long staleAfterMs, String payloadJson) {}
