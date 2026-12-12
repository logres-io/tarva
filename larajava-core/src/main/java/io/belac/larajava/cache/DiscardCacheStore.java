package io.belac.larajava.cache;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// No-op [CacheStore]: every read misses and locks are never contested.
public final class DiscardCacheStore implements CacheStore {

  public static final DiscardCacheStore INSTANCE = new DiscardCacheStore();

  private DiscardCacheStore() {}

  @Override
  public @Nullable byte[] get(String key) {
    return null;
  }

  @Override
  public void put(String key, byte[] value, Duration ttl) {}

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    return true;
  }

  @Override
  public boolean touch(String key, Duration ttl) {
    return false;
  }

  @Override
  public @Nullable Long increment(String key, long by) {
    return null;
  }

  @Override
  public long incrementOrAdd(String key, long by, Duration ttl) {
    return by;
  }

  @Override
  public void forget(String key) {}

  @Override
  public void flush() {}

  @Override
  public boolean acquireLock(String name, String owner, Duration ttl) {
    return true;
  }

  @Override
  public boolean releaseLock(String name, String owner) {
    return true;
  }

  @Override
  public boolean refreshLock(String name, String owner, Duration ttl) {
    return true;
  }

  @Override
  public void forceReleaseLock(String name) {}

  @Override
  public @Nullable String lockOwner(String name) {
    return null;
  }

  @Override
  public boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl) {
    return maxPermits > 0;
  }

  @Override
  public boolean releasePermit(String name, String owner) {
    return true;
  }

  @Override
  public boolean refreshPermit(String name, String owner, Duration ttl) {
    return true;
  }

  @Override
  public int activePermits(String name) {
    return 0;
  }

  @Override
  public void forceReleaseSemaphore(String name) {}
}
