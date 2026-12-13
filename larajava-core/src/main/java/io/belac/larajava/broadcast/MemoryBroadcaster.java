package io.belac.larajava.broadcast;

/// In-process broadcaster delivering directly into the node's [BroadcastHub].
public final class MemoryBroadcaster implements Broadcaster {

  private final BroadcastHub hub;

  public MemoryBroadcaster(BroadcastHub hub) {
    this.hub = hub;
  }

  @Override
  public void publish(BroadcastMessage message) {
    hub.deliver(message);
  }
}
