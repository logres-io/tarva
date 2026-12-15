package dev.tarva.database.cache;

import dev.tarva.ValueBased;

@ValueBased
record CacheDbRow(byte[] value, long expiresAtMs) {}
