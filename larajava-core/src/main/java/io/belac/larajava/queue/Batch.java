package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Immutable snapshot of a dispatched job batch (matching Laravel's `Bus::batch` / `Batch`).
@ValueBased
public record Batch(
    String id,
    String name,
    int totalJobs,
    int pendingJobs,
    int failedJobs,
    List<String> failedJobIds,
    boolean allowFailures,
    boolean cancelled,
    Instant createdAt,
    @Nullable Instant cancelledAt,
    @Nullable Instant finishedAt) {

  public Batch {
    failedJobIds = List.copyOf(failedJobIds);
  }

  /// Number of jobs that have finished executing (succeeded or failed).
  public int processedJobs() {
    return Math.max(0, totalJobs - pendingJobs);
  }

  /// Completion percentage from `0` to `100`.
  public int progress() {
    if (totalJobs <= 0) {
      return 100;
    }
    return (int) Math.round((processedJobs() * 100.0) / totalJobs);
  }

  /// Whether all jobs in the batch have completed or the batch has finished.
  public boolean finished() {
    return finishedAt != null;
  }

  /// Whether at least one job in the batch failed.
  public boolean hasFailures() {
    return failedJobs > 0;
  }
}
