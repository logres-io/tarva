package dev.seroni.workflow;

import dev.seroni.ValueBased;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Immutable persisted state snapshot of a durable workflow execution.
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
    Instant updatedAt) {

  public WorkflowInstance {
    completedSteps = Collections.unmodifiableMap(new LinkedHashMap<>(completedSteps));
    signals = Collections.unmodifiableMap(new LinkedHashMap<>(signals));
  }
}
