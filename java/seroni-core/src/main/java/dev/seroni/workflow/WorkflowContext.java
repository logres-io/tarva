package dev.seroni.workflow;

import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Replay-safe execution context passed to a [WorkflowHandler].
///
/// Completed steps are persisted to the [WorkflowStore] and replayed deterministically without
/// re-executing side effects; [#sleep] and [#awaitSignal] suspend execution durably until the timer
/// expires or the named signal arrives.
public final class WorkflowContext {

  private final String workflowId;
  private final InstantSource clock;
  private final Map<String, String> completedSteps;
  private final Map<String, String> signals;
  private final Runnable persistHook;

  WorkflowContext(
      String workflowId,
      InstantSource clock,
      Map<String, String> completedSteps,
      Map<String, String> signals,
      Runnable persistHook) {
    this.workflowId = workflowId;
    this.clock = clock;
    this.completedSteps = completedSteps;
    this.signals = signals;
    this.persistHook = persistHook;
  }

  public String workflowId() {
    return workflowId;
  }

  public Instant now() {
    return clock.instant();
  }

  /// Executes `work` once and memoizes its JSON result under `stepName` across replays.
  public <T extends @Nullable Object> T step(
      String stepName, Class<T> resultType, WorkflowStep<T> work) throws Exception {
    return step(stepName, resultType, 1, work);
  }

  /// Executes `work` with up to `maxAttempts` retries and memoizes its JSON result under `stepName`.
  public <T extends @Nullable Object> T step(
      String stepName, Class<T> resultType, int maxAttempts, WorkflowStep<T> work)
      throws Exception {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be >= 1");
    }
    if (completedSteps.containsKey(stepName)) {
      String cached = completedSteps.get(stepName);
      if ("null".equals(cached)) {
        return null;
      }
      return Json.read(cached.getBytes(StandardCharsets.UTF_8), resultType);
    }
    Exception lastError = null;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        T result = work.run();
        completedSteps.put(stepName, Json.string(result));
        persistHook.run();
        return result;
      } catch (Exception e) {
        lastError = e;
      }
    }
    throw lastError != null ? lastError : new WorkflowException("step '" + stepName + "' failed");
  }

  /// Executes a void side effect once and records its completion under `stepName`.
  public void step(String stepName, Runnable work) {
    if (completedSteps.containsKey(stepName)) {
      return;
    }
    work.run();
    completedSteps.put(stepName, "true");
    persistHook.run();
  }

  /// Durably pauses the workflow until `duration` has elapsed from the first time `timerName` is
  /// reached. Subsequent replays resume past this call once `clock.instant() >= wakeAt`.
  public void sleep(String timerName, Duration duration) {
    if (duration.isNegative()) {
      throw new IllegalArgumentException("sleep duration must not be negative");
    }
    String doneKey = "__timer_done:" + timerName;
    if (completedSteps.containsKey(doneKey)) {
      return;
    }
    String targetKey = "__timer_at:" + timerName;
    Instant wakeAt;
    if (completedSteps.containsKey(targetKey)) {
      wakeAt = Instant.parse(completedSteps.get(targetKey));
    } else {
      wakeAt = clock.instant().plus(duration);
      completedSteps.put(targetKey, wakeAt.toString());
      persistHook.run();
    }
    if (clock.instant().isBefore(wakeAt)) {
      throw new WorkflowSuspendException(wakeAt, null);
    }
    completedSteps.put(doneKey, "true");
    persistHook.run();
  }

  /// Durably suspends until an external signal named `signalName` is delivered via
  /// `Workflows.signal(...)`, returning its typed payload.
  public <T extends @Nullable Object> T awaitSignal(String signalName, Class<T> payloadType) {
    if (!signals.containsKey(signalName)) {
      throw new WorkflowSuspendException(null, signalName);
    }
    String raw = signals.get(signalName);
    if (raw == null || "null".equals(raw)) {
      return null;
    }
    return Json.read(raw.getBytes(StandardCharsets.UTF_8), payloadType);
  }

  Map<String, String> snapshotSteps() {
    return new LinkedHashMap<>(completedSteps);
  }

  Map<String, String> snapshotSignals() {
    return new LinkedHashMap<>(signals);
  }
}
