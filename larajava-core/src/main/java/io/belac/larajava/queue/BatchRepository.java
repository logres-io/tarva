package io.belac.larajava.queue;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Persistent or in-memory store tracking the state of dispatched [Batch]es.
public interface BatchRepository {

  Batch create(
      String id, String name, int totalJobs, boolean allowFailures, Instant createdAt);

  @Nullable Batch find(String id);

  /// Atomically records one completed job and returns the updated snapshot.
  Batch recordSuccess(String id, Instant now);

  /// Atomically records one permanently failed job and returns the updated snapshot.
  Batch recordFailure(String id, String jobId, Instant now);

  /// Atomically increments total and pending job counts when jobs are added dynamically.
  Batch addJobs(String id, int count);

  /// Marks the batch as cancelled so remaining queued jobs are skipped.
  Batch cancel(String id, Instant now);
}
