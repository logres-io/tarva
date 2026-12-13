package io.belac.larajava.broadcast;

import io.belac.larajava.http.Handler;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Static facade for broadcasting WebSocket events and registering channel authorizers.
public final class Broadcast {

  private Broadcast() {}

  public static BroadcastManager manager() {
    return BroadcastManager.KEY.get();
  }

  public static BroadcastHub hub() {
    return BroadcastManager.KEY.get().hub();
  }

  /// Registers an authorization callback for private or presence channels matching `pattern`.
  public static void channel(String pattern, ChannelAuthorizer authorizer) {
    BroadcastManager.KEY.get().channel(pattern, authorizer);
  }

  /// Broadcasts `event` to its declared channels (waiting for DB commit unless immediate).
  public static void send(ShouldBroadcast event) {
    BroadcastManager.KEY.get().send(event);
  }

  /// Broadcasts `event` to all subscribers except `exceptSocketId`.
  public static void toOthers(String exceptSocketId, ShouldBroadcast event) {
    BroadcastManager.KEY.get().send(event, exceptSocketId);
  }

  /// Broadcasts an ad-hoc event name and payload to `channels`.
  public static void send(
      List<Channel> channels, String event, Map<String, @Nullable Object> data) {
    List<String> names = new ArrayList<>(channels.size());
    for (Channel c : channels) {
      names.add(c.name());
    }
    BroadcastManager.KEY.get().publish(new BroadcastMessage(names, event, data, null), false);
  }

  /// HTTP handler for `POST /broadcasting/auth`.
  public static Handler authHandler() {
    return request -> BroadcastManager.KEY.get().authorizeRequest(request);
  }
}
