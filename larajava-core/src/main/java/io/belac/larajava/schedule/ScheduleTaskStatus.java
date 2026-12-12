package io.belac.larajava.schedule;

/// Outcome status of evaluating a single [ScheduledTask] during a scheduler tick.
public enum ScheduleTaskStatus {
  RAN,
  RUNNING_IN_BACKGROUND,
  SKIPPED_NOT_DUE,
  SKIPPED_FILTER,
  SKIPPED_OVERLAP,
  SKIPPED_OTHER_SERVER,
  FAILED
}
