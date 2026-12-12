package io.belac.larajava.database.rate;

import io.belac.larajava.ValueBased;

@ValueBased
record RateLimitRow(double tokens, long updatedAtNanos, long expiresAtNanos) {}
