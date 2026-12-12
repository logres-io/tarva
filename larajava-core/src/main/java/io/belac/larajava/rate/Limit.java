package io.belac.larajava.rate;

import io.belac.larajava.ValueBased;
import java.time.Duration;

/// A token-bucket rate limit: at most `maxAttempts` bursts, refilling steadily over `decay`.
@ValueBased
public record Limit(int maxAttempts, Duration decay) {

  public Limit {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1, not " + maxAttempts);
    }
    if (decay.isZero() || decay.isNegative()) {
      throw new IllegalArgumentException("decay must be positive, not " + decay);
    }
  }

  public static Limit perSecond(int maxAttempts) {
    return new Limit(maxAttempts, Duration.ofSeconds(1));
  }

  public static Limit perMinute(int maxAttempts) {
    return new Limit(maxAttempts, Duration.ofMinutes(1));
  }

  public static Limit perHour(int maxAttempts) {
    return new Limit(maxAttempts, Duration.ofHours(1));
  }

  public static Limit perDay(int maxAttempts) {
    return new Limit(maxAttempts, Duration.ofDays(1));
  }

  public static Limit per(int maxAttempts, Duration decay) {
    return new Limit(maxAttempts, decay);
  }

  /// Bucket suffix distinguishing multiple spans on the same key.
  public String spanKey() {
    return Long.toString(decay.toNanos());
  }
}
