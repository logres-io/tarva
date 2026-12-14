package dev.seroni.redis;

import dev.seroni.ValueBased;

@ValueBased
record RedisCachedValue(String name, int score) {}
