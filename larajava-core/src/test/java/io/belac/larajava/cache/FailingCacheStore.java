package io.belac.larajava.cache;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

final class FailingCacheStore implements CacheStore {

  @Override
  public @Nullable byte[] get(String key) {
    throw new CacheException("primary down");
  }

  @Override
  public void put(String key, byte[] value, Duration ttl) {
    throw new CacheException("primary down");
  }

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    throw new CacheException("primary down");
  }

  @Override
  public boolean touch(String key, Duration ttl) {
    throw new CacheException("primary down");
  }

  @Override
  public @Nullable Long increment(String key, long by) {
    throw new CacheException("primary down");
  }

  @Override
  public long incrementOrAdd(String key, long by, Duration ttl) {
    throw new CacheException("primary down");
  }

  @Override
  public void forget(String key) {
    throw new CacheException("primary down");
  }

  @Override
  public void flush() {
    throw new CacheException("primary down");
  }

  @Override
  public boolean acquireLock(String name, String owner, Duration ttl) {
    throw new CacheException("lock primary down");
  }

  @Override
  public boolean releaseLock(String name, String owner) {
    throw new CacheException("lock primary down");
  }

  @Override
  public boolean refreshLock(String name, String owner, Duration ttl) {
    throw new CacheException("lock primary down");
  }

  @Override
  public void forceReleaseLock(String name) {
    throw new CacheException("lock primary down");
  }

  @Override
  public @Nullable String lockOwner(String name) {
    throw new CacheException("lock primary down");
  }

  @Override
  public boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl) {
    throw new CacheException("semaphore primary down");
  }

  @Override
  public boolean releasePermit(String name, String owner) {
    throw new CacheException("semaphore primary down");
  }

  @Override
  public boolean refreshPermit(String name, String owner, Duration ttl) {
    throw new CacheException("semaphore primary down");
  }

  @Override
  public int activePermits(String name) {
    throw new CacheException("semaphore primary down");
  }

  @Override
  public void forceReleaseSemaphore(String name) {
    throw new CacheException("semaphore primary down");
  }
}
