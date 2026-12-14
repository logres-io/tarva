package dev.seroni.workflow;

import dev.seroni.foundation.BootContext;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Durable deterministic-replay workflow engine (matching Laravel Go/Rust workflows). Bound via
/// [WorkflowEngine#KEY].
public final class WorkflowEngine {

  public static final ServiceKey<WorkflowEngine> KEY = ServiceKey.create("workflows");

  private final InstantSource clock;
  private final ConcurrentHashMap<String, WorkflowRegistration<?, ?>> registry =
      new ConcurrentHashMap<>();
  private volatile WorkflowStore store;

  public WorkflowEngine(InstantSource clock, WorkflowStore store) {
    this.clock = clock;
    this.store = store;
  }

  public static WorkflowEngine boot(BootContext ctx) {
    return new WorkflowEngine(ctx.clock(), new MemoryWorkflowStore());
  }

  public WorkflowStore store() {
    return store;
  }

  public WorkflowEngine useStore(WorkflowStore newStore) {
    this.store = newStore;
    return this;
  }

  public <I, O extends @Nullable Object> WorkflowEngine register(
      String name, Class<I> inputType, WorkflowHandler<I, O> handler) {
    registry.put(name, new WorkflowRegistration<>(name, inputType, handler));
    return this;
  }

  /// Creates and immediately runs a new workflow instance until it completes, suspends, or fails.
  public WorkflowInstance start(String name, Object input) {
    if (!registry.containsKey(name)) {
      throw new WorkflowException("unregistered workflow: " + name);
    }
    Instant now = clock.instant();
    WorkflowInstance created =
        new WorkflowInstance(
            UUID.randomUUID().toString(),
            name,
            WorkflowStatus.RUNNING,
            Json.string(input),
            null,
            null,
            null,
            null,
            Map.of(),
            Map.of(),
            now,
            now);
    store.save(created);
    return execute(created);
  }

  /// Resumes a `WAITING` or `RUNNING` workflow instance by replaying completed steps.
  public WorkflowInstance resume(String id) {
    WorkflowInstance inst = require(id);
    if (inst.status() == WorkflowStatus.COMPLETED
        || inst.status() == WorkflowStatus.CANCELLED) {
      return inst;
    }
    return execute(inst);
  }

  /// Delivers a named external signal to workflow `id` and resumes it if it was waiting on that
  /// signal.
  public WorkflowInstance signal(String id, String signalName, @Nullable Object payload) {
    WorkflowInstance inst = require(id);
    if (inst.status() == WorkflowStatus.COMPLETED || inst.status() == WorkflowStatus.CANCELLED) {
      return inst;
    }
    Map<String, String> nextSignals = new LinkedHashMap<>(inst.signals());
    nextSignals.put(signalName, Json.string(payload));
    WorkflowInstance updated =
        new WorkflowInstance(
            inst.id(),
            inst.name(),
            inst.status(),
            inst.inputJson(),
            inst.outputJson(),
            inst.error(),
            inst.wakeAt(),
            inst.waitingForSignal(),
            inst.completedSteps(),
            nextSignals,
            inst.createdAt(),
            clock.instant());
    store.save(updated);
    if (updated.status() == WorkflowStatus.WAITING
        && signalName.equals(updated.waitingForSignal())) {
      return execute(updated);
    }
    return updated;
  }

  /// Finds all `WAITING` workflows whose durable timer is due at `clock.instant()` and resumes them.
  public int resumeDueTimers() {
    List<WorkflowInstance> due = store.findDueTimers(clock.instant());
    for (WorkflowInstance inst : due) {
      execute(inst);
    }
    return due.size();
  }

  public WorkflowInstance cancel(String id) {
    WorkflowInstance inst = require(id);
    WorkflowInstance cancelled =
        new WorkflowInstance(
            inst.id(),
            inst.name(),
            WorkflowStatus.CANCELLED,
            inst.inputJson(),
            inst.outputJson(),
            inst.error(),
            null,
            null,
            inst.completedSteps(),
            inst.signals(),
            inst.createdAt(),
            clock.instant());
    store.save(cancelled);
    return cancelled;
  }

  public @Nullable WorkflowInstance find(String id) {
    return store.find(id);
  }

  public <O> @Nullable O output(String id, Class<O> outputType) {
    WorkflowInstance inst = find(id);
    if (inst == null || inst.outputJson() == null || "null".equals(inst.outputJson())) {
      return null;
    }
    return Json.read(inst.outputJson().getBytes(StandardCharsets.UTF_8), outputType);
  }

  private WorkflowInstance execute(WorkflowInstance initial) {
    WorkflowRegistration<?, ?> reg = registry.get(initial.name());
    if (reg == null) {
      throw new WorkflowException("unregistered workflow: " + initial.name());
    }
    Map<String, String> steps = new LinkedHashMap<>(initial.completedSteps());
    Map<String, String> signals = new LinkedHashMap<>(initial.signals());
    WorkflowContext ctx =
        new WorkflowContext(
            initial.id(),
            clock,
            steps,
            signals,
            () ->
                store.save(
                    new WorkflowInstance(
                        initial.id(),
                        initial.name(),
                        WorkflowStatus.RUNNING,
                        initial.inputJson(),
                        null,
                        null,
                        null,
                        null,
                        steps,
                        signals,
                        initial.createdAt(),
                        clock.instant())));

    try {
      Object out = reg.invoke(ctx, initial.inputJson());
      WorkflowInstance done =
          new WorkflowInstance(
              initial.id(),
              initial.name(),
              WorkflowStatus.COMPLETED,
              initial.inputJson(),
              Json.string(out),
              null,
              null,
              null,
              ctx.snapshotSteps(),
              ctx.snapshotSignals(),
              initial.createdAt(),
              clock.instant());
      store.save(done);
      return done;
    } catch (WorkflowSuspendException suspend) {
      WorkflowInstance waiting =
          new WorkflowInstance(
              initial.id(),
              initial.name(),
              WorkflowStatus.WAITING,
              initial.inputJson(),
              null,
              null,
              suspend.wakeAt(),
              suspend.waitingForSignal(),
              ctx.snapshotSteps(),
              ctx.snapshotSignals(),
              initial.createdAt(),
              clock.instant());
      store.save(waiting);
      return waiting;
    } catch (Exception error) {
      WorkflowInstance failed =
          new WorkflowInstance(
              initial.id(),
              initial.name(),
              WorkflowStatus.FAILED,
              initial.inputJson(),
              null,
              error.getClass().getName() + ": " + error.getMessage(),
              null,
              null,
              ctx.snapshotSteps(),
              ctx.snapshotSignals(),
              initial.createdAt(),
              clock.instant());
      store.save(failed);
      return failed;
    }
  }

  private WorkflowInstance require(String id) {
    WorkflowInstance inst = store.find(id);
    if (inst == null) {
      throw new WorkflowException("unknown workflow id: " + id);
    }
    return inst;
  }
}
