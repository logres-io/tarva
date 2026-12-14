package dev.seroni.workflow;

import org.jspecify.annotations.Nullable;

/// Thrown when a workflow registration, execution, or state transition fails.
public final class WorkflowException extends RuntimeException {

  public WorkflowException(String message) {
    super(message);
  }

  public WorkflowException(String message, @Nullable Throwable cause) {
    super(message, cause);
  }
}
