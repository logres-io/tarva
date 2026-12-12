package io.belac.larajava.rate;

import java.util.List;

/// Static entry point to the application's [RateLimiter], matching Laravel Go's `rate.*` and
/// Laravel Rust's `laravel::rate_limit::*`.
public final class RateLimit {

  private RateLimit() {}

  public static RateLimiter limiter() {
    return RateLimiter.KEY.get();
  }

  public static Quota attempt(String key, Limit first, Limit... extra) {
    return limiter().attempt(key, first, extra);
  }

  public static Quota attempt(String key, List<Limit> limits) {
    return limiter().attempt(key, limits);
  }

  public static Quota check(String key, Limit first, Limit... extra) {
    return limiter().check(key, first, extra);
  }

  public static Quota hit(String key, Limit first, Limit... extra) {
    return limiter().hit(key, first, extra);
  }

  public static void clear(String key) {
    limiter().clear(key);
  }

  public static int remaining(String key, Limit limit) {
    return limiter().remaining(key, limit);
  }
}
