package io.belac.larajava.queue;

import java.time.Duration;

/// Static facade forwarding to the active [QueueManager], matching Laravel's `Queue::` facade.
public final class Queue {

  private Queue() {}

  /// Dispatches `payload` using its registered defaults (or app defaults).
  public static void dispatch(Object payload) {
    QueueManager.KEY.get().dispatch(payload);
  }

  /// Executes `payload` synchronously right now in the caller's scope.
  public static void dispatchSync(Object payload) {
    QueueManager.KEY.get().dispatchSync(payload);
  }

  /// Dispatches `payload` to become eligible after `delay`.
  public static void dispatchAfter(Duration delay, Object payload) {
    QueueManager.KEY.get().dispatchAfter(delay, payload);
  }

  /// Returns a fluent [PendingDispatch] to customize queue, connection, delay, or commit deferral.
  public static PendingDispatch of(Object payload) {
    return QueueManager.KEY.get().of(payload);
  }

  /// Returns the size of `queue` on the default queue connection.
  public static long size(String queue) {
    return QueueManager.KEY.get().driver().size(queue);
  }

  /// Returns the default [QueueDriver].
  public static QueueDriver driver() {
    return QueueManager.KEY.get().driver();
  }

  /// Returns the named [QueueDriver].
  public static QueueDriver driver(String connection) {
    return QueueManager.KEY.get().driver(connection);
  }
}
