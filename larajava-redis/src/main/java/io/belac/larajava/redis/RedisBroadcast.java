package io.belac.larajava.redis;

import io.belac.larajava.broadcast.BroadcastManager;
import io.belac.larajava.foundation.BootContext;

/// Boots [BroadcastManager] with the `redis` Pub/Sub broadcaster registered.
public final class RedisBroadcast {

  private RedisBroadcast() {}

  public static BroadcastManager boot(BootContext ctx) {
    RedisClient existing = ctx.findService(RedisClient.KEY);
    RedisClient client = existing != null ? existing : RedisClient.connect(RedisConfig.from(ctx.config()));
    if (existing == null) {
      ctx.onClose(client::close);
    }
    return bootWith(ctx, client);
  }

  public static BroadcastManager bootWith(BootContext ctx, RedisClient client) {
    BroadcastManager manager = BroadcastManager.boot(ctx);
    manager.registerDriver("redis", new RedisBroadcaster(client, manager.hub()));
    return manager;
  }
}
