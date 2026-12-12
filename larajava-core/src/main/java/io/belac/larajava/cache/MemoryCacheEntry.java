package io.belac.larajava.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record MemoryCacheEntry(byte[] value, long expiresAtMs) {}
