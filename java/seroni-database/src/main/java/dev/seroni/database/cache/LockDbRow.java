package dev.seroni.database.cache;

import dev.seroni.ValueBased;

@ValueBased
record LockDbRow(String owner, long expiresAtMs) {}
