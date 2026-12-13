package dev.seroni.database.cache;

import dev.seroni.ValueBased;

@ValueBased
record DbCachedProfile(long id, String name) {}
