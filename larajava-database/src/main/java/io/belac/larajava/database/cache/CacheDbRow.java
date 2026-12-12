package io.belac.larajava.database.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record CacheDbRow(byte[] value, long expiresAtMs) {}
