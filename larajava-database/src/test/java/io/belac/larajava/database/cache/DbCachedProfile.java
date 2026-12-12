package io.belac.larajava.database.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record DbCachedProfile(long id, String name) {}
