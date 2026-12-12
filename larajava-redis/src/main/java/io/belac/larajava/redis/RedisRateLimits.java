package io.belac.larajava.redis;

import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.rate.RateLimiter;

/// Boots a [RateLimiter] backed by [RedisRateLimitStore].
public final class RedisRateLimits {

  private RedisRateLimits() {}

  public static RateLimiter boot(BootContext ctx) {
    RedisClient client = ctx.service(RedisClient.KEY);
    String prefix = ctx.config().string("rate.redis.prefix", "larajava_rl:");
    return new RateLimiter(new RedisRateLimitStore(client, prefix), ctx.clock());
  }
}
