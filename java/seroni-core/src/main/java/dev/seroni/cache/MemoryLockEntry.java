package dev.seroni.cache;

import dev.seroni.ValueBased;

@ValueBased
record MemoryLockEntry(String owner, long expiresAtMs) {}
