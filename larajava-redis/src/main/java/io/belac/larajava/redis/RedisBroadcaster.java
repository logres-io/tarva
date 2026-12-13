package io.belac.larajava.redis;

import io.belac.larajava.broadcast.BroadcastHub;
import io.belac.larajava.broadcast.BroadcastMessage;
import io.belac.larajava.broadcast.Broadcaster;
import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.json.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/// Multi-node Redis Pub/Sub [Broadcaster]: publishes serialized [BroadcastMessage] payloads over
/// Redis `PUBLISH` and runs one virtual-thread `SUBSCRIBE` listener feeding incoming events into
/// the local [BroadcastHub].
public final class RedisBroadcaster implements Broadcaster {

  private static final Logger LOG = LoggerFactory.getLogger(RedisBroadcaster.class);
  private static final byte[] CMD_PUBLISH = "PUBLISH".getBytes(StandardCharsets.UTF_8);
  private static final byte[] CMD_SUBSCRIBE = "SUBSCRIBE".getBytes(StandardCharsets.UTF_8);

  private final RedisClient client;
  private final BroadcastHub hub;
  private final String pubSubChannel;
  private final AtomicBoolean closed = new AtomicBoolean();
  private volatile @Nullable RedisConnection subConn;
  private final CountDownLatch ready = new CountDownLatch(1);

  public RedisBroadcaster(RedisClient client, BroadcastHub hub) {
    this(client, hub, "larajava:broadcast");
  }

  public RedisBroadcaster(RedisClient client, BroadcastHub hub, String pubSubChannel) {
    this.client = client;
    this.hub = hub;
    this.pubSubChannel = pubSubChannel;
    Threads.virtual("redis-broadcast").newThread(this::listenLoop).start();
    try {
      ready.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public void publish(BroadcastMessage message) {
    byte[] payload = Json.bytes(message);
    client.execute(CMD_PUBLISH, pubSubChannel.getBytes(StandardCharsets.UTF_8), payload);
  }

  private void listenLoop() {
    try (RedisConnection conn = RedisConnection.open(client.config())) {
      this.subConn = conn;
      conn.setSoTimeout(0); // block cleanly on virtual thread until message or close()
      conn.send(CMD_SUBSCRIBE, pubSubChannel.getBytes(StandardCharsets.UTF_8));
      ready.countDown();
      while (!closed.get()) {
        RespValue frame = conn.readNext();
        handleFrame(frame);
      }
    } catch (IOException e) {
      if (!closed.get()) {
        LOG.atWarn().setMessage("redis broadcast subscriber stopped").setCause(e).log();
      }
    } finally {
      ready.countDown();
    }
  }

  private void handleFrame(RespValue frame) {
    if (!(frame instanceof RespArray arr) || arr.elements().size() < 3) {
      return;
    }
    String kind = asString(arr.elements().get(0));
    if (!"message".equals(kind)) {
      return;
    }
    String json = asString(arr.elements().get(2));
    if (json == null || json.isBlank()) {
      return;
    }
    try {
      BroadcastMessage msg = decode(json);
      if (msg != null) {
        hub.deliver(msg);
      }
    } catch (RuntimeException e) {
      LOG.atWarn().setMessage("failed to decode broadcast message").setCause(e).log();
    }
  }

  private static @Nullable BroadcastMessage decode(String json) {
    JsonNode root = Json.mapper().readTree(json);
    if (!root.isObject() || !root.has("channels") || !root.has("event")) {
      return null;
    }
    List<String> channels = new ArrayList<>();
    for (JsonNode ch : root.get("channels")) {
      channels.add(ch.stringValue());
    }
    String event = root.get("event").stringValue();
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    JsonNode dataNode = root.get("data");
    if (dataNode != null && dataNode.isObject()) {
      for (Map.Entry<String, JsonNode> e : dataNode.properties()) {
        data.put(e.getKey(), Json.mapper().treeToValue(e.getValue(), Object.class));
      }
    }
    String except = root.has("except_socket_id") && root.get("except_socket_id").isString()
        ? root.get("except_socket_id").stringValue()
        : (root.has("exceptSocketId") && root.get("exceptSocketId").isString()
            ? root.get("exceptSocketId").stringValue()
            : null);
    return new BroadcastMessage(channels, event, data, except);
  }

  private static @Nullable String asString(RespValue v) {
    if (v instanceof RespBulk b) {
      return b.asString();
    }
    if (v instanceof RespSimple s) {
      return s.value();
    }
    return null;
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    RedisConnection c = subConn;
    if (c != null) {
      c.close();
    }
  }
}
