package io.belac.larajava.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record MemoryLockEntry(String owner, long expiresAtMs) {}
