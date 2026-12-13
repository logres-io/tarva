package io.belac.larajava.queue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Fluent builder for dispatching a batch of parallel jobs with completion callbacks (matching
/// Laravel's `Bus::batch`).
public final class PendingBatch {

  private final QueueManager manager;
  private final List<Object> jobs;
  private String name = "";
  private boolean allowFailures;
  private @Nullable String queue;
  private @Nullable String connection;
  private final List<Consumer<Batch>> thenCallbacks = new ArrayList<>();
  private final List<BiConsumer<Batch, Throwable>> failureCallbacks = new ArrayList<>();
  private final List<Consumer<Batch>> finallyCallbacks = new ArrayList<>();
  private final List<Consumer<Batch>> progressCallbacks = new ArrayList<>();

  PendingBatch(QueueManager manager, List<?> jobs) {
    this.manager = manager;
    this.jobs = new ArrayList<>(jobs);
  }

  public PendingBatch name(String name) {
    this.name = name;
    return this;
  }

  public PendingBatch allowFailures() {
    this.allowFailures = true;
    return this;
  }

  public PendingBatch allowFailures(boolean allow) {
    this.allowFailures = allow;
    return this;
  }

  public PendingBatch onQueue(String queue) {
    this.queue = queue;
    return this;
  }

  public PendingBatch onConnection(String connection) {
    this.connection = connection;
    return this;
  }

  /// Invoked when every job in the batch completes without error.
  public PendingBatch then(Consumer<Batch> callback) {
    thenCallbacks.add(callback);
    return this;
  }

  /// Invoked when a job in the batch fails (matching Laravel's `catch`).
  public PendingBatch onFailure(BiConsumer<Batch, Throwable> callback) {
    failureCallbacks.add(callback);
    return this;
  }

  /// Invoked when the batch finishes regardless of success or failure (matching Laravel's `finally`).
  public PendingBatch finallyDo(Consumer<Batch> callback) {
    finallyCallbacks.add(callback);
    return this;
  }

  /// Invoked after each job in the batch completes.
  public PendingBatch progress(Consumer<Batch> callback) {
    progressCallbacks.add(callback);
    return this;
  }

  public Batch dispatch() {
    BatchCallbacks callbacks =
        new BatchCallbacks(thenCallbacks, failureCallbacks, finallyCallbacks, progressCallbacks);
    return manager.dispatchBatch(name, jobs, allowFailures, queue, connection, callbacks);
  }
}
