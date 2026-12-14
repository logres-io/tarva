package dev.seroni.database.rate;

import dev.seroni.ValueBased;

@ValueBased
record RateLimitRow(double tokens, long updatedAtNanos, long expiresAtNanos) {}
