package dev.seroni.workflow;

/// Lifecycle state of a durable [WorkflowInstance].
public enum WorkflowStatus {
  RUNNING,
  WAITING,
  COMPLETED,
  FAILED,
  CANCELLED
}
