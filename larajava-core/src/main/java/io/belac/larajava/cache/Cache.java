package io.belac.larajava.cache;

import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/// Static entry point to the application's [CacheManager], matching Laravel's `Cache::` and Go's
/// `cache.*`.
public final class Cache {

  private Cache() {}

  public static CacheRepository store() {
    return CacheManager.KEY.get().store();
  }

  public static CacheRepository use(String name) {
    return CacheManager.KEY.get().store(name);
  }

  public static CacheRepository memo() {
    return store().memo();
  }

  public static <T> @Nullable T get(String key, Class<T> type) {
    return store().get(key, type);
  }

  public static boolean has(String key) {
    return store().has(key);
  }

  public static <T> @Nullable T pull(String key, Class<T> type) {
    return store().pull(key, type);
  }

  public static <T> Map<String, T> many(Class<T> type, String... keys) {
    return store().many(type, keys);
  }

  public static void put(String key, Object value, Duration ttl) {
    store().put(key, value, ttl);
  }

  public static boolean add(String key, Object value, Duration ttl) {
    return store().add(key, value, ttl);
  }

  public static void putMany(Map<String, ?> values, Duration ttl) {
    store().putMany(values, ttl);
  }

  public static boolean touch(String key, Duration ttl) {
    return store().touch(key, ttl);
  }

  public static <T> T remember(String key, Duration ttl, Class<T> type, Supplier<T> compute) {
    return store().remember(key, ttl, type, compute);
  }

  public static <T> T flexible(
      String key, Duration freshTtl, Duration staleTtl, Class<T> type, Supplier<T> compute) {
    return store().flexible(key, freshTtl, staleTtl, type, compute);
  }

  public static @Nullable Long increment(String key, long by) {
    return store().increment(key, by);
  }

  public static long incrementOrAdd(String key, long by, Duration ttl) {
    return store().incrementOrAdd(key, by, ttl);
  }

  public static void forget(String key) {
    store().forget(key);
  }

  public static void flush() {
    store().flush();
  }

  public static long prune() {
    return store().prune();
  }

  public static CacheLock lock(String name, Duration ttl) {
    return store().lock(name, ttl);
  }

  public static CacheLock restoreLock(String name, String owner) {
    return store().restoreLock(name, owner);
  }

  public static void forceReleaseLock(String name) {
    store().forceReleaseLock(name);
  }

  public static CacheSemaphore semaphore(String name, int maxPermits, Duration ttl) {
    return store().semaphore(name, maxPermits, ttl);
  }

  public static CacheSemaphore restorePermit(String name, String owner) {
    return store().restorePermit(name, owner);
  }

  public static void forceReleaseSemaphore(String name) {
    store().forceReleaseSemaphore(name);
  }
}
