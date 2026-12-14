package dev.seroni.redis;

import dev.seroni.ValueBased;

@ValueBased
record RedisEmailJob(long userId, String email) {}
