package io.belac.larajava.cache;

import java.time.Duration;
import java.util.concurrent.Callable;

/// A distributed counting semaphore (concurrency limiter) backed by a [CacheStore], matching
/// Laravel's `Redis::funnel` across `memory`, `database`, and `redis` stores. Up to `maxPermits`
/// callers may hold a permit simultaneously; each permit carries a lease `ttl` so crashed nodes
/// never leak slots forever.
public final class CacheSemaphore {

  private final CacheStore store;
  private final String prefixedName;
  private final String rawName;
  private final String owner;
  private final int maxPermits;
  private final Duration ttl;

  CacheSemaphore(
      CacheStore store,
      String prefixedName,
      String rawName,
      String owner,
      int maxPermits,
      Duration ttl) {
    this.store = store;
    this.prefixedName = prefixedName;
    this.rawName = rawName;
    this.owner = owner;
    this.maxPermits = maxPermits;
    this.ttl = ttl;
  }

  public String owner() {
    return owner;
  }

  public int maxPermits() {
    return maxPermits;
  }

  /// Number of currently active (non-expired) permits held on this semaphore.
  public int activeCount() {
    return store.activePermits(prefixedName);
  }

  /// Attempts to acquire one permit immediately; returns `false` if all slots are occupied.
  public boolean acquire() {
    if (maxPermits <= 0) {
      throw new IllegalStateException("restored permit cannot acquire; use Cache.semaphore(...)");
    }
    return store.acquirePermit(prefixedName, owner, maxPermits, ttl);
  }

  /// Releases this holder's permit; returns `true` if a permit was released.
  public boolean release() {
    return store.releasePermit(prefixedName, owner);
  }

  /// Extends this holder's active permit by its original TTL; returns `false` if expired or gone.
  public boolean refresh() {
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalStateException(
          "restored permit has no default TTL; use refreshFor(Duration)");
    }
    return store.refreshPermit(prefixedName, owner, ttl);
  }

  /// Extends this holder's active permit by `newTtl`; returns `false` if expired or gone.
  public boolean refreshFor(Duration newTtl) {
    return store.refreshPermit(prefixedName, owner, newTtl);
  }

  /// Acquires one permit, runs `action`, and always releases it; returns `false` if at capacity.
  public boolean run(Runnable action) {
    if (!acquire()) {
      return false;
    }
    try {
      action.run();
      return true;
    } finally {
      release();
    }
  }

  /// Blocks up to `maxWait` until a permit is acquired, or throws [LockTimeoutException] (423).
  public void block(Duration maxWait) {
    long deadline = System.nanoTime() + maxWait.toNanos();
    while (!acquire()) {
      long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
      if (remainingMs <= 0) {
        throw new LockTimeoutException(rawName);
      }
      try {
        Thread.sleep(Math.min(25L, remainingMs));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new LockTimeoutException(rawName);
      }
    }
  }

  /// Blocks up to `maxWait` for a permit, runs `action`, and always releases it.
  public void blockRun(Duration maxWait, Runnable action) {
    block(maxWait);
    try {
      action.run();
    } finally {
      release();
    }
  }

  /// Blocks up to `maxWait` for a permit, runs `action`, releases it, and returns the result.
  public <T> T blockCall(Duration maxWait, Callable<T> action) throws Exception {
    block(maxWait);
    try {
      return action.call();
    } finally {
      release();
    }
  }
}
