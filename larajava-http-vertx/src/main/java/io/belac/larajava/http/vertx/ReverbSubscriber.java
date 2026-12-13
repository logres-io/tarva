package io.belac.larajava.http.vertx;

import io.belac.larajava.broadcast.BroadcastSubscriber;
import io.vertx.core.Context;
import io.vertx.core.http.ServerWebSocket;

/// Wraps a Vert.x [ServerWebSocket] as a [BroadcastSubscriber], dispatching frame writes back to
/// its Netty event loop.
final class ReverbSubscriber implements BroadcastSubscriber {

  private final String socketId;
  private final ServerWebSocket socket;
  private final Context loop;

  ReverbSubscriber(String socketId, ServerWebSocket socket, Context loop) {
    this.socketId = socketId;
    this.socket = socket;
    this.loop = loop;
  }

  @Override
  public String socketId() {
    return socketId;
  }

  @Override
  public void sendJson(String frameJson) {
    loop.runOnContext(ignored -> {
      if (!socket.isClosed()) {
        socket.writeTextMessage(frameJson);
      }
    });
  }
}
