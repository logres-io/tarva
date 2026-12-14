package dev.seroni.cache;

import dev.seroni.ValueBased;

@ValueBased
record CachedItem(String id, int count) {}
