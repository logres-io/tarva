package io.belac.larajava.rate;

import java.time.Duration;
import java.time.Instant;

/// Pure token-bucket math shared across rate-limit stores (in-memory and database).
public final class TokenBucket {

  private TokenBucket() {}

  /// Computes refilled tokens at `nowNanos` given previous `tokens` recorded at `updatedAtNanos`.
  public static double refill(double tokens, long updatedAtNanos, long nowNanos, Limit limit) {
    long elapsed = Math.max(0L, nowNanos - updatedAtNanos);
    double ratePerNano = (double) limit.maxAttempts() / (double) limit.decay().toNanos();
    double refilled = tokens + elapsed * ratePerNano;
    return Math.min(limit.maxAttempts(), Math.max(0.0, refilled));
  }

  /// Duration until `tokens` refills back to `1.0` (the next allowed request).
  public static Duration retryAfter(double tokens, Limit limit) {
    if (tokens >= 1.0) {
      return Duration.ZERO;
    }
    double needed = 1.0 - tokens;
    double nanosPerToken = (double) limit.decay().toNanos() / (double) limit.maxAttempts();
    long nanos = (long) Math.ceil(needed * nanosPerToken);
    return Duration.ofNanos(Math.max(1L, nanos));
  }

  /// Instant when the bucket will be completely full again.
  public static Instant resetAt(double tokens, Instant now, Limit limit) {
    double missing = Math.max(0.0, limit.maxAttempts() - tokens);
    double nanosPerToken = (double) limit.decay().toNanos() / (double) limit.maxAttempts();
    long nanos = (long) Math.ceil(missing * nanosPerToken);
    return now.plusNanos(nanos);
  }

  public static long toNanos(Instant instant) {
    return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
  }
}
