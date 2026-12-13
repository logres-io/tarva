package io.belac.larajava.broadcast;

/// No-op broadcaster discarding all messages (`BROADCAST_CONNECTION=null`).
public final class DiscardBroadcaster implements Broadcaster {

  public static final DiscardBroadcaster INSTANCE = new DiscardBroadcaster();

  private DiscardBroadcaster() {}

  @Override
  public void publish(BroadcastMessage message) {}
}
