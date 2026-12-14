package dev.seroni.workflow;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Internal non-error control-flow signal thrown when a workflow pauses on a durable timer or
/// external signal.
final class WorkflowSuspendException extends RuntimeException {

  private final @Nullable Instant wakeAt;
  private final @Nullable String waitingForSignal;

  WorkflowSuspendException(@Nullable Instant wakeAt, @Nullable String waitingForSignal) {
    super(null, null, false, false);
    this.wakeAt = wakeAt;
    this.waitingForSignal = waitingForSignal;
  }

  @Nullable Instant wakeAt() {
    return wakeAt;
  }

  @Nullable String waitingForSignal() {
    return waitingForSignal;
  }
}
