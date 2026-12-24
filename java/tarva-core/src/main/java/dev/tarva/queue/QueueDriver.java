package dev.tarva.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Backend storage driver for queued jobs and failed-job records (e.g. `sync`, `memory`,
/// `discard`, `database`, `redis`).
public interface QueueDriver {

  /// Driver identifier (e.g. `"sync"`, `"memory"`, `"database"`, `"redis"`).
  String driverName();

  /// Enqueues a serialized job envelope onto `queue`, becoming eligible at `availableAt`. Returns
  /// the driver-assigned job ID.
  String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil);

  /// Atomically claims the next due job on `queue` (or reclaims a job whose reservation expired
  /// after `retryAfter`), increments its `attempts`, and returns it; or `null` if none is ready.
  @Nullable QueuedJob pop(String queue, Duration retryAfter);

  /// Acknowledges successful processing and permanently deletes the job from the queue.
  void delete(QueuedJob job);

  /// Releases a claimed job back onto its queue to become available again after `delay`.
  void release(QueuedJob job, Duration delay, int exceptions);

  /// Marks a claimed job as permanently failed, removing it from the active queue and storing a
  /// [FailedJob] record.
  void fail(QueuedJob job, Throwable error);

  /// Stores a failed job of another connection, so that this driver can keep the failures of one that
  /// has no place for them: see [SqsQueueDriver#failedJobsIn(QueueDriver)].
  default void recordFailed(FailedJob job) {
    throw new UnsupportedOperationException(driverName() + " cannot store failed jobs");
  }

  /// Returns the number of pending, delayed, and reserved jobs currently on `queue`.
  long size(String queue);

  /// Deletes all pending, delayed, and reserved jobs on `queue`.
  void clear(String queue);

  /// Returns recorded failed jobs, newest first.
  List<FailedJob> failedJobs();

  /// Looks up a single failed job by UUID, or `null` if not found.
  @Nullable FailedJob findFailed(String uuid);

  /// Re-enqueues a failed job (resetting attempts and exceptions) and removes it from failed jobs.
  /// Returns `true` if the failed job existed.
  boolean retryFailed(String uuid);

  /// Deletes a single failed job by UUID. Returns `true` if it existed.
  boolean forgetFailed(String uuid);

  /// Deletes all recorded failed jobs and returns the number removed.
  long flushFailed();
}
