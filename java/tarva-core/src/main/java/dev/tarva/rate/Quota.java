package dev.tarva.rate;

import dev.tarva.ValueBased;
import java.time.Instant;

/// Remaining capacity for a rate-limit key after a check or attempt.
@ValueBased
public record Quota(int limit, int remaining, Instant resetAt) {}
