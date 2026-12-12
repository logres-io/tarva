package io.belac.larajava.queue;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Fluent builder for customizing a single job dispatch (queue, connection, delay, transaction
/// commit behavior).
public final class PendingDispatch {

  private final QueueManager manager;
  private final Object payload;
  private @Nullable String queue;
  private @Nullable String connection;
  private Duration delay = Duration.ZERO;
  private @Nullable Boolean afterCommit;

  PendingDispatch(QueueManager manager, Object payload) {
    this.manager = manager;
    this.payload = payload;
  }

  /// Overrides the target queue for this dispatch.
  public PendingDispatch onQueue(String queue) {
    this.queue = queue;
    return this;
  }

  /// Overrides the target connection/driver for this dispatch.
  public PendingDispatch onConnection(String connection) {
    this.connection = connection;
    return this;
  }

  /// Delays job eligibility by `delay` from dispatch time.
  public PendingDispatch delay(Duration delay) {
    if (delay.isNegative()) {
      throw new IllegalArgumentException("delay must not be negative");
    }
    this.delay = delay;
    return this;
  }

  /// Defers pushing until the outermost database transaction commits (discarding on rollback).
  public PendingDispatch afterCommit() {
    this.afterCommit = Boolean.TRUE;
    return this;
  }

  /// Pushes immediately even when inside an open database transaction.
  public PendingDispatch beforeCommit() {
    this.afterCommit = Boolean.FALSE;
    return this;
  }

  /// Dispatches the job.
  public void dispatch() {
    manager.dispatch(payload, queue, connection, delay, afterCommit);
  }
}
