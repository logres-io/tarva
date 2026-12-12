package io.belac.larajava.redis;

import io.belac.larajava.cache.CacheManager;
import io.belac.larajava.foundation.BootContext;

/// Boots a [CacheManager] with the `redis` store (using `REDIS_CACHE_DB`, default DB 1) plus
/// `memory`, `discard`, and `failover` (`redis,memory` by default).
public final class RedisCache {

  private RedisCache() {}

  public static CacheManager boot(BootContext ctx) {
    RedisClient client = RedisClient.connect(RedisConfig.forCache(ctx.config()));
    ctx.onClose(client::close);
    return bootWith(ctx, client);
  }

  /// Boots a [CacheManager] using an existing [RedisClient] (for example in tests or shared DBs).
  public static CacheManager bootWith(BootContext ctx, RedisClient client) {
    CacheManager manager = CacheManager.base(ctx);
    manager.register("redis", new RedisCacheStore(client, ctx.clock()));
    manager.registerFailover(ctx.config());
    return manager;
  }
}
