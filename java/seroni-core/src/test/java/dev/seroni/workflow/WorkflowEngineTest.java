package dev.seroni.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class WorkflowEngineTest {

  @Test
  void replaysCompletedStepsAcrossDurableSleepAndExternalSignal() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    AtomicInteger chargeRuns = new AtomicInteger();
    AtomicInteger shipRuns = new AtomicInteger();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withClock(clock)
            .build()) {
      app.run(
          () -> {
            Workflows.register(
                "order.fulfill",
                String.class,
                (ctx, orderId) -> {
                  String receipt =
                      ctx.step(
                          "charge",
                          String.class,
                          () -> {
                            chargeRuns.incrementAndGet();
                            return "rcpt-" + orderId;
                          });
                  ctx.sleep("cooling-off", Duration.ofHours(2));
                  String approval = ctx.awaitSignal("manager.approved", String.class);
                  return ctx.step(
                      "ship",
                      String.class,
                      () -> {
                        shipRuns.incrementAndGet();
                        return receipt + ":" + approval;
                      });
                });

            // 1. Starts, runs 'charge', pauses at 2-hour sleep
            WorkflowInstance inst = Workflows.start("order.fulfill", "ORD-7");
            assertThat(inst.status()).isEqualTo(WorkflowStatus.WAITING);
            assertThat(inst.wakeAt()).isEqualTo(Instant.parse("2026-12-13T12:00:00Z"));
            assertThat(chargeRuns.get()).isEqualTo(1);
            assertThat(shipRuns.get()).isZero();

            // 2. Advance 1h -> timer not due yet
            clock.advance(Duration.ofHours(1));
            assertThat(Workflows.resumeDueTimers()).isZero();

            // 3. Advance another 1h -> wakes up, skips 'charge' (memoized!), pauses at signal
            clock.advance(Duration.ofHours(1));
            assertThat(Workflows.resumeDueTimers()).isEqualTo(1);
            WorkflowInstance waitingSignal = Workflows.find(inst.id());
            assertThat(waitingSignal).isNotNull();
            assertThat(waitingSignal.status()).isEqualTo(WorkflowStatus.WAITING);
            assertThat(waitingSignal.waitingForSignal()).isEqualTo("manager.approved");
            assertThat(chargeRuns.get()).isEqualTo(1); // NOT re-executed!

            // 4. Deliver external signal -> finishes workflow!
            WorkflowInstance finished = Workflows.signal(inst.id(), "manager.approved", "alice");
            assertThat(finished.status()).isEqualTo(WorkflowStatus.COMPLETED);
            assertThat(Workflows.output(inst.id(), String.class)).isEqualTo("rcpt-ORD-7:alice");
            assertThat(chargeRuns.get()).isEqualTo(1);
            assertThat(shipRuns.get()).isEqualTo(1);
          });
    }
  }
}
