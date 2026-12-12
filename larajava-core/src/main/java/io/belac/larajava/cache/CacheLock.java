package io.belac.larajava.cache;

import java.time.Duration;
import java.util.concurrent.Callable;

/// An atomic distributed lock backed by a [CacheStore]. Supports manual `acquire`/`release`,
/// automatic `run`/`call`, blocking `block`/`blockRun` (throwing [LockTimeoutException] -> 423),
/// cross-process restoration via [#owner()], and `refresh`/`refreshFor`.
public final class CacheLock {

  private final CacheStore store;
  private final String prefixedName;
  private final String rawName;
  private final String owner;
  private final Duration ttl;

  CacheLock(CacheStore store, String prefixedName, String rawName, String owner, Duration ttl) {
    this.store = store;
    this.prefixedName = prefixedName;
    this.rawName = rawName;
    this.owner = owner;
    this.ttl = ttl;
  }

  public String owner() {
    return owner;
  }

  public boolean acquire() {
    return store.acquireLock(prefixedName, owner, ttl);
  }

  public boolean release() {
    return store.releaseLock(prefixedName, owner);
  }

  /// Extends the lock by its original lifetime from now; returns `false` if another owner holds it.
  public boolean refresh() {
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalStateException("restored lock has no default TTL; use refreshFor(Duration)");
    }
    return store.refreshLock(prefixedName, owner, ttl);
  }

  /// Extends the lock by `newTtl` from now; returns `false` if another owner holds it.
  public boolean refreshFor(Duration newTtl) {
    return store.refreshLock(prefixedName, owner, newTtl);
  }

  /// Acquires the lock, runs `action`, and always releases it; returns `false` if lock was busy.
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

  /// Blocks up to `maxWait` until the lock is acquired, or throws [LockTimeoutException] (423).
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

  /// Blocks up to `maxWait`, runs `action`, and always releases the lock.
  public void blockRun(Duration maxWait, Runnable action) {
    block(maxWait);
    try {
      action.run();
    } finally {
      release();
    }
  }

  /// Blocks up to `maxWait`, runs `action`, releases the lock, and returns the result.
  public <T> T blockCall(Duration maxWait, Callable<T> action) throws Exception {
    block(maxWait);
    try {
      return action.call();
    } finally {
      release();
    }
  }
}
