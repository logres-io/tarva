package dev.tarva.http.vertx;

import dev.tarva.broadcast.BroadcastHub;
import dev.tarva.broadcast.BroadcastManager;
import dev.tarva.broadcast.BroadcastMessage;
import dev.tarva.broadcast.Channel;
import dev.tarva.broadcast.PresenceMember;
import dev.tarva.json.Json;
import io.vertx.core.Context;
import io.vertx.core.http.ServerWebSocket;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// Pusher Protocol v7 / Laravel Reverb-compatible WebSocket handler mounted at `/app/{appKey}`.
final class ReverbWebSocket {

  private static final AtomicLong SEQUENCE = new AtomicLong(100000L);

  private final BroadcastManager manager;

  ReverbWebSocket(BroadcastManager manager) {
    this.manager = manager;
  }

  void handle(ServerWebSocket ws, Context loop) {
    String path = ws.path();
    String expectedPath = "/app/" + manager.appKey();
    if (!expectedPath.equals(path)) {
      ws.close((short) 4001, "Application does not exist");
      return;
    }
    String socketId = SEQUENCE.incrementAndGet() + "." + ThreadLocalRandom.current().nextInt(100000, 999999);
    ReverbSubscriber subscriber = new ReverbSubscriber(socketId, ws, loop);
    Set<String> subscribed = ConcurrentHashMap.newKeySet();

    sendEvent(ws, "pusher:connection_established", null,
        Map.of("socket_id", socketId, "activity_timeout", 30));

    ws.textMessageHandler(text -> onMessage(ws, subscriber, subscribed, text));
    ws.closeHandler(ignored -> manager.hub().disconnect(subscriber));
    ws.exceptionHandler(ignored -> manager.hub().disconnect(subscriber));
  }

  private void onMessage(
      ServerWebSocket ws,
      ReverbSubscriber subscriber,
      Set<String> subscribed,
      String text) {
    JsonNode root;
    try {
      root = Json.mapper().readTree(text);
    } catch (RuntimeException e) {
      sendError(ws, 4200, "Invalid JSON frame");
      return;
    }
    if (!root.isObject() || !root.has("event")) {
      return;
    }
    String event = root.get("event").stringValue();
    JsonNode dataNode = parseData(root.get("data"));
    switch (event) {
      case "pusher:ping" -> sendEvent(ws, "pusher:pong", null, Map.of());
      case "pusher:subscribe" -> handleSubscribe(ws, subscriber, subscribed, dataNode);
      case "pusher:unsubscribe" -> handleUnsubscribe(subscriber, subscribed, dataNode);
      default -> {
        if (event.startsWith("client-")) {
          handleClientWhisper(root, subscriber, subscribed, event, dataNode);
        }
      }
    }
  }

  private void handleSubscribe(
      ServerWebSocket ws,
      ReverbSubscriber subscriber,
      Set<String> subscribed,
      @Nullable JsonNode data) {
    if (data == null || !data.has("channel")) {
      sendError(ws, 4009, "Missing channel name");
      return;
    }
    String channelName = data.get("channel").stringValue();
    Channel channel = Channel.of(channelName);
    BroadcastHub hub = manager.hub();

    if (channel.isPrivate() || channel.isPresence()) {
      String auth = data.has("auth") && data.get("auth").isString() ? data.get("auth").stringValue() : null;
      String channelData = data.has("channel_data") && data.get("channel_data").isString()
          ? data.get("channel_data").stringValue()
          : null;
      if (!manager.verifyAuth(subscriber.socketId(), channelName, channelData, auth)) {
        sendError(ws, 4009, "Invalid channel authorization signature");
        return;
      }
      if (channel.isPresence()) {
        PresenceMember member = parsePresenceMember(channelData);
        if (member == null) {
          sendError(ws, 4009, "Invalid presence channel_data");
          return;
        }
        subscribed.add(channelName);
        Map<String, Object> snapshot = hub.subscribePresence(channelName, subscriber, member);
        sendEvent(ws, "pusher_internal:subscription_succeeded", channelName, snapshot);
        return;
      }
    }

    subscribed.add(channelName);
    hub.subscribe(channelName, subscriber);
    sendEvent(ws, "pusher_internal:subscription_succeeded", channelName, Map.of());
  }

  private void handleUnsubscribe(
      ReverbSubscriber subscriber, Set<String> subscribed, @Nullable JsonNode data) {
    if (data == null || !data.has("channel")) {
      return;
    }
    String channelName = data.get("channel").stringValue();
    subscribed.remove(channelName);
    manager.hub().unsubscribe(channelName, subscriber);
  }

  private void handleClientWhisper(
      JsonNode root,
      ReverbSubscriber subscriber,
      Set<String> subscribed,
      String event,
      @Nullable JsonNode data) {
    String channelName = root.has("channel") && root.get("channel").isString()
        ? root.get("channel").stringValue()
        : null;
    if (channelName == null || !subscribed.contains(channelName)) {
      return;
    }
    Channel ch = Channel.of(channelName);
    if (!ch.isPrivate() && !ch.isPresence()) {
      return; // Pusher/Reverb permits client whispers only on private/presence channels
    }
    Map<String, @Nullable Object> map = new LinkedHashMap<>();
    if (data != null && data.isObject()) {
      for (Map.Entry<String, JsonNode> e : data.properties()) {
        map.put(e.getKey(), Json.mapper().treeToValue(e.getValue(), Object.class));
      }
    }
    manager.publish(
        new BroadcastMessage(List.of(channelName), event, map, subscriber.socketId()),
        true);
  }

  private static @Nullable JsonNode parseData(@Nullable JsonNode raw) {
    if (raw == null || raw.isNull()) {
      return null;
    }
    if (raw.isString()) {
      try {
        return Json.mapper().readTree(raw.stringValue());
      } catch (RuntimeException e) {
        return null;
      }
    }
    return raw;
  }

  private static @Nullable PresenceMember parsePresenceMember(@Nullable String channelData) {
    if (channelData == null || channelData.isBlank()) {
      return null;
    }
    try {
      JsonNode node = Json.mapper().readTree(channelData);
      if (!node.isObject() || !node.has("user_id")) {
        return null;
      }
      String id = node.get("user_id").asString();
      Map<String, @Nullable Object> info = new LinkedHashMap<>();
      JsonNode infoNode = node.get("user_info");
      if (infoNode != null && infoNode.isObject()) {
        for (Map.Entry<String, JsonNode> e : infoNode.properties()) {
          info.put(e.getKey(), Json.mapper().treeToValue(e.getValue(), Object.class));
        }
      }
      return new PresenceMember(id, info);
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static void sendEvent(
      ServerWebSocket ws, String event, @Nullable String channel, Map<String, ?> data) {
    Map<String, Object> frame = new LinkedHashMap<>(4);
    frame.put("event", event);
    if (channel != null) {
      frame.put("channel", channel);
    }
    frame.put("data", Json.string(data));
    if (!ws.isClosed()) {
      ws.writeTextMessage(Json.string(frame));
    }
  }

  private static void sendError(ServerWebSocket ws, int code, String message) {
    sendEvent(ws, "pusher:error", null, Map.of("code", code, "message", message));
  }
}
