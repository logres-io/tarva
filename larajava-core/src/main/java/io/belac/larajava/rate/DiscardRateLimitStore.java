package io.belac.larajava.rate;

import java.time.InstantSource;

/// No-op rate-limit store that never throttles (matching Laravel Go's `discard` cache store).
public final class DiscardRateLimitStore implements RateLimitStore {

  public static final DiscardRateLimitStore INSTANCE = new DiscardRateLimitStore();

  private DiscardRateLimitStore() {}

  @Override
  public Quota check(String key, Limit limit, InstantSource clock) {
    return new Quota(limit.maxAttempts(), limit.maxAttempts(), clock.instant());
  }

  @Override
  public Quota attempt(String key, Limit limit, InstantSource clock) {
    return new Quota(limit.maxAttempts(), limit.maxAttempts(), clock.instant());
  }

  @Override
  public Quota hit(String key, Limit limit, InstantSource clock) {
    return new Quota(limit.maxAttempts(), limit.maxAttempts(), clock.instant());
  }

  @Override
  public void clear(String key) {}
}
