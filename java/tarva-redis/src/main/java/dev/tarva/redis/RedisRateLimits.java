package dev.tarva.redis;

import dev.tarva.foundation.BootContext;
import dev.tarva.rate.RateLimiter;

/// Boots a [RateLimiter] backed by [RedisRateLimitStore].
public final class RedisRateLimits {

  private RedisRateLimits() {}

  public static RateLimiter boot(BootContext ctx) {
    RedisClient client = ctx.service(RedisClient.KEY);
    String prefix = ctx.config().string("rate.redis.prefix", "tarva_rl:");
    return new RateLimiter(new RedisRateLimitStore(client, prefix), ctx.clock());
  }
}
