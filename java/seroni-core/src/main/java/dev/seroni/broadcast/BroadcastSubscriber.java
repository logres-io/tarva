package dev.seroni.broadcast;

/// Connected WebSocket (or in-process) subscriber registered in [BroadcastHub].
public interface BroadcastSubscriber {

  String socketId();

  void sendJson(String frameJson);
}
