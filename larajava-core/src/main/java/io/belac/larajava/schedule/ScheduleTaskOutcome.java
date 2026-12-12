package io.belac.larajava.schedule;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Per-task execution outcome returned inside [ScheduleRunResult].
@ValueBased
public record ScheduleTaskOutcome(
    String name,
    String expression,
    ScheduleTaskStatus status,
    Duration duration,
    @Nullable Throwable error) {}
