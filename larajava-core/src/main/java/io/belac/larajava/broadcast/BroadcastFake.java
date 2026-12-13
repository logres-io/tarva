package io.belac.larajava.broadcast;

import io.belac.larajava.foundation.Application;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/// Per-application test fake for broadcasts (matching `EventFake` / `QueueFake`).
public final class BroadcastFake implements AutoCloseable {

  private final BroadcastManager manager;
  private final CopyOnWriteArrayList<BroadcastMessage> recorded = new CopyOnWriteArrayList<>();

  private BroadcastFake(BroadcastManager manager) {
    this.manager = manager;
    manager.installFake(this);
  }

  public static BroadcastFake on(Application app) {
    BroadcastManager[] holder = new BroadcastManager[1];
    app.run(() -> holder[0] = BroadcastManager.KEY.get());
    return new BroadcastFake(holder[0]);
  }

  void record(BroadcastMessage message) {
    recorded.add(message);
  }

  public List<BroadcastMessage> dispatched() {
    return List.copyOf(recorded);
  }

  public List<BroadcastMessage> dispatched(String event) {
    List<BroadcastMessage> out = new ArrayList<>();
    for (BroadcastMessage m : recorded) {
      if (m.event().equals(event)) {
        out.add(m);
      }
    }
    return List.copyOf(out);
  }

  public void assertBroadcast(String event) {
    if (dispatched(event).isEmpty()) {
      throw new AssertionError("Expected broadcast event '" + event + "' was not sent");
    }
  }

  public void assertBroadcast(String event, Predicate<BroadcastMessage> predicate) {
    for (BroadcastMessage m : dispatched(event)) {
      if (predicate.test(m)) {
        return;
      }
    }
    throw new AssertionError("Expected broadcast event '" + event + "' matching predicate was not sent");
  }

  public void assertBroadcastOn(String channel, String event) {
    assertBroadcast(event, m -> m.channels().contains(channel));
  }

  public void assertNotBroadcast(String event) {
    if (!dispatched(event).isEmpty()) {
      throw new AssertionError("Unexpected broadcast event '" + event + "' was sent");
    }
  }

  public void assertNothingBroadcast() {
    if (!recorded.isEmpty()) {
      throw new AssertionError(
          "Expected no broadcasts, but " + recorded.size() + " were sent");
    }
  }

  @Override
  public void close() {
    manager.clearFake(this);
  }
}
