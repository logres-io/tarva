package io.belac.larajava.cache;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Failover [CacheStore] trying backing stores in order when one throws. Atomic locks always use
/// the primary store (never failing over to a process-local store).
public final class FailoverCacheStore implements CacheStore {

  private static final Logger LOG = LoggerFactory.getLogger(FailoverCacheStore.class);

  private final List<CacheStore> stores;

  public FailoverCacheStore(List<CacheStore> stores) {
    if (stores.isEmpty()) {
      throw new IllegalArgumentException("failover cache requires at least one store");
    }
    this.stores = List.copyOf(stores);
  }

  @Override
  public @Nullable byte[] get(String key) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        return stores.get(i).get(key);
      } catch (RuntimeException e) {
        logFailure("get", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public void put(String key, byte[] value, Duration ttl) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        stores.get(i).put(key, value, ttl);
        return;
      } catch (RuntimeException e) {
        logFailure("put", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        return stores.get(i).add(key, value, ttl);
      } catch (RuntimeException e) {
        logFailure("add", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public boolean touch(String key, Duration ttl) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        return stores.get(i).touch(key, ttl);
      } catch (RuntimeException e) {
        logFailure("touch", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public @Nullable Long increment(String key, long by) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        return stores.get(i).increment(key, by);
      } catch (RuntimeException e) {
        logFailure("increment", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public long incrementOrAdd(String key, long by, Duration ttl) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        return stores.get(i).incrementOrAdd(key, by, ttl);
      } catch (RuntimeException e) {
        logFailure("incrementOrAdd", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public void forget(String key) {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        stores.get(i).forget(key);
        return;
      } catch (RuntimeException e) {
        logFailure("forget", i, e);
        last = e;
      }
    }
    throw last;
  }

  @Override
  public void flush() {
    RuntimeException last = null;
    for (int i = 0; i < stores.size(); i++) {
      try {
        stores.get(i).flush();
        return;
      } catch (RuntimeException e) {
        logFailure("flush", i, e);
        last = e;
      }
    }
    throw last;
  }

  // Atomic locks NEVER fail over — always use primary store.

  @Override
  public boolean acquireLock(String name, String owner, Duration ttl) {
    return stores.getFirst().acquireLock(name, owner, ttl);
  }

  @Override
  public boolean releaseLock(String name, String owner) {
    return stores.getFirst().releaseLock(name, owner);
  }

  @Override
  public boolean refreshLock(String name, String owner, Duration ttl) {
    return stores.getFirst().refreshLock(name, owner, ttl);
  }

  @Override
  public void forceReleaseLock(String name) {
    stores.getFirst().forceReleaseLock(name);
  }

  @Override
  public @Nullable String lockOwner(String name) {
    return stores.getFirst().lockOwner(name);
  }

  // Distributed semaphores NEVER fail over — always use primary store.

  @Override
  public boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl) {
    return stores.getFirst().acquirePermit(name, owner, maxPermits, ttl);
  }

  @Override
  public boolean releasePermit(String name, String owner) {
    return stores.getFirst().releasePermit(name, owner);
  }

  @Override
  public boolean refreshPermit(String name, String owner, Duration ttl) {
    return stores.getFirst().refreshPermit(name, owner, ttl);
  }

  @Override
  public int activePermits(String name) {
    return stores.getFirst().activePermits(name);
  }

  @Override
  public void forceReleaseSemaphore(String name) {
    stores.getFirst().forceReleaseSemaphore(name);
  }

  private static void logFailure(String op, int storeIndex, RuntimeException e) {
    LOG.atWarn()
        .setMessage("cache failover store failed")
        .addKeyValue("operation", op)
        .addKeyValue("store_index", storeIndex)
        .setCause(e)
        .log();
  }
}
