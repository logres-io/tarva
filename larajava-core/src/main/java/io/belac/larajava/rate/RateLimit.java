package io.belac.larajava.rate;

import io.belac.larajava.cache.Cache;
import io.belac.larajava.cache.CacheSemaphore;
import java.time.Duration;
import java.util.List;

/// Static entry point to the application's [RateLimiter] and concurrency-limiting semaphores,
/// matching Laravel Go's `rate.*`, Rust's `laravel::rate_limit::*`, and Laravel PHP's
/// `Redis::funnel`.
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

  /// Returns a distributed concurrency semaphore backed by the default [Cache] store (`memory`,
  /// `database`, or `redis`), limiting `key` to at most `maxConcurrent` holders at once.
  public static CacheSemaphore concurrency(String key, int maxConcurrent, Duration lease) {
    return Cache.semaphore("concurrency:" + key, maxConcurrent, lease);
  }
}
