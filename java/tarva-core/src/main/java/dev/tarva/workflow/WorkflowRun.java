package dev.tarva.workflow;

import dev.tarva.json.Json;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// One run of a workflow by this server, which holds the lease on it. Everything it saves is refused
/// once the lease is gone, because another server cancelled the workflow or took it over.
final class WorkflowRun {

  private static final Logger LOG = LoggerFactory.getLogger(WorkflowRun.class);

  /// Ends the handler once the run may not continue.
  private static final class LeaseLostException extends RuntimeException {

    LeaseLostException() {
      super("the workflow was cancelled or taken over by another server", null, false, false);
    }
  }

  private final WorkflowEngine engine;
  private final WorkflowRegistration<?, ?> registration;
  private final WorkflowInstance claimed;
  private final String runner;
  private final Map<String, String> steps;
  private final Map<String, String> signals;
  private volatile boolean lost;

  WorkflowRun(
      WorkflowEngine engine, WorkflowRegistration<?, ?> registration, WorkflowInstance claimed) {
    this.engine = engine;
    this.registration = registration;
    this.claimed = claimed;
    this.runner = claimed.runner() == null ? "" : claimed.runner();
    this.steps = new LinkedHashMap<>(claimed.completedSteps());
    this.signals = new LinkedHashMap<>(claimed.signals());
  }

  /// Runs the workflow until it completes, suspends or fails, and returns the state it is left in.
  WorkflowInstance execute() {
    CountDownLatch finished = new CountDownLatch(1);
    Thread.ofVirtual().name("workflow-lease").start(() -> renewLeaseUntil(finished));
    try {
      while (true) {
        WorkflowInstance state = attempt();
        // Still running: the signal it was about to wait for has just arrived.
        if (state.status() != WorkflowStatus.RUNNING) {
          return state;
        }
      }
    } catch (LeaseLostException e) {
      return engine.require(claimed.id());
    } finally {
      finished.countDown();
    }
  }

  private WorkflowInstance attempt() {
    WorkflowContext ctx =
        new WorkflowContext(claimed.id(), engine.clock(), steps, signals, this);
    try {
      Object out = registration.invoke(ctx, claimed.inputJson());
      return save(WorkflowStatus.COMPLETED, Json.string(out), null, null, null);
    } catch (LeaseLostException e) {
      throw e;
    } catch (WorkflowSuspendException suspend) {
      return save(
          WorkflowStatus.WAITING, null, null, suspend.wakeAt(), suspend.waitingForSignal());
    } catch (Exception error) {
      return saveFailure(error);
    } catch (Error error) {
      saveFailure(error);
      throw error;
    }
  }

  private WorkflowInstance saveFailure(Throwable error) {
    String message = error.getClass().getName() + ": " + error.getMessage();
    return save(WorkflowStatus.FAILED, null, message, null, null);
  }

  void requireLease() {
    if (lost) {
      throw new LeaseLostException();
    }
  }

  void saveProgress() {
    save(WorkflowStatus.RUNNING, null, null, null, null);
  }

  /// Saves the steps of this run and picks up the signals that arrived since. It stays `RUNNING`
  /// instead of waiting for a signal that is there.
  private WorkflowInstance save(
      WorkflowStatus status,
      @Nullable String outputJson,
      @Nullable String error,
      @Nullable Instant wakeAt,
      @Nullable String waitingForSignal) {
    requireLease();
    WorkflowInstance saved =
        engine.change(
            claimed.id(),
            latest -> {
              if (!runner.equals(latest.runner())) {
                return null;
              }
              boolean arrived =
                  waitingForSignal != null && latest.signals().containsKey(waitingForSignal);
              boolean running = arrived || status == WorkflowStatus.RUNNING;
              return new WorkflowInstance(
                  latest.id(),
                  latest.name(),
                  running ? WorkflowStatus.RUNNING : status,
                  latest.inputJson(),
                  outputJson,
                  error,
                  wakeAt,
                  arrived ? null : waitingForSignal,
                  steps,
                  latest.signals(),
                  latest.createdAt(),
                  latest.updatedAt(),
                  latest.version(),
                  running ? runner : null,
                  running ? leaseEnd() : null);
            });
    if (saved == null) {
      lost = true;
      throw new LeaseLostException();
    }
    signals.putAll(saved.signals());
    return saved;
  }

  private Instant leaseEnd() {
    return engine.clock().instant().plus(engine.lease());
  }

  private void renewLeaseUntil(CountDownLatch finished) {
    Duration pause = engine.lease().dividedBy(3);
    try {
      while (!finished.await(pause.toNanos(), TimeUnit.NANOSECONDS)) {
        try {
          WorkflowInstance renewed =
              engine.change(
                  claimed.id(),
                  latest ->
                      runner.equals(latest.runner()) ? latest.withLease(runner, leaseEnd()) : null);
          if (renewed == null) {
            lost = true;
            return;
          }
        } catch (RuntimeException e) {
          LOG.atWarn()
              .setMessage("workflow lease not renewed, trying again")
              .addKeyValue("id", claimed.id())
              .setCause(e)
              .log();
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
