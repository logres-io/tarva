package dev.tarva.redis;

import dev.tarva.ValueBased;

@ValueBased
record RedisCachedValue(String name, int score) {}
