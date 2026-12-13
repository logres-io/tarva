package dev.seroni.cache;

import dev.seroni.ValueBased;

@ValueBased
record MemoryCacheEntry(byte[] value, long expiresAtMs) {}
