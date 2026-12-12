package io.belac.larajava.redis;

import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.queue.QueueDriver;
import io.belac.larajava.queue.QueueManager;
import java.time.InstantSource;

/// Boot helpers wiring [RedisQueueDriver] into [QueueManager].
public final class RedisQueue {

  private RedisQueue() {}

  /// Creates a [RedisQueueDriver] backed by the booted [RedisClient] (or opens one from config if
  /// not already registered) with `REDIS_QUEUE_PREFIX` (default `"queues:"`). Suitable for
  /// `QueueManager.builder().driver("redis", RedisQueue::driver)`.
  public static QueueDriver driver(BootContext ctx) {
    RedisClient client = ctx.findService(RedisClient.KEY);
    if (client == null) {
      client = RedisClient.connect(RedisConfig.from(ctx.config()));
      ctx.onClose(client::close);
    }
    String prefix = ctx.config().string("redis.queue.prefix", RedisQueueDriver.DEFAULT_PREFIX);
    return new RedisQueueDriver(client, ctx.clock(), prefix);
  }

  /// Creates a [RedisQueueDriver] using an explicit [RedisClient].
  public static QueueDriver driver(RedisClient client, InstantSource clock, String prefix) {
    return new RedisQueueDriver(client, clock, prefix);
  }

  /// Convenience boot helper registering `"redis"` alongside built-in queue drivers.
  public static QueueManager boot(BootContext ctx) {
    return QueueManager.builder().driver("redis", RedisQueue::driver).boot().apply(ctx);
  }
}
