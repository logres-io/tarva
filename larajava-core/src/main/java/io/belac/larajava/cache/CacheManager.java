package io.belac.larajava.cache;

import io.belac.larajava.config.Config;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/// Manages named cache stores (`memory`, `discard`, `database`, `redis`, `failover`, and custom
/// stores), bound via [CacheManager#KEY].
public final class CacheManager {

  public static final ServiceKey<CacheManager> KEY = ServiceKey.create("cache");

  private final String defaultStore;
  private final String prefix;
  private final InstantSource clock;
  private final ConcurrentHashMap<String, CacheRepository> stores = new ConcurrentHashMap<>();

  public CacheManager(String defaultStore, String prefix, InstantSource clock) {
    this.defaultStore = defaultStore;
    this.prefix = prefix;
    this.clock = clock;
  }

  public static CacheManager boot(BootContext ctx) {
    CacheManager manager = base(ctx);
    manager.registerFailover(ctx.config());
    return manager;
  }

  /// Creates a [CacheManager] pre-populated with `memory` and `discard` stores so database/redis
  /// boot helpers can register their stores before wiring `failover`.
  public static CacheManager base(BootContext ctx) {
    Config cfg = ctx.config();
    String defaultStore = cfg.string("cache.store", "memory");
    String defaultPrefix = slug(cfg.appName()) + "_cache_";
    String prefix = cfg.string("cache.prefix", defaultPrefix);
    CacheManager manager = new CacheManager(defaultStore, prefix, ctx.clock());
    manager.register("memory", new MemoryCacheStore(ctx.clock()));
    manager.register("discard", DiscardCacheStore.INSTANCE);
    return manager;
  }

  public CacheManager register(String name, CacheStore store) {
    stores.put(name, new CacheRepository(name, store, prefix, clock));
    return this;
  }

  /// Wires the `failover` store from `CACHE_FAILOVER_STORES` (default `"redis,memory"` when redis
  /// is registered, `"database,memory"` when database is registered, otherwise `"memory"`).
  public CacheManager registerFailover(Config cfg) {
    String fallbackDefault = stores.containsKey("redis")
        ? "redis,memory"
        : (stores.containsKey("database") ? "database,memory" : "memory");
    String raw = cfg.string("cache.failover_stores", fallbackDefault);
    List<CacheStore> chain = new ArrayList<>();
    for (String part : raw.split(",")) {
      String trimmed = part.strip();
      if (!trimmed.isEmpty() && stores.containsKey(trimmed)) {
        chain.add(stores.get(trimmed).store());
      }
    }
    if (!chain.isEmpty()) {
      register("failover", new FailoverCacheStore(chain));
    }
    return this;
  }

  public CacheRepository store() {
    return store(defaultStore);
  }

  public CacheRepository store(String name) {
    CacheRepository repo = stores.get(name);
    if (repo == null) {
      throw new IllegalStateException(
          "cache store '" + name + "' is not configured (available: " + stores.keySet() + ")");
    }
    return repo;
  }

  private static String slug(String name) {
    StringBuilder sb = new StringBuilder(name.length());
    for (int i = 0; i < name.length(); i++) {
      char c = Character.toLowerCase(name.charAt(i));
      sb.append((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') ? c : '_');
    }
    String out = sb.toString();
    return out.isEmpty() ? "larajava" : out;
  }
}
