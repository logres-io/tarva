package dev.seroni.queue;

import dev.seroni.ValueBased;
import java.time.Duration;

/// Recorded dispatch captured by [QueueFake].
@ValueBased
public record DispatchedJob(
    Object payload,
    String name,
    String queue,
    String connection,
    Duration delay) {}
