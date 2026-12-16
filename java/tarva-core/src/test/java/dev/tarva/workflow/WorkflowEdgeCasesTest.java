package dev.tarva.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class WorkflowEdgeCasesTest {

  @Test
  void transientStepFailureRetriesToSuccessAndMemoizesAcrossReplay() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    AtomicInteger flakyCalls = new AtomicInteger();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .build()) {
      app.run(() -> {
        Workflows.register(
            "flaky.flow",
            String.class,
            (ctx, input) -> {
              String token = ctx.step(
                  "fetch-token",
                  String.class,
                  3,
                  () -> {
                    int attempt = flakyCalls.incrementAndGet();
                    if (attempt < 3) {
                      throw new IllegalStateException("transient failure #" + attempt);
                    }
                    return "tok-" + input;
                  });
              ctx.sleep("wait-short", Duration.ofMinutes(5));
              return token + ":done";
            });

        WorkflowInstance waiting = Workflows.start("flaky.flow", "42");
        assertThat(waiting.status()).isEqualTo(WorkflowStatus.WAITING);
        assertThat(flakyCalls.get()).isEqualTo(3);

        clock.advance(Duration.ofMinutes(5));
        assertThat(Workflows.resumeDueTimers()).isEqualTo(1);
        WorkflowInstance completed = Workflows.find(waiting.id());
        assertThat(completed).isNotNull();
        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(Workflows.output(waiting.id(), String.class)).isEqualTo("tok-42:done");
        // Memoized step was NOT re-executed on replay
        assertThat(flakyCalls.get()).isEqualTo(3);
      });
    }
  }

  @Test
  void permanentStepFailureTransitionsToFailedAndPreservesPriorCompletedSteps() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    AtomicInteger step1Runs = new AtomicInteger();
    AtomicInteger step2Runs = new AtomicInteger();
    AtomicBoolean shouldFail = new AtomicBoolean(true);

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .build()) {
      app.run(() -> {
        Workflows.register(
            "failing.flow",
            String.class,
            (ctx, input) -> {
              String first = ctx.step("prepare", String.class, () -> {
                step1Runs.incrementAndGet();
                return "prep-" + input;
              });
              return ctx.step("commit", String.class, 2, () -> {
                step2Runs.incrementAndGet();
                if (shouldFail.get()) {
                  throw new IllegalStateException("downstream unavailable");
                }
                return first + ":committed";
              });
            });

        WorkflowInstance failed = Workflows.start("failing.flow", "99");
        assertThat(failed.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(failed.error())
            .contains("IllegalStateException")
            .contains("downstream unavailable");
        assertThat(failed.completedSteps()).containsKey("prepare");
        assertThat(step1Runs.get()).isEqualTo(1);
        assertThat(step2Runs.get()).isEqualTo(2);
        assertThat(Workflows.output(failed.id(), String.class)).isNull();

        // Resuming after downstream recovers skips 'prepare' and succeeds on 'commit'
        shouldFail.set(false);
        WorkflowInstance recovered = Workflows.resume(failed.id());
        assertThat(recovered.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(Workflows.output(failed.id(), String.class)).isEqualTo("prep-99:committed");
        assertThat(step1Runs.get()).isEqualTo(1);
        assertThat(step2Runs.get()).isEqualTo(3);
      });
    }
  }

  @Test
  void rejectsUnknownWorkflowNamesAndUnknownInstanceIds() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .build()) {
      app.run(() -> {
        assertThatThrownBy(() -> Workflows.start("does.not.exist", "input"))
            .isInstanceOf(WorkflowException.class)
            .hasMessageContaining("unregistered workflow");

        assertThatThrownBy(() -> Workflows.resume("missing-id"))
            .isInstanceOf(WorkflowException.class)
            .hasMessageContaining("unknown workflow id");

        assertThatThrownBy(() -> Workflows.signal("missing-id", "approved", true))
            .isInstanceOf(WorkflowException.class)
            .hasMessageContaining("unknown workflow id");

        assertThatThrownBy(() -> Workflows.cancel("missing-id"))
            .isInstanceOf(WorkflowException.class)
            .hasMessageContaining("unknown workflow id");

        assertThat(Workflows.find("missing-id")).isNull();
        assertThat(Workflows.output("missing-id", String.class)).isNull();
      });
    }
  }

  @Test
  void handlesOutOfOrderDuplicateAndCancelledSignalsCorrectly() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .build()) {
      app.run(() -> {
        Workflows.register(
            "two.signals",
            String.class,
            (ctx, id) -> {
              String first = ctx.awaitSignal("sig.a", String.class);
              String second = ctx.awaitSignal("sig.b", String.class);
              return id + ":" + first + ":" + second;
            });

        // 1. Out-of-order: deliver sig.b while waiting for sig.a -> stays WAITING on sig.a
        WorkflowInstance inst = Workflows.start("two.signals", "X");
        assertThat(inst.status()).isEqualTo(WorkflowStatus.WAITING);
        assertThat(inst.waitingForSignal()).isEqualTo("sig.a");

        WorkflowInstance afterB = Workflows.signal(inst.id(), "sig.b", "B-val");
        assertThat(afterB.status()).isEqualTo(WorkflowStatus.WAITING);
        assertThat(afterB.waitingForSignal()).isEqualTo("sig.a");

        // Duplicate sig.b before sig.a overwrites cleanly without breaking wait state
        WorkflowInstance afterB2 = Workflows.signal(inst.id(), "sig.b", "B-latest");
        assertThat(afterB2.status()).isEqualTo(WorkflowStatus.WAITING);

        // Delivering sig.a now satisfies both signals and completes the workflow!
        WorkflowInstance done = Workflows.signal(inst.id(), "sig.a", "A-val");
        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(Workflows.output(inst.id(), String.class)).isEqualTo("X:A-val:B-latest");

        // Duplicate signal delivered after completion is a safe no-op
        WorkflowInstance dupAfterDone = Workflows.signal(inst.id(), "sig.a", "ignored");
        assertThat(dupAfterDone.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(Workflows.output(inst.id(), String.class)).isEqualTo("X:A-val:B-latest");

        // 2. Cancelled workflow ignores subsequent signals and resume
        WorkflowInstance toCancel = Workflows.start("two.signals", "Y");
        WorkflowInstance cancelled = Workflows.cancel(toCancel.id());
        assertThat(cancelled.status()).isEqualTo(WorkflowStatus.CANCELLED);
        assertThat(Workflows.signal(toCancel.id(), "sig.a", "late").status())
            .isEqualTo(WorkflowStatus.CANCELLED);
        assertThat(Workflows.resume(toCancel.id()).status()).isEqualTo(WorkflowStatus.CANCELLED);
      });
    }
  }

  @Test
  void resumesSequentialDurableSleepsDeterministicallyWithMutableClock() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    AtomicInteger stage1Runs = new AtomicInteger();
    AtomicInteger stage2Runs = new AtomicInteger();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .build()) {
      app.run(() -> {
        Workflows.register(
            "multi.sleep",
            String.class,
            (ctx, key) -> {
              ctx.step("stage-1", stage1Runs::incrementAndGet);
              ctx.sleep("pause-1", Duration.ofMinutes(15));
              ctx.step("stage-2", stage2Runs::incrementAndGet);
              ctx.sleep("pause-2", Duration.ofMinutes(45));
              return key + "@done:" + ctx.now();
            });

        WorkflowInstance s0 = Workflows.start("multi.sleep", "job-1");
        assertThat(s0.status()).isEqualTo(WorkflowStatus.WAITING);
        assertThat(s0.wakeAt()).isEqualTo(Instant.parse("2026-12-13T10:15:00Z"));
        assertThat(stage1Runs.get()).isEqualTo(1);
        assertThat(stage2Runs.get()).isZero();

        // Advance 14m -> still sleeping
        clock.advance(Duration.ofMinutes(14));
        assertThat(Workflows.resumeDueTimers()).isZero();

        // Advance 1m (total 15m) -> wakes pause-1, runs stage-2, pauses at pause-2 (+45m = 11:00)
        clock.advance(Duration.ofMinutes(1));
        assertThat(Workflows.resumeDueTimers()).isEqualTo(1);
        WorkflowInstance s1 = Workflows.find(s0.id());
        assertThat(s1).isNotNull();
        assertThat(s1.status()).isEqualTo(WorkflowStatus.WAITING);
        assertThat(s1.wakeAt()).isEqualTo(Instant.parse("2026-12-13T11:00:00Z"));
        assertThat(stage1Runs.get()).isEqualTo(1);
        assertThat(stage2Runs.get()).isEqualTo(1);

        // Advance 45m -> completes without re-running stage-1 or stage-2
        clock.advance(Duration.ofMinutes(45));
        assertThat(Workflows.resumeDueTimers()).isEqualTo(1);
        WorkflowInstance s2 = Workflows.find(s0.id());
        assertThat(s2).isNotNull();
        assertThat(s2.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(Workflows.output(s0.id(), String.class))
            .isEqualTo("job-1@done:2026-12-13T11:00:00Z");
        assertThat(stage1Runs.get()).isEqualTo(1);
        assertThat(stage2Runs.get()).isEqualTo(1);
      });
    }
  }
}
