package dev.tarva.workflow;

import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Durable deterministic-replay workflow engine (matching Laravel Go/Rust workflows). Bound via
/// [WorkflowEngine#KEY].
///
/// Any number of servers can share a [WorkflowStore]. The one that runs a workflow holds a lease on
/// it, which it renews, and every save fails if another server saved first. Leases compare the
/// servers' clocks, so keep those in sync.
public final class WorkflowEngine {

  public static final ServiceKey<WorkflowEngine> KEY = ServiceKey.create("workflows");

  private static final Logger LOG = LoggerFactory.getLogger(WorkflowEngine.class);
  private static final int MAX_SAVE_ATTEMPTS = 100;

  private final InstantSource clock;
  private final Duration lease;
  private final ConcurrentHashMap<String, WorkflowRegistration<?, ?>> registry =
      new ConcurrentHashMap<>();
  private volatile WorkflowStore store;

  public WorkflowEngine(InstantSource clock, WorkflowStore store) {
    this(clock, store, Duration.ofSeconds(60));
  }

  WorkflowEngine(InstantSource clock, WorkflowStore store, Duration lease) {
    this.clock = clock;
    this.store = store;
    this.lease = lease;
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
    WorkflowRegistration<?, ?> reg = registration(name);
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
            now,
            1,
            newRunner(),
            now.plus(lease));
    if (!store.save(created)) {
      throw new WorkflowException("workflow id is taken: " + created.id());
    }
    return new WorkflowRun(this, reg, created).execute();
  }

  /// Resumes a `WAITING`, `RUNNING` or `FAILED` workflow instance by replaying completed steps. If
  /// another server is running it, returns its state as it is.
  public WorkflowInstance resume(String id) {
    WorkflowInstance inst = require(id);
    if (inst.isFinished()) {
      return inst;
    }
    WorkflowRegistration<?, ?> reg = registration(inst.name());
    WorkflowInstance claimed = claim(id, latest -> !latest.isFinished());
    return claimed == null ? require(id) : new WorkflowRun(this, reg, claimed).execute();
  }

  /// Delivers a named external signal to workflow `id` and resumes it if it was waiting on that
  /// signal. If a server is running it at that moment, that run receives the signal.
  public WorkflowInstance signal(String id, String signalName, @Nullable Object payload) {
    String json = Json.string(payload);
    String runner = newRunner();
    WorkflowInstance updated =
        change(
            id,
            latest -> {
              if (latest.isFinished()) {
                return null;
              }
              WorkflowInstance signalled = latest.withSignal(signalName, json);
              // Claimed in the same write, so that the signal is acted on even if this server stops.
              return latest.status() == WorkflowStatus.WAITING
                      && signalName.equals(latest.waitingForSignal())
                      && !latest.isLeased(clock.instant())
                      && registry.containsKey(latest.name())
                  ? signalled.withLease(runner, clock.instant().plus(lease))
                  : signalled;
            });
    if (updated == null) {
      return require(id);
    }
    if (runner.equals(updated.runner())) {
      return new WorkflowRun(this, registration(updated.name()), updated).execute();
    }
    if (updated.status() == WorkflowStatus.WAITING
        && signalName.equals(updated.waitingForSignal())) {
      registration(updated.name());
    }
    return updated;
  }

  /// Resumes all workflows whose durable timer is due at `clock.instant()`, and those whose server
  /// stopped while running them. Returns how many this call resumed: servers can call it at the same
  /// time, and each workflow is resumed by one of them. Workflows not registered here are left.
  public int resumeDueTimers() {
    Instant now = clock.instant();
    int resumed = 0;
    for (WorkflowInstance inst : store.findDueTimers(now)) {
      resumed +=
          resumeIf(
              inst,
              latest ->
                  latest.status() == WorkflowStatus.WAITING
                      && latest.wakeAt() != null
                      && !latest.wakeAt().isAfter(now));
    }
    for (WorkflowInstance inst : store.findAbandoned(now)) {
      resumed += resumeIf(inst, latest -> latest.runner() != null);
    }
    return resumed;
  }

  private int resumeIf(WorkflowInstance found, Predicate<WorkflowInstance> wanted) {
    WorkflowRegistration<?, ?> reg = registry.get(found.name());
    if (reg == null) {
      LOG.atWarn()
          .setMessage("workflow is due but not registered on this server")
          .addKeyValue("workflow", found.name())
          .addKeyValue("id", found.id())
          .log();
      return 0;
    }
    WorkflowInstance claimed = claim(found.id(), wanted);
    if (claimed == null) {
      return 0;
    }
    new WorkflowRun(this, reg, claimed).execute();
    return 1;
  }

  /// Marks the workflow as `CANCELLED`. If a server is running it, that run stops after its current
  /// step.
  public WorkflowInstance cancel(String id) {
    WorkflowInstance cancelled =
        change(
            id,
            latest ->
                new WorkflowInstance(
                    latest.id(),
                    latest.name(),
                    WorkflowStatus.CANCELLED,
                    latest.inputJson(),
                    latest.outputJson(),
                    latest.error(),
                    null,
                    null,
                    latest.completedSteps(),
                    latest.signals(),
                    latest.createdAt(),
                    latest.updatedAt(),
                    latest.version(),
                    null,
                    null));
    return cancelled == null ? require(id) : cancelled;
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

  private WorkflowRegistration<?, ?> registration(String name) {
    WorkflowRegistration<?, ?> reg = registry.get(name);
    if (reg == null) {
      throw new WorkflowException("unregistered workflow: " + name);
    }
    return reg;
  }

  private static String newRunner() {
    return UUID.randomUUID().toString();
  }

  /// Takes the workflow for a new run, unless another run has it or it is not `wanted` any more.
  private @Nullable WorkflowInstance claim(String id, Predicate<WorkflowInstance> wanted) {
    String runner = newRunner();
    return change(
        id,
        latest -> {
          Instant now = clock.instant();
          return wanted.test(latest) && !latest.isLeased(now)
              ? latest.withLease(runner, now.plus(lease))
              : null;
        });
  }

  /// Applies `change` to the latest state and saves it, starting over if another server saves in
  /// between. Returns what was saved, or `null` if `change` did.
  @Nullable WorkflowInstance change(
      String id, Function<WorkflowInstance, @Nullable WorkflowInstance> change) {
    for (int attempt = 1; attempt <= MAX_SAVE_ATTEMPTS; attempt++) {
      WorkflowInstance changed = change.apply(require(id));
      if (changed == null) {
        return null;
      }
      WorkflowInstance next = changed.nextVersion(clock.instant());
      if (store.save(next)) {
        return next;
      }
      LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(1_000_000L * Math.min(attempt, 20)));
    }
    throw new WorkflowException("workflow " + id + " could not be saved: others keep changing it");
  }

  InstantSource clock() {
    return clock;
  }

  Duration lease() {
    return lease;
  }

  WorkflowInstance require(String id) {
    WorkflowInstance inst = store.find(id);
    if (inst == null) {
      throw new WorkflowException("unknown workflow id: " + id);
    }
    return inst;
  }
}
