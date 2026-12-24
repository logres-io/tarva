package dev.tarva.workflow;

import dev.tarva.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Replay-safe execution context passed to a [WorkflowHandler].
///
/// Completed steps are persisted to the [WorkflowStore] and replayed deterministically without
/// re-executing side effects. A step whose server stops before its result is saved runs again, so
/// pass an idempotency key, such as `workflowId()` and the step name, to services that accept one.
///
/// [#sleep] and [#awaitSignal] suspend execution durably until the timer expires or the named signal
/// arrives.
public final class WorkflowContext {

  private final String workflowId;
  private final InstantSource clock;
  private final Map<String, String> completedSteps;
  private final Map<String, String> signals;
  private final WorkflowRun run;

  WorkflowContext(
      String workflowId,
      InstantSource clock,
      Map<String, String> completedSteps,
      Map<String, String> signals,
      WorkflowRun run) {
    this.workflowId = workflowId;
    this.clock = clock;
    this.completedSteps = completedSteps;
    this.signals = signals;
    this.run = run;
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
    run.requireLease();
    Exception lastError = null;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      T result;
      try {
        result = work.run();
        completedSteps.put(stepName, Json.string(result));
      } catch (Exception e) {
        lastError = e;
        continue;
      }
      // Not among the attempts: the work is done, and must not run again if saving that fails.
      run.saveProgress();
      return result;
    }
    throw lastError != null ? lastError : new WorkflowException("step '" + stepName + "' failed");
  }

  /// Executes a void side effect once and records its completion under `stepName`.
  public void step(String stepName, Runnable work) {
    if (completedSteps.containsKey(stepName)) {
      return;
    }
    run.requireLease();
    work.run();
    completedSteps.put(stepName, "true");
    run.saveProgress();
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
      run.saveProgress();
    }
    if (clock.instant().isBefore(wakeAt)) {
      throw new WorkflowSuspendException(wakeAt, null);
    }
    completedSteps.put(doneKey, "true");
    run.saveProgress();
  }

  /// Durably suspends until an external signal named `signalName` is delivered via
  /// `Workflows.signal(...)`, returning its typed payload. Replays return the payload it returned
  /// first, even if the signal is sent again.
  public <T extends @Nullable Object> T awaitSignal(String signalName, Class<T> payloadType) {
    String receivedKey = "__signal:" + signalName;
    if (!completedSteps.containsKey(receivedKey)) {
      if (!signals.containsKey(signalName)) {
        throw new WorkflowSuspendException(null, signalName);
      }
      completedSteps.put(receivedKey, signals.get(signalName));
      run.saveProgress();
    }
    String raw = completedSteps.get(receivedKey);
    if (raw == null || "null".equals(raw)) {
      return null;
    }
    return Json.read(raw.getBytes(StandardCharsets.UTF_8), payloadType);
  }
}
