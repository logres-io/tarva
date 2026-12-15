package dev.tarva.database.cache;

import dev.tarva.ValueBased;

@ValueBased
record DbCachedProfile(long id, String name) {}
