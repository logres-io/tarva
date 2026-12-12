package io.belac.larajava.cache;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;

/// High-level typed cache API over a [CacheStore]: key prefixing, JSON encoding, `remember`,
/// stale-while-revalidate `flexible`, per-request `memo`, counters, and atomic locks.
public final class CacheRepository {

  private static final Logger LOG = LoggerFactory.getLogger(CacheRepository.class);
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Object MEMO_MISS = new Object();

  private final String storeName;
  private final CacheStore store;
  private final String prefix;
  private final InstantSource clock;
  private final boolean memoized;

  public CacheRepository(String storeName, CacheStore store, String prefix, InstantSource clock) {
    this(storeName, store, prefix, clock, false);
  }

  private CacheRepository(
      String storeName, CacheStore store, String prefix, InstantSource clock, boolean memoized) {
    this.storeName = storeName;
    this.store = store;
    this.prefix = prefix;
    this.clock = clock;
    this.memoized = memoized;
  }

  /// A view of this store that memoizes reads in memory for the rest of the current request.
  public CacheRepository memo() {
    return memoized ? this : new CacheRepository(storeName, store, prefix, clock, true);
  }

  public CacheStore store() {
    return store;
  }

  public <T> @Nullable T get(String key, Class<T> type) {
    if (memoized) {
      Map<String, @Nullable Object> m = requestMemo(false);
      if (m != null && m.containsKey(key)) {
        Object cached = m.get(key);
        if (cached == MEMO_MISS) {
          return null;
        }
        if (type.isInstance(cached)) {
          return type.cast(cached);
        }
      }
    }
    byte[] raw = store.get(prefixed(key));
    if (raw == null) {
      logDebug("cache missed", key);
      memoPut(key, MEMO_MISS);
      return null;
    }
    logDebug("cache hit", key);
    T decoded = decode(raw, type, key);
    memoPut(key, decoded);
    return decoded;
  }

  public boolean has(String key) {
    return store.get(prefixed(key)) != null;
  }

  public <T> @Nullable T pull(String key, Class<T> type) {
    T value = get(key, type);
    forget(key);
    return value;
  }

  public <T> Map<String, T> many(Class<T> type, String... keys) {
    Map<String, T> out = new LinkedHashMap<>(keys.length);
    for (String key : keys) {
      T value = get(key, type);
      if (value != null) {
        out.put(key, value);
      }
    }
    return Collections.unmodifiableMap(out);
  }

  public void put(String key, Object value, Duration ttl) {
    store.put(prefixed(key), Json.bytes(value), ttl);
    memoClear(key);
    logDebug("cache written", key);
  }

  public boolean add(String key, Object value, Duration ttl) {
    boolean added = store.add(prefixed(key), Json.bytes(value), ttl);
    if (added) {
      memoClear(key);
      logDebug("cache written", key);
    }
    return added;
  }

  public void putMany(Map<String, ?> values, Duration ttl) {
    for (Map.Entry<String, ?> e : values.entrySet()) {
      put(e.getKey(), e.getValue(), ttl);
    }
  }

  public boolean touch(String key, Duration ttl) {
    return store.touch(prefixed(key), ttl);
  }

  /// Returns the cached value for `key`, or computes and stores it for `ttl`. Treats a decode error
  /// (for example after a record schema change) as a cache miss.
  public <T> T remember(String key, Duration ttl, Class<T> type, Supplier<T> compute) {
    try {
      T existing = get(key, type);
      if (existing != null) {
        return existing;
      }
    } catch (CacheException ignored) {
      // Schema changed: recompute and overwrite.
    }
    T computed = compute.get();
    if (computed != null) {
      put(key, computed, ttl);
    }
    return computed;
  }

  /// Stale-while-revalidate: fresh for `freshTtl`, served stale while refreshing in the background
  /// between `freshTtl` and `staleTtl`, and recomputed inline after `staleTtl`.
  public <T> T flexible(
      String key, Duration freshTtl, Duration staleTtl, Class<T> type, Supplier<T> compute) {
    long nowMs = clock.instant().toEpochMilli();
    byte[] raw = store.get(prefixed(key));
    if (raw != null) {
      try {
        FlexibleEnvelope env = Json.read(raw, FlexibleEnvelope.class);
        T value = Json.read(env.payloadJson().getBytes(StandardCharsets.UTF_8), type);
        if (nowMs >= env.staleAfterMs()) {
          // Stale window: return immediately and refresh in background!
          String refreshLock = "flexible_refresh:" + key;
          if (lock(refreshLock, Duration.ofSeconds(30)).acquire()) {
            Runnable refreshTask = () -> {
              try {
                // Double-check after acquiring lock in case another worker already refreshed.
                byte[] latestRaw = store.get(prefixed(key));
                if (latestRaw != null) {
                  try {
                    FlexibleEnvelope latest = Json.read(latestRaw, FlexibleEnvelope.class);
                    if (clock.instant().toEpochMilli() < latest.staleAfterMs()) {
                      return;
                    }
                  } catch (JacksonException ignored) {
                    // Proceed to recompute.
                  }
                }
                T refreshed = compute.get();
                if (refreshed != null) {
                  storeFlexible(key, refreshed, freshTtl, staleTtl);
                }
              } catch (RuntimeException e) {
                LOG.atWarn()
                    .setMessage("flexible cache background refresh failed")
                    .addKeyValue("key", key)
                    .setCause(e)
                    .log();
              } finally {
                forceReleaseLock(refreshLock);
              }
            };
            if (Current.hasApp()) {
              Current.app().background(refreshTask);
            } else {
              Thread.startVirtualThread(refreshTask);
            }
          }
        }
        return value;
      } catch (JacksonException ignored) {
        // Stale schema: recompute inline.
      }
    }
    T computed = compute.get();
    if (computed != null) {
      storeFlexible(key, computed, freshTtl, staleTtl);
    }
    return computed;
  }

  public @Nullable Long increment(String key, long by) {
    Long next = store.increment(prefixed(key), by);
    if (next != null) {
      memoClear(key);
      logDebug("cache written", key);
    }
    return next;
  }

  public long incrementOrAdd(String key, long by, Duration ttl) {
    long next = store.incrementOrAdd(prefixed(key), by, ttl);
    memoClear(key);
    logDebug("cache written", key);
    return next;
  }

  public void forget(String key) {
    store.forget(prefixed(key));
    memoClear(key);
    logDebug("cache forgotten", key);
  }

  public void flush() {
    store.flush();
    Map<String, @Nullable Object> m = requestMemo(false);
    if (m != null) {
      m.clear();
    }
    LOG.atDebug().setMessage("cache flushed").addKeyValue("store", storeName).log();
  }

  public long prune() {
    return store.prune();
  }

  // ---- Atomic locks ----------------------------------------------------------------------

  public CacheLock lock(String name, Duration ttl) {
    return new CacheLock(store, lockKey(name), name, randomOwner(), ttl);
  }

  public CacheLock restoreLock(String name, String owner) {
    return new CacheLock(store, lockKey(name), name, owner, Duration.ZERO);
  }

  public void forceReleaseLock(String name) {
    store.forceReleaseLock(lockKey(name));
  }

  // ---- Distributed semaphores ------------------------------------------------------------

  public CacheSemaphore semaphore(String name, int maxPermits, Duration ttl) {
    if (maxPermits <= 0) {
      throw new IllegalArgumentException("maxPermits must be positive, got " + maxPermits);
    }
    return new CacheSemaphore(store, semaphoreKey(name), name, randomOwner(), maxPermits, ttl);
  }

  public CacheSemaphore restorePermit(String name, String owner) {
    return new CacheSemaphore(store, semaphoreKey(name), name, owner, 0, Duration.ZERO);
  }

  public void forceReleaseSemaphore(String name) {
    store.forceReleaseSemaphore(semaphoreKey(name));
  }

  private void storeFlexible(String key, Object value, Duration freshTtl, Duration staleTtl) {
    long staleAfterMs = clock.instant().toEpochMilli() + freshTtl.toMillis();
    FlexibleEnvelope env = new FlexibleEnvelope(staleAfterMs, Json.string(value));
    store.put(prefixed(key), Json.bytes(env), staleTtl);
    memoClear(key);
  }

  private String prefixed(String key) {
    return prefix.isEmpty() ? key : prefix + key;
  }

  private String lockKey(String name) {
    return prefix + "lock:" + name;
  }

  private String semaphoreKey(String name) {
    return prefix + "semaphore:" + name;
  }

  private static String randomOwner() {
    byte[] bytes = new byte[18];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static <T> T decode(byte[] raw, Class<T> type, String key) {
    try {
      return Json.read(raw, type);
    } catch (JacksonException e) {
      throw new CacheException("failed to decode cached value for key '" + key + "'", e);
    }
  }

  private void logDebug(String message, String key) {
    if (LOG.isDebugEnabled()) {
      LOG.atDebug()
          .setMessage(message)
          .addKeyValue("store", storeName)
          .addKeyValue("key", key)
          .log();
    }
  }

  private String memoAttrKey() {
    return "larajava.cache.memo." + storeName;
  }

  @SuppressWarnings("unchecked")
  private @Nullable Map<String, @Nullable Object> requestMemo(boolean create) {
    if (!Current.inRequest()) {
      return null;
    }
    String attr = memoAttrKey();
    Object existing = Current.attribute(attr);
    if (existing instanceof Map<?, ?> m) {
      return (Map<String, @Nullable Object>) m;
    }
    if (!create) {
      return null;
    }
    Map<String, @Nullable Object> fresh = new HashMap<>(8);
    Current.setAttribute(attr, fresh);
    return fresh;
  }

  private void memoPut(String key, @Nullable Object value) {
    if (!memoized) {
      return;
    }
    Map<String, @Nullable Object> m = requestMemo(true);
    if (m != null) {
      m.put(key, value);
    }
  }

  private void memoClear(String key) {
    Map<String, @Nullable Object> m = requestMemo(false);
    if (m != null) {
      m.remove(key);
    }
  }
}
