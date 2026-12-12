package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import java.util.List;

/// Retry backoff strategy for queued jobs.
@ValueBased
public record Backoff(
    List<Duration> steps,
    @org.jspecify.annotations.Nullable Duration exponentialBase,
    @org.jspecify.annotations.Nullable Duration exponentialMax) {

  private static final Backoff NONE = new Backoff(List.of(), null, null);

  public Backoff {
    steps = List.copyOf(steps);
  }

  /// Immediate retry with zero delay.
  public static Backoff none() {
    return NONE;
  }

  /// Constant delay between every retry attempt.
  public static Backoff fixed(Duration delay) {
    validateNonNegative(delay, "delay");
    return new Backoff(List.of(delay), null, null);
  }

  /// Progressive delay schedule: failure of attempt 1 uses index 0, attempt 2 uses index 1,
  /// clamping to the last entry for further attempts.
  public static Backoff steps(Duration... delays) {
    return steps(List.of(delays));
  }

  /// Progressive delay schedule from a list of durations.
  public static Backoff steps(List<Duration> delays) {
    if (delays.isEmpty()) {
      return NONE;
    }
    for (Duration d : delays) {
      validateNonNegative(d, "delay");
    }
    return new Backoff(delays, null, null);
  }

  /// Exponential backoff: `base * 2^(attempt - 1)` capped at `max`.
  public static Backoff exponential(Duration base, Duration max) {
    validateNonNegative(base, "base");
    validateNonNegative(max, "max");
    return new Backoff(List.of(), base, max);
  }

  /// Computes the delay before retrying after the given 1-based attempt fails.
  public Duration delayForAttempt(int attempt) {
    int index = Math.max(0, attempt - 1);
    if (exponentialBase != null && exponentialMax != null) {
      long baseMs = exponentialBase.toMillis();
      long maxMs = exponentialMax.toMillis();
      if (baseMs <= 0 || maxMs <= 0) {
        return Duration.ZERO;
      }
      int shift = Math.min(index, 60);
      long scaled;
      if (baseMs > maxMs >> shift) {
        scaled = maxMs;
      } else {
        scaled = Math.min(maxMs, baseMs << shift);
      }
      return Duration.ofMillis(scaled);
    }
    if (steps.isEmpty()) {
      return Duration.ZERO;
    }
    return steps.get(Math.min(index, steps.size() - 1));
  }

  private static void validateNonNegative(Duration duration, String name) {
    if (duration.isNegative()) {
      throw new IllegalArgumentException(name + " must not be negative");
    }
  }
}
