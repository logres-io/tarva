package io.belac.larajava.queue;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Fluent builder for configuring a job registration on [QueueManagerBuilder].
public final class JobDefinitionBuilder<P> {

  private final Class<P> payloadType;
  private String name;
  private @Nullable String queue;
  private @Nullable String connection;
  private int maxAttempts = 3;
  private int maxExceptions = 0;
  private Backoff backoff = Backoff.none();
  private @Nullable Duration retryUntil;
  private @Nullable Boolean afterCommit;
  private @Nullable JobHandler<P> handler;
  private @Nullable JobFailureHandler<P> failureHandler;

  JobDefinitionBuilder(Class<P> payloadType) {
    this.payloadType = payloadType;
    this.name = payloadType.getName();
  }

  /// Sets the stable job name serialized in queue payloads (defaults to the payload class name).
  public JobDefinitionBuilder<P> name(String name) {
    this.name = name;
    return this;
  }

  /// Sets the default queue name for this job.
  public JobDefinitionBuilder<P> queue(String queue) {
    this.queue = queue;
    return this;
  }

  /// Sets the default queue connection for this job.
  public JobDefinitionBuilder<P> connection(String connection) {
    this.connection = connection;
    return this;
  }

  /// Sets the maximum number of attempts before failing (default `3`).
  public JobDefinitionBuilder<P> tries(int maxAttempts) {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("tries must be at least 1");
    }
    this.maxAttempts = maxAttempts;
    return this;
  }

  /// Caps the number of uncaught exceptions before failing, separate from rate-limit releases.
  public JobDefinitionBuilder<P> maxExceptions(int maxExceptions) {
    if (maxExceptions < 0) {
      throw new IllegalArgumentException("maxExceptions must not be negative");
    }
    this.maxExceptions = maxExceptions;
    return this;
  }

  /// Sets a retry [Backoff] strategy.
  public JobDefinitionBuilder<P> backoff(Backoff backoff) {
    this.backoff = backoff;
    return this;
  }

  /// Sets a fixed or progressive retry backoff schedule.
  public JobDefinitionBuilder<P> backoff(Duration... delays) {
    this.backoff = delays.length == 1 ? Backoff.fixed(delays[0]) : Backoff.steps(delays);
    return this;
  }

  /// Sets a progressive retry backoff schedule from a list of durations.
  public JobDefinitionBuilder<P> backoff(List<Duration> delays) {
    this.backoff = Backoff.steps(delays);
    return this;
  }

  /// Allows retries until `window` has elapsed since the job was originally dispatched.
  public JobDefinitionBuilder<P> retryUntil(Duration window) {
    if (window.isZero() || window.isNegative()) {
      throw new IllegalArgumentException("retryUntil window must be positive");
    }
    this.retryUntil = window;
    return this;
  }

  /// Explicitly configures whether this job waits for database transaction commit before enqueueing.
  public JobDefinitionBuilder<P> afterCommit(boolean afterCommit) {
    this.afterCommit = afterCommit;
    return this;
  }

  /// Dispatches this job immediately even when inside an open database transaction.
  public JobDefinitionBuilder<P> beforeCommit() {
    this.afterCommit = Boolean.FALSE;
    return this;
  }

  /// Sets the handler executed for each dispatched payload.
  public JobDefinitionBuilder<P> handle(JobHandler<P> handler) {
    this.handler = handler;
    return this;
  }

  /// Sets the callback invoked if this job permanently fails.
  public JobDefinitionBuilder<P> failed(JobFailureHandler<P> failureHandler) {
    this.failureHandler = failureHandler;
    return this;
  }

  JobRegistration<P> build() {
    JobHandler<P> h = handler;
    if (h == null) {
      throw new IllegalStateException(
          "job '" + name + "' (" + payloadType.getName() + ") has no handler configured");
    }
    return new JobRegistration<>(
        name,
        payloadType,
        queue,
        connection,
        maxAttempts,
        maxExceptions,
        backoff,
        retryUntil,
        afterCommit,
        h,
        failureHandler);
  }
}
