package io.belac.larajava.schedule;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Summary of a single `schedule:run` evaluation across all registered tasks.
@ValueBased
public record ScheduleRunResult(Instant evaluatedAt, List<ScheduleTaskOutcome> outcomes) {

  public ScheduleRunResult {
    outcomes = List.copyOf(outcomes);
  }

  /// Number of tasks that ran (synchronously or launched in background).
  public int ranCount() {
    int count = 0;
    for (ScheduleTaskOutcome o : outcomes) {
      if (o.status() == ScheduleTaskStatus.RAN
          || o.status() == ScheduleTaskStatus.RUNNING_IN_BACKGROUND) {
        count++;
      }
    }
    return count;
  }

  /// Number of due tasks that were considered (anything other than `SKIPPED_NOT_DUE`).
  public int dueCount() {
    int count = 0;
    for (ScheduleTaskOutcome o : outcomes) {
      if (o.status() != ScheduleTaskStatus.SKIPPED_NOT_DUE) {
        count++;
      }
    }
    return count;
  }

  /// Number of tasks that threw an exception.
  public int failedCount() {
    int count = 0;
    for (ScheduleTaskOutcome o : outcomes) {
      if (o.status() == ScheduleTaskStatus.FAILED) {
        count++;
      }
    }
    return count;
  }

  public boolean hasFailures() {
    return failedCount() > 0;
  }

  public @Nullable ScheduleTaskOutcome outcome(String taskName) {
    for (ScheduleTaskOutcome o : outcomes) {
      if (o.name().equals(taskName)) {
        return o;
      }
    }
    return null;
  }
}
