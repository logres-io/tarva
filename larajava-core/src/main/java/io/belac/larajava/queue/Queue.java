package io.belac.larajava.queue;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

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

  /// Creates a sequential job chain (matching Laravel's `Bus::chain`).
  public static PendingChain chain(List<?> jobs) {
    return QueueManager.KEY.get().chain(jobs);
  }

  /// Creates a sequential job chain from varargs.
  public static PendingChain chain(Object... jobs) {
    return QueueManager.KEY.get().chain(List.of(jobs));
  }

  /// Creates a parallel job batch with completion callbacks (matching Laravel's `Bus::batch`).
  public static PendingBatch batch(List<?> jobs) {
    return QueueManager.KEY.get().batch(jobs);
  }

  /// Creates a parallel job batch from varargs.
  public static PendingBatch batch(Object... jobs) {
    return QueueManager.KEY.get().batch(List.of(jobs));
  }

  /// Looks up a previously dispatched batch by ID, or `null` if unknown.
  public static @Nullable Batch findBatch(String id) {
    return QueueManager.KEY.get().findBatch(id);
  }

  /// Cancels a running batch so remaining queued jobs are skipped.
  public static Batch cancelBatch(String id) {
    return QueueManager.KEY.get().cancelBatch(id);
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
