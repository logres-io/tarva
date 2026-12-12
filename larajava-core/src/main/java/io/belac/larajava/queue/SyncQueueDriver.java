package io.belac.larajava.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Synchronous queue marker driver. [QueueManager] executes dispatches targeting `"sync"`
/// immediately in-process rather than enqueueing them for an external worker.
public final class SyncQueueDriver implements QueueDriver {

  public static final SyncQueueDriver INSTANCE = new SyncQueueDriver();

  private SyncQueueDriver() {}

  @Override
  public String driverName() {
    return "sync";
  }

  @Override
  public String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    throw new UnsupportedOperationException(
        "sync driver executes jobs inline via QueueManager and does not store queued envelopes");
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
