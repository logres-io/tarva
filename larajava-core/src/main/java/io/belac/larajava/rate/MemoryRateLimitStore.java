package io.belac.larajava.rate;

import io.belac.larajava.foundation.Lottery;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.ConcurrentHashMap;

/// Process-local in-memory token-bucket store with lock-free per-bucket updates and lottery GC.
public final class MemoryRateLimitStore implements RateLimitStore {

  private static final Lottery GC = Lottery.odds(2, 100);

  private final ConcurrentHashMap<String, MemoryBucketEntry> buckets = new ConcurrentHashMap<>();

  @Override
  public Quota check(String key, Limit limit, InstantSource clock) {
    Instant now = clock.instant();
    long nowNanos = TokenBucket.toNanos(now);
    String bucketKey = bucketKey(key, limit);
    MemoryBucketEntry entry = buckets.get(bucketKey);
    double tokens = entry == null || entry.expiresAtNanos() <= nowNanos
        ? limit.maxAttempts()
        : TokenBucket.refill(entry.tokens(), entry.updatedAtNanos(), nowNanos, limit);
    if (tokens < 1.0) {
      throw new TooManyAttemptsException(limit.maxAttempts(), TokenBucket.retryAfter(tokens, limit));
    }
    return new Quota(limit.maxAttempts(), (int) Math.floor(tokens), TokenBucket.resetAt(tokens, now, limit));
  }

  @Override
  public Quota attempt(String key, Limit limit, InstantSource clock) {
    return update(key, limit, clock, true);
  }

  @Override
  public Quota hit(String key, Limit limit, InstantSource clock) {
    return update(key, limit, clock, false);
  }

  @Override
  public void clear(String key) {
    buckets.entrySet().removeIf(e -> e.getValue().baseKey().equals(key));
  }

  private Quota update(String key, Limit limit, InstantSource clock, boolean rejectWhenEmpty) {
    Instant now = clock.instant();
    long nowNanos = TokenBucket.toNanos(now);
    long decayNanos = limit.decay().toNanos();
    String bucketKey = bucketKey(key, limit);
    if (GC.wins()) {
      buckets.entrySet().removeIf(e -> e.getValue().expiresAtNanos() <= nowNanos);
    }
    double[] resultTokens = new double[1];
    Duration[] retryAfter = new Duration[1];
    buckets.compute(bucketKey, (k, existing) -> {
      double current = existing == null || existing.expiresAtNanos() <= nowNanos
          ? limit.maxAttempts()
          : TokenBucket.refill(existing.tokens(), existing.updatedAtNanos(), nowNanos, limit);
      if (rejectWhenEmpty && current < 1.0) {
        retryAfter[0] = TokenBucket.retryAfter(current, limit);
        resultTokens[0] = current;
        return new MemoryBucketEntry(key, current, nowNanos, nowNanos + decayNanos);
      }
      double next = Math.max(0.0, current - 1.0);
      resultTokens[0] = next;
      return new MemoryBucketEntry(key, next, nowNanos, nowNanos + decayNanos);
    });
    if (retryAfter[0] != null) {
      throw new TooManyAttemptsException(limit.maxAttempts(), retryAfter[0]);
    }
    return new Quota(
        limit.maxAttempts(),
        (int) Math.floor(resultTokens[0]),
        TokenBucket.resetAt(resultTokens[0], now, limit));
  }

  static String bucketKey(String key, Limit limit) {
    return key + "|" + limit.spanKey();
  }
}
