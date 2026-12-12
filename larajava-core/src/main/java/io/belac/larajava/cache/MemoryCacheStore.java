package io.belac.larajava.cache;

import io.belac.larajava.foundation.Lottery;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.InstantSource;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Process-local in-memory [CacheStore] driven by an injected [InstantSource] clock.
public final class MemoryCacheStore implements CacheStore {

  private static final Lottery GC = Lottery.odds(2, 100);

  private final InstantSource clock;
  private final ConcurrentHashMap<String, MemoryCacheEntry> entries = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, MemoryLockEntry> locks = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, java.util.HashMap<String, Long>> semaphores =
      new ConcurrentHashMap<>();

  public MemoryCacheStore(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public @Nullable byte[] get(String key) {
    long now = nowMs();
    MemoryCacheEntry entry = entries.get(key);
    if (entry == null) {
      return null;
    }
    if (entry.expiresAtMs() <= now) {
      entries.remove(key, entry);
      return null;
    }
    return entry.value();
  }

  @Override
  public void put(String key, byte[] value, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    if (ttl.isZero() || ttl.isNegative()) {
      entries.remove(key);
      return;
    }
    entries.put(key, new MemoryCacheEntry(value, now + ttl.toMillis()));
  }

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    if (ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    boolean[] added = new boolean[1];
    entries.compute(key, (k, existing) -> {
      if (existing == null || existing.expiresAtMs() <= now) {
        added[0] = true;
        return new MemoryCacheEntry(value, now + ttl.toMillis());
      }
      return existing;
    });
    return added[0];
  }

  @Override
  public boolean touch(String key, Duration ttl) {
    long now = nowMs();
    boolean[] touched = new boolean[1];
    entries.computeIfPresent(key, (k, existing) -> {
      if (existing.expiresAtMs() <= now) {
        return null;
      }
      touched[0] = true;
      return new MemoryCacheEntry(existing.value(), now + ttl.toMillis());
    });
    return touched[0];
  }

  @Override
  public @Nullable Long increment(String key, long by) {
    long now = nowMs();
    @Nullable Long[] result = new Long[1];
    entries.computeIfPresent(key, (k, existing) -> {
      if (existing.expiresAtMs() <= now) {
        return null;
      }
      long current = parseLong(existing.value(), key);
      long next = current + by;
      result[0] = next;
      return new MemoryCacheEntry(Long.toString(next).getBytes(StandardCharsets.UTF_8), existing.expiresAtMs());
    });
    return result[0];
  }

  @Override
  public long incrementOrAdd(String key, long by, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    long[] result = new long[1];
    entries.compute(key, (k, existing) -> {
      if (existing == null || existing.expiresAtMs() <= now) {
        result[0] = by;
        return new MemoryCacheEntry(
            Long.toString(by).getBytes(StandardCharsets.UTF_8), now + ttl.toMillis());
      }
      long next = parseLong(existing.value(), key) + by;
      result[0] = next;
      return new MemoryCacheEntry(
          Long.toString(next).getBytes(StandardCharsets.UTF_8), existing.expiresAtMs());
    });
    return result[0];
  }

  @Override
  public void forget(String key) {
    entries.remove(key);
  }

  @Override
  public void flush() {
    entries.clear();
  }

  @Override
  public long prune() {
    long now = nowMs();
    long[] removed = new long[1];
    entries.entrySet().removeIf(e -> {
      if (e.getValue().expiresAtMs() <= now) {
        removed[0]++;
        return true;
      }
      return false;
    });
    locks.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= now);
    for (String semName : semaphores.keySet()) {
      semaphores.computeIfPresent(semName, (k, holders) -> {
        holders.entrySet().removeIf(h -> h.getValue() <= now);
        return holders.isEmpty() ? null : holders;
      });
    }
    return removed[0];
  }

  @Override
  public boolean acquireLock(String name, String owner, Duration ttl) {
    long now = nowMs();
    boolean[] acquired = new boolean[1];
    locks.compute(name, (k, existing) -> {
      if (existing == null || existing.expiresAtMs() <= now) {
        acquired[0] = true;
        return new MemoryLockEntry(owner, now + ttl.toMillis());
      }
      return existing;
    });
    return acquired[0];
  }

  @Override
  public boolean releaseLock(String name, String owner) {
    boolean[] released = new boolean[1];
    locks.computeIfPresent(name, (k, existing) -> {
      if (existing.owner().equals(owner)) {
        released[0] = true;
        return null;
      }
      return existing;
    });
    return released[0];
  }

  @Override
  public boolean refreshLock(String name, String owner, Duration ttl) {
    long now = nowMs();
    boolean[] refreshed = new boolean[1];
    locks.compute(name, (k, existing) -> {
      if (existing == null || existing.expiresAtMs() <= now || existing.owner().equals(owner)) {
        refreshed[0] = true;
        return new MemoryLockEntry(owner, now + ttl.toMillis());
      }
      return existing;
    });
    return refreshed[0];
  }

  @Override
  public void forceReleaseLock(String name) {
    locks.remove(name);
  }

  @Override
  public @Nullable String lockOwner(String name) {
    long now = nowMs();
    MemoryLockEntry entry = locks.get(name);
    if (entry == null || entry.expiresAtMs() <= now) {
      return null;
    }
    return entry.owner();
  }

  @Override
  public boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl) {
    if (maxPermits <= 0 || ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    long now = nowMs();
    long expires = now + ttl.toMillis();
    boolean[] acquired = new boolean[1];
    semaphores.compute(name, (k, existing) -> {
      java.util.HashMap<String, Long> holders =
          existing != null ? existing : new java.util.HashMap<>(Math.min(maxPermits, 16));
      holders.entrySet().removeIf(h -> h.getValue() <= now);
      if (holders.containsKey(owner)) {
        holders.put(owner, expires);
        acquired[0] = true;
      } else if (holders.size() < maxPermits) {
        holders.put(owner, expires);
        acquired[0] = true;
      }
      return holders.isEmpty() ? null : holders;
    });
    return acquired[0];
  }

  @Override
  public boolean releasePermit(String name, String owner) {
    boolean[] released = new boolean[1];
    semaphores.computeIfPresent(name, (k, holders) -> {
      if (holders.remove(owner) != null) {
        released[0] = true;
      }
      return holders.isEmpty() ? null : holders;
    });
    return released[0];
  }

  @Override
  public boolean refreshPermit(String name, String owner, Duration ttl) {
    if (ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    long now = nowMs();
    long expires = now + ttl.toMillis();
    boolean[] refreshed = new boolean[1];
    semaphores.computeIfPresent(name, (k, holders) -> {
      holders.entrySet().removeIf(h -> h.getValue() <= now);
      if (holders.containsKey(owner)) {
        holders.put(owner, expires);
        refreshed[0] = true;
      }
      return holders.isEmpty() ? null : holders;
    });
    return refreshed[0];
  }

  @Override
  public int activePermits(String name) {
    long now = nowMs();
    int[] count = new int[1];
    semaphores.computeIfPresent(name, (k, holders) -> {
      holders.entrySet().removeIf(h -> h.getValue() <= now);
      count[0] = holders.size();
      return holders.isEmpty() ? null : holders;
    });
    return count[0];
  }

  @Override
  public void forceReleaseSemaphore(String name) {
    semaphores.remove(name);
  }

  private void maybePrune(long now) {
    if (GC.wins()) {
      entries.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= now);
    }
  }

  private long nowMs() {
    return clock.instant().toEpochMilli();
  }

  private static long parseLong(byte[] bytes, String key) {
    try {
      return Long.parseLong(new String(bytes, StandardCharsets.UTF_8).strip());
    } catch (NumberFormatException e) {
      throw new CacheException("cache key '" + key + "' is not an integer counter", e);
    }
  }
}
