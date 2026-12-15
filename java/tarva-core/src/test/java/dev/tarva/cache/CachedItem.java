package dev.tarva.cache;

import dev.tarva.ValueBased;

@ValueBased
record CachedItem(String id, int count) {}
