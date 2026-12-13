package io.belac.larajava.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.broadcast.BroadcastHub;
import io.belac.larajava.broadcast.BroadcastMessage;
import io.belac.larajava.broadcast.BroadcastSubscriber;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class RedisBroadcasterTest {

  @Test
  void fansOutBroadcastsAcrossNodesOverLiveRedisPubSub(@TempDir Path dir) throws Exception {
    try (EphemeralRedis redis = EphemeralRedis.start(dir);
        RedisClient clientA = RedisClient.connect(RedisConfig.fromUrl(redis.url()));
        RedisClient clientB = RedisClient.connect(RedisConfig.fromUrl(redis.url()))) {
      BroadcastHub hubA = new BroadcastHub();
      BroadcastHub hubB = new BroadcastHub();
      try (RedisBroadcaster nodeA = new RedisBroadcaster(clientA, hubA);
          RedisBroadcaster nodeB = new RedisBroadcaster(clientB, hubB)) {
        BlockingQueue<String> receivedOnB = new LinkedBlockingQueue<>();
        BroadcastSubscriber subB = new RecordingBroadcastSubscriber("sock-b", receivedOnB);
        hubB.subscribe("orders", subB);

        nodeA.publish(new BroadcastMessage(
            List.of("orders"), "order.created", Map.of("id", 77), null));

        String frame = receivedOnB.poll(5, TimeUnit.SECONDS);
        assertThat(frame)
            .isNotNull()
            .contains("\"event\":\"order.created\"")
            .contains("\"channel\":\"orders\"")
            .contains("77");
      }
    }
  }
}
