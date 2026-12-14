package dev.seroni.database.cache;

import dev.seroni.ValueBased;

@ValueBased
record CacheDbRow(byte[] value, long expiresAtMs) {}
