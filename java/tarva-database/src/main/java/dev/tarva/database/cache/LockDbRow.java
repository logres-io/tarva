package dev.tarva.database.cache;

import dev.tarva.ValueBased;

@ValueBased
record LockDbRow(String owner, long expiresAtMs) {}
