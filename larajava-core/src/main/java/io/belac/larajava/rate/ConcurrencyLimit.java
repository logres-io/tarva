package io.belac.larajava.rate;

import io.belac.larajava.auth.Auth;
import io.belac.larajava.cache.Cache;
import io.belac.larajava.cache.CacheRepository;
import io.belac.larajava.cache.CacheSemaphore;
import io.belac.larajava.cache.LockTimeoutException;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Route concurrency-limiting middleware backed by [CacheSemaphore] (`memory`, `database`, or
/// `redis`). Limits how many in-flight requests may execute simultaneously per user, IP, custom
/// key, or globally, rejecting excess requests with HTTP 429 ([TooManyAttemptsException]).
///
/// ```java
/// r.post("/exports", Exports::generate)
///     .middleware(ConcurrencyLimit.max(2).bucket("exports").lease(Duration.ofMinutes(2)));
/// ```
public final class ConcurrencyLimit implements Middleware {

  private static final Duration DEFAULT_LEASE = Duration.ofSeconds(60);

  private final int maxConcurrent;
  private final Duration lease;
  private final Duration maxWait;
  private final @Nullable String bucket;
  private final @Nullable String customKey;
  private final boolean global;
  private final @Nullable String storeName;

  private ConcurrencyLimit(
      int maxConcurrent,
      Duration lease,
      Duration maxWait,
      @Nullable String bucket,
      @Nullable String customKey,
      boolean global,
      @Nullable String storeName) {
    if (maxConcurrent <= 0) {
      throw new IllegalArgumentException("maxConcurrent must be positive, got " + maxConcurrent);
    }
    this.maxConcurrent = maxConcurrent;
    this.lease = lease;
    this.maxWait = maxWait;
    this.bucket = bucket;
    this.customKey = customKey;
    this.global = global;
    this.storeName = storeName;
  }

  public static ConcurrencyLimit max(int maxConcurrent) {
    return new ConcurrencyLimit(
        maxConcurrent, DEFAULT_LEASE, Duration.ZERO, null, null, false, null);
  }

  /// Sets the maximum lease lifetime for an in-flight permit (safety net if a node crashes).
  public ConcurrencyLimit lease(Duration lease) {
    return new ConcurrencyLimit(maxConcurrent, lease, maxWait, bucket, customKey, global, storeName);
  }

  /// Waits up to `maxWait` for an active permit to free up before returning 429.
  public ConcurrencyLimit waitUpTo(Duration maxWait) {
    return new ConcurrencyLimit(maxConcurrent, lease, maxWait, bucket, customKey, global, storeName);
  }

  /// Isolates permits under a named bucket so routes do not share concurrency slots.
  public ConcurrencyLimit bucket(String name) {
    return new ConcurrencyLimit(maxConcurrent, lease, maxWait, name, customKey, global, storeName);
  }

  /// Keys permits by `key` instead of the authenticated user ID or client IP address.
  public ConcurrencyLimit by(String key) {
    return new ConcurrencyLimit(maxConcurrent, lease, maxWait, bucket, key, false, storeName);
  }

  /// Shares one concurrency pool across all clients.
  public ConcurrencyLimit global() {
    return new ConcurrencyLimit(maxConcurrent, lease, maxWait, bucket, null, true, storeName);
  }

  /// Uses a specific named [Cache] store (for example `"redis"`) instead of the default store.
  public ConcurrencyLimit store(String cacheStoreName) {
    return new ConcurrencyLimit(
        maxConcurrent, lease, maxWait, bucket, customKey, global, cacheStoreName);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    CacheRepository repo = storeName != null ? Cache.use(storeName) : Cache.store();
    CacheSemaphore sem = repo.semaphore(resolveKey(request), maxConcurrent, lease);
    if (maxWait.isZero() || maxWait.isNegative()) {
      if (!sem.acquire()) {
        throw new TooManyAttemptsException(maxConcurrent, Duration.ofSeconds(1));
      }
    } else {
      try {
        sem.block(maxWait);
      } catch (LockTimeoutException e) {
        throw new TooManyAttemptsException(maxConcurrent, Duration.ofSeconds(1));
      }
    }
    try {
      return next.handle(request)
          .withHeader("X-Concurrency-Limit", Integer.toString(maxConcurrent));
    } finally {
      sem.release();
    }
  }

  private String resolveKey(Request request) {
    String prefix = bucket != null && !bucket.isEmpty()
        ? "concurrency:bucket:" + bucket
        : "concurrency:max:" + maxConcurrent;
    if (customKey != null) {
      return prefix + ":key:" + customKey;
    }
    if (global) {
      return prefix + ":global";
    }
    if (Auth.check()) {
      Object id = Auth.id();
      if (id != null) {
        return prefix + ":user:" + id;
      }
    }
    String ip = request.remoteAddress();
    return prefix + ":ip:" + (ip == null || ip.isEmpty() ? "127.0.0.1" : ip);
  }
}
