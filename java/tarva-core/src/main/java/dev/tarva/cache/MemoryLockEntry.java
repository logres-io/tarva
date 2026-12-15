package dev.tarva.cache;

import dev.tarva.ValueBased;

@ValueBased
record MemoryLockEntry(String owner, long expiresAtMs) {}
