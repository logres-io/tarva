package io.belac.larajava.queue;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Per-execution context bound via [ScopedValue] while a job handler runs. Allows a job to inspect
/// its metadata (attempt count, job ID, queue) or explicitly release or fail itself.
public final class JobContext {

  public static final ScopedValue<JobContext> CURRENT = ScopedValue.newInstance();

  private final String jobId;
  private final String name;
  private final String queue;
  private final int attempts;
  private final int exceptions;
  private final int maxAttempts;
  private final Instant createdAt;
  private final @Nullable Instant retryUntil;

  private boolean released;
  private Duration releaseDelay = Duration.ZERO;
  private @Nullable Throwable failure;

  public JobContext(
      String jobId,
      String name,
      String queue,
      int attempts,
      int exceptions,
      int maxAttempts,
      Instant createdAt,
      @Nullable Instant retryUntil) {
    this.jobId = jobId;
    this.name = name;
    this.queue = queue;
    this.attempts = attempts;
    this.exceptions = exceptions;
    this.maxAttempts = maxAttempts;
    this.createdAt = createdAt;
    this.retryUntil = retryUntil;
  }

  /// Returns the active [JobContext] for the currently executing job.
  public static JobContext current() {
    if (!CURRENT.isBound()) {
      throw new IllegalStateException("no JobContext is bound (not executing inside a job)");
    }
    return CURRENT.get();
  }

  /// Returns `true` when executing inside a job handler.
  public static boolean isBound() {
    return CURRENT.isBound();
  }

  public String jobId() {
    return jobId;
  }

  public String name() {
    return name;
  }

  public String queue() {
    return queue;
  }

  public int attempts() {
    return attempts;
  }

  public int exceptions() {
    return exceptions;
  }

  public int maxAttempts() {
    return maxAttempts;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public @Nullable Instant retryUntil() {
    return retryUntil;
  }

  /// Releases the job back onto the queue immediately after the handler returns.
  public void release() {
    release(Duration.ZERO);
  }

  /// Releases the job back onto the queue after `delay`.
  public void release(Duration delay) {
    if (delay.isNegative()) {
      throw new IllegalArgumentException("release delay must not be negative");
    }
    this.released = true;
    this.releaseDelay = delay;
  }

  /// Marks this job as permanently failed without further retries.
  public void fail(Throwable error) {
    this.failure = error;
  }

  /// Marks this job as permanently failed with the given message.
  public void fail(String message) {
    this.failure = new QueueException(message);
  }

  public boolean isReleased() {
    return released;
  }

  public Duration releaseDelay() {
    return releaseDelay;
  }

  public boolean isFailed() {
    return failure != null;
  }

  public @Nullable Throwable failure() {
    return failure;
  }
}
