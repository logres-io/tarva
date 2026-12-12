package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;

@ValueBased
record RedisCachedValue(String name, int score) {}
