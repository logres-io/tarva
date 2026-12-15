package dev.tarva.cache;

import dev.tarva.ValueBased;

@ValueBased
record MemoryCacheEntry(byte[] value, long expiresAtMs) {}
