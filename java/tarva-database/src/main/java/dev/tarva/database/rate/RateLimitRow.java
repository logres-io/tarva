package dev.tarva.database.rate;

import dev.tarva.ValueBased;

@ValueBased
record RateLimitRow(double tokens, long updatedAtNanos, long expiresAtNanos) {}
