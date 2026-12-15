package dev.tarva.rate;

import dev.tarva.ValueBased;

@ValueBased
record MemoryBucketEntry(String baseKey, double tokens, long updatedAtNanos, long expiresAtNanos) {}
