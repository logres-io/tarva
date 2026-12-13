package io.belac.larajava.redis;

import io.belac.larajava.broadcast.BroadcastSubscriber;
import java.util.concurrent.BlockingQueue;

final class RecordingBroadcastSubscriber implements BroadcastSubscriber {

  private final String id;
  private final BlockingQueue<String> inbox;

  RecordingBroadcastSubscriber(String id, BlockingQueue<String> inbox) {
    this.id = id;
    this.inbox = inbox;
  }

  @Override
  public String socketId() {
    return id;
  }

  @Override
  public void sendJson(String frameJson) {
    inbox.add(frameJson);
  }
}
