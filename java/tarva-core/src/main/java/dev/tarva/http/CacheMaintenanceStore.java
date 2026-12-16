package dev.tarva.http;

import dev.tarva.cache.CacheStore;
import dev.tarva.json.Json;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/// [MaintenanceStore] backed by a [CacheStore] for multi-replica deployments sharing Redis,
/// Memcached, or a database cache.
public final class CacheMaintenanceStore implements MaintenanceStore {

  public static final String DEFAULT_KEY = "tarva:maintenance:down";
  public static final Duration DEFAULT_TTL = Duration.ofDays(365);

  private final CacheStore cache;
  private final String key;
  private final Duration ttl;

  public CacheMaintenanceStore(CacheStore cache) {
    this(cache, DEFAULT_KEY, DEFAULT_TTL);
  }

  public CacheMaintenanceStore(CacheStore cache, String key) {
    this(cache, key, DEFAULT_TTL);
  }

  public CacheMaintenanceStore(CacheStore cache, String key, Duration ttl) {
    this.cache = Objects.requireNonNull(cache, "cache");
    this.key = Objects.requireNonNull(key, "key");
    if (key.isBlank()) {
      throw new IllegalArgumentException("cache maintenance key must not be blank");
    }
    this.ttl = Objects.requireNonNull(ttl, "ttl");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("cache maintenance ttl must be positive: " + ttl);
    }
  }

  public String key() {
    return key;
  }

  @Override
  public void put(MaintenanceState.Payload payload) {
    Objects.requireNonNull(payload, "payload");
    cache.put(key, Json.bytes(payload), ttl);
  }

  @Override
  public Optional<MaintenanceState.Payload> get() {
    byte[] raw = cache.get(key);
    if (raw == null) {
      return Optional.empty();
    }
    return Optional.of(Json.read(raw, MaintenanceState.Payload.class));
  }

  @Override
  public void delete() {
    cache.forget(key);
  }

  @Override
  public boolean isDown() {
    return cache.get(key) != null;
  }
}
