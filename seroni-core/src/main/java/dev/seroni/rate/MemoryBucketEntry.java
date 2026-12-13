package dev.seroni.rate;

import dev.seroni.ValueBased;

@ValueBased
record MemoryBucketEntry(String baseKey, double tokens, long updatedAtNanos, long expiresAtNanos) {}
