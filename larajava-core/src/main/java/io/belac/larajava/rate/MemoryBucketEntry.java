package io.belac.larajava.rate;

import io.belac.larajava.ValueBased;

@ValueBased
record MemoryBucketEntry(String baseKey, double tokens, long updatedAtNanos, long expiresAtNanos) {}
