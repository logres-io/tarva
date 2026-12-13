package io.belac.larajava.broadcast;

import io.belac.larajava.json.Json;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-process pub/sub hub tracking subscribed sockets and presence channel members.
public final class BroadcastHub {

  private final ConcurrentHashMap<String, Set<BroadcastSubscriber>> channels =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, ConcurrentHashMap<String, PresenceMember>> presence =
      new ConcurrentHashMap<>();

  public BroadcastHub() {}

  /// Subscribes `subscriber` to a public or private channel.
  public void subscribe(String channel, BroadcastSubscriber subscriber) {
    channels.computeIfAbsent(channel, k -> ConcurrentHashMap.newKeySet()).add(subscriber);
  }

  /// Subscribes `subscriber` to a presence channel with `member` metadata; returns the current
  /// presence state payload (Pusher format: `{"presence":{"count":N,"ids":[...],"hash":{...}}}`).
  public Map<String, Object> subscribePresence(
      String channel, BroadcastSubscriber subscriber, PresenceMember member) {
    subscribe(channel, subscriber);
    ConcurrentHashMap<String, PresenceMember> members =
        presence.computeIfAbsent(channel, k -> new ConcurrentHashMap<>());
    boolean isNew = members.put(subscriber.socketId(), member) == null;
    if (isNew) {
      Map<String, @Nullable Object> added = new LinkedHashMap<>();
      added.put("id", member.id());
      added.put("info", member.info());
      deliverToChannel(
          channel,
          "pusher_internal:member_added",
          added,
          subscriber.socketId());
    }
    return presenceSnapshot(members);
  }

  /// Removes `subscriber` from `channel` (and notifies presence peers if applicable).
  public void unsubscribe(String channel, BroadcastSubscriber subscriber) {
    Set<BroadcastSubscriber> set = channels.get(channel);
    if (set != null) {
      set.remove(subscriber);
      if (set.isEmpty()) {
        channels.remove(channel, set);
      }
    }
    ConcurrentHashMap<String, PresenceMember> members = presence.get(channel);
    if (members != null) {
      PresenceMember removed = members.remove(subscriber.socketId());
      if (removed != null) {
        Map<String, @Nullable Object> payload = new LinkedHashMap<>();
        payload.put("id", removed.id());
        deliverToChannel(channel, "pusher_internal:member_removed", payload, subscriber.socketId());
      }
      if (members.isEmpty()) {
        presence.remove(channel, members);
      }
    }
  }

  /// Removes `subscriber` from every channel it was subscribed to.
  public void disconnect(BroadcastSubscriber subscriber) {
    for (String channel : channels.keySet()) {
      Set<BroadcastSubscriber> set = channels.get(channel);
      if (set != null && set.contains(subscriber)) {
        unsubscribe(channel, subscriber);
      }
    }
  }

  /// Delivers `message` to every local subscriber on each target channel.
  public void deliver(BroadcastMessage message) {
    for (String channel : message.channels()) {
      deliverToChannel(channel, message.event(), message.data(), message.exceptSocketId());
    }
  }

  /// Delivers a single event frame to all subscribers on `channel` (except `exceptSocketId`).
  public void deliverToChannel(
      String channel,
      String event,
      Map<String, @Nullable Object> data,
      @Nullable String exceptSocketId) {
    Set<BroadcastSubscriber> set = channels.get(channel);
    if (set == null || set.isEmpty()) {
      return;
    }
    Map<String, Object> frame = new LinkedHashMap<>(4);
    frame.put("event", event);
    frame.put("channel", channel);
    frame.put("data", Json.string(data));
    String wire = Json.string(frame);
    for (BroadcastSubscriber sub : set) {
      if (exceptSocketId != null && exceptSocketId.equals(sub.socketId())) {
        continue;
      }
      sub.sendJson(wire);
    }
  }

  public int subscriberCount(String channel) {
    Set<BroadcastSubscriber> set = channels.get(channel);
    return set == null ? 0 : set.size();
  }

  private static Map<String, Object> presenceSnapshot(
      Map<String, PresenceMember> membersBySocket) {
    Map<String, Object> hash = new LinkedHashMap<>();
    for (PresenceMember m : membersBySocket.values()) {
      hash.put(m.id(), m.info());
    }
    Map<String, Object> inner = new LinkedHashMap<>(4);
    inner.put("count", hash.size());
    inner.put("ids", hash.keySet().stream().toList());
    inner.put("hash", hash);
    return Map.of("presence", inner);
  }
}
