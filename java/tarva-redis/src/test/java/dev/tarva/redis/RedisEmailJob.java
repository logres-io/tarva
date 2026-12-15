package dev.tarva.redis;

import dev.tarva.ValueBased;

@ValueBased
record RedisEmailJob(long userId, String email) {}
