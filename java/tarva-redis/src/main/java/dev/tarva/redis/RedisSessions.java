package dev.tarva.redis;

import dev.tarva.foundation.BootContext;
import dev.tarva.session.SessionConfig;
import dev.tarva.session.SessionManager;

/// Boots [SessionManager] backed by [RedisSessionStore].
public final class RedisSessions {

  private RedisSessions() {}

  public static SessionManager boot(BootContext ctx) {
    RedisClient existing = ctx.findService(RedisClient.KEY);
    RedisClient client = existing != null ? existing : RedisClient.connect(RedisConfig.from(ctx.config()));
    if (existing == null) {
      ctx.onClose(client::close);
    }
    return bootWith(ctx, client);
  }

  public static SessionManager bootWith(BootContext ctx, RedisClient client) {
    return SessionManager.bootWithStore(
        ctx, SessionConfig.from(ctx.config()), new RedisSessionStore(client));
  }
}
