package io.belac.larajava.queue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Fluent builder for dispatching a sequential chain of jobs (matching Laravel's `Bus::chain`).
///
/// Each job runs only after the previous job completes without failing; if any step permanently
/// fails, remaining steps are not dispatched and any registered [#onFailure] callback runs.
public final class PendingChain {

  private final QueueManager manager;
  private final List<Object> jobs;
  private @Nullable String queue;
  private @Nullable String connection;
  private Duration delay = Duration.ZERO;
  private @Nullable Boolean afterCommit;
  private @Nullable Consumer<Throwable> failureCallback;

  PendingChain(QueueManager manager, List<?> jobs) {
    this.manager = manager;
    this.jobs = new ArrayList<>(jobs);
  }

  public PendingChain onQueue(String queue) {
    this.queue = queue;
    return this;
  }

  public PendingChain onConnection(String connection) {
    this.connection = connection;
    return this;
  }

  public PendingChain delay(Duration delay) {
    if (delay.isNegative()) {
      throw new IllegalArgumentException("delay must not be negative");
    }
    this.delay = delay;
    return this;
  }

  public PendingChain afterCommit() {
    this.afterCommit = Boolean.TRUE;
    return this;
  }

  public PendingChain beforeCommit() {
    this.afterCommit = Boolean.FALSE;
    return this;
  }

  /// Registers a callback invoked if any job in the chain fails permanently.
  public PendingChain onFailure(Consumer<Throwable> callback) {
    this.failureCallback = callback;
    return this;
  }

  public void dispatch() {
    manager.dispatchChain(jobs, queue, connection, delay, afterCommit, failureCallback);
  }
}
