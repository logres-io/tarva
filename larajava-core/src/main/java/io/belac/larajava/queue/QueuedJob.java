package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// A job envelope popped from a [QueueDriver] for execution.
@ValueBased
public record QueuedJob(
    String id,
    String queue,
    String name,
    String payloadJson,
    int attempts,
    int exceptions,
    Instant createdAt,
    Instant availableAt,
    @Nullable Instant retryUntil) {}
