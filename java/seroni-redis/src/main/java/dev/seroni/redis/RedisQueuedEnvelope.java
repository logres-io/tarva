package dev.seroni.redis;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// Internal JSON envelope stored in Redis for a queued job.
@ValueBased
record RedisQueuedEnvelope(
    String id,
    String queue,
    String name,
    String payloadJson,
    long createdAtMs,
    long availableAtMs,
    @Nullable Long retryUntilMs) {}
