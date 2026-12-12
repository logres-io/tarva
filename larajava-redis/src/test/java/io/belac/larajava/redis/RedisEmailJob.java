package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;

@ValueBased
record RedisEmailJob(long userId, String email) {}
