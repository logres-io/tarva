package io.belac.larajava.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// No-op queue driver that silently discards every dispatched job (matching Laravel's `null`
/// queue connection).
public final class DiscardQueueDriver implements QueueDriver {

  public static final DiscardQueueDriver INSTANCE = new DiscardQueueDriver();

  private DiscardQueueDriver() {}

  @Override
  public String driverName() {
    return "discard";
  }

  @Override
  public String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    return UUID.randomUUID().toString();
  }

  @Override
  public @Nullable QueuedJob pop(String queue, Duration retryAfter) {
    return null;
  }

  @Override
  public void delete(QueuedJob job) {}

  @Override
  public void release(QueuedJob job, Duration delay, int exceptions) {}

  @Override
  public void fail(QueuedJob job, Throwable error) {}

  @Override
  public long size(String queue) {
    return 0L;
  }

  @Override
  public void clear(String queue) {}

  @Override
  public List<FailedJob> failedJobs() {
    return List.of();
  }

  @Override
  public @Nullable FailedJob findFailed(String uuid) {
    return null;
  }

  @Override
  public boolean retryFailed(String uuid) {
    return false;
  }

  @Override
  public boolean forgetFailed(String uuid) {
    return false;
  }

  @Override
  public long flushFailed() {
    return 0L;
  }
}
