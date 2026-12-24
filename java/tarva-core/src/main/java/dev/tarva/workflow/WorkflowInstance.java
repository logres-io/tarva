package dev.tarva.workflow;

import dev.tarva.ValueBased;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Immutable persisted state snapshot of a durable workflow execution.
///
/// `version` goes up by one with each save. While a server runs the workflow, `runner` identifies
/// that run and `leaseUntil` is when others may assume it has stopped.
@ValueBased
public record WorkflowInstance(
    String id,
    String name,
    WorkflowStatus status,
    String inputJson,
    @Nullable String outputJson,
    @Nullable String error,
    @Nullable Instant wakeAt,
    @Nullable String waitingForSignal,
    Map<String, String> completedSteps,
    Map<String, String> signals,
    Instant createdAt,
    Instant updatedAt,
    long version,
    @Nullable String runner,
    @Nullable Instant leaseUntil) {

  public WorkflowInstance {
    completedSteps = Collections.unmodifiableMap(new LinkedHashMap<>(completedSteps));
    signals = Collections.unmodifiableMap(new LinkedHashMap<>(signals));
  }

  /// A first version that no server is running.
  public WorkflowInstance(
      String id,
      String name,
      WorkflowStatus status,
      String inputJson,
      @Nullable String outputJson,
      @Nullable String error,
      @Nullable Instant wakeAt,
      @Nullable String waitingForSignal,
      Map<String, String> completedSteps,
      Map<String, String> signals,
      Instant createdAt,
      Instant updatedAt) {
    this(
        id, name, status, inputJson, outputJson, error, wakeAt, waitingForSignal, completedSteps,
        signals, createdAt, updatedAt, 1, null, null);
  }

  boolean isFinished() {
    return status == WorkflowStatus.COMPLETED || status == WorkflowStatus.CANCELLED;
  }

  boolean isLeased(Instant now) {
    return runner != null && leaseUntil != null && leaseUntil.isAfter(now);
  }

  WorkflowInstance withLease(@Nullable String newRunner, @Nullable Instant until) {
    return new WorkflowInstance(
        id, name, status, inputJson, outputJson, error, wakeAt, waitingForSignal, completedSteps,
        signals, createdAt, updatedAt, version, newRunner, until);
  }

  WorkflowInstance withSignal(String signalName, String payloadJson) {
    Map<String, String> next = new LinkedHashMap<>(signals);
    next.put(signalName, payloadJson);
    return new WorkflowInstance(
        id, name, status, inputJson, outputJson, error, wakeAt, waitingForSignal, completedSteps,
        next, createdAt, updatedAt, version, runner, leaseUntil);
  }

  WorkflowInstance nextVersion(Instant now) {
    return new WorkflowInstance(
        id, name, status, inputJson, outputJson, error, wakeAt, waitingForSignal, completedSteps,
        signals, createdAt, now, version + 1, runner, leaseUntil);
  }
}
