package io.belac.larajava.cache;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Byte-level cache and atomic-lock backend. [CacheRepository] handles key prefixes, JSON encoding,
/// memoization, stale-while-revalidate, and structured debug logging.
public interface CacheStore {

  @Nullable byte[] get(String key);

  void put(String key, byte[] value, Duration ttl);

  /// Atomically stores `value` only when `key` is absent or expired; returns whether stored.
  boolean add(String key, byte[] value, Duration ttl);

  /// Updates an existing non-expired key's TTL without rewriting its value; returns whether updated.
  boolean touch(String key, Duration ttl);

  /// Adjusts an existing integer counter by `by` without changing its TTL; returns `null` when absent.
  @Nullable Long increment(String key, long by);

  /// Adjusts an integer counter by `by`, creating it with `by` and `ttl` if absent or expired.
  long incrementOrAdd(String key, long by, Duration ttl);

  void forget(String key);

  void flush();

  /// Removes expired entries on stores that keep them until pruned; returns how many were removed.
  default long prune() {
    return 0L;
  }

  /// Acquires an atomic lock if not held (or expired); returns whether acquired.
  boolean acquireLock(String name, String owner, Duration ttl);

  /// Releases the lock only if currently held by `owner`; returns whether released.
  boolean releaseLock(String name, String owner);

  /// Extends the lock by `ttl` from now if held by `owner` or expired/unheld; returns whether held.
  boolean refreshLock(String name, String owner, Duration ttl);

  /// Releases the lock regardless of owner.
  void forceReleaseLock(String name);

  /// Current non-expired owner token of `name`, or `null`.
  @Nullable String lockOwner(String name);

  /// Atomically claims 1 of `maxPermits` lease slots for `owner` expiring after `ttl`. Re-acquiring
  /// with the same `owner` refreshes its lease without consuming an extra slot.
  boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl);

  /// Releases the permit held by `owner`; returns whether released.
  boolean releasePermit(String name, String owner);

  /// Extends `owner`'s active permit by `ttl` from now; returns `false` if no longer held.
  boolean refreshPermit(String name, String owner, Duration ttl);

  /// Number of currently active (non-expired) permits held for `name`.
  int activePermits(String name);

  /// Releases all permits currently held for `name`.
  void forceReleaseSemaphore(String name);
}
