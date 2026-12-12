package io.belac.larajava.cache;

import io.belac.larajava.ValueBased;

@ValueBased
record CachedItem(String id, int count) {}
