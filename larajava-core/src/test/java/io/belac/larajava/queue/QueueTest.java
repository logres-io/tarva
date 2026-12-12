package io.belac.larajava.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.AfterCommit;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.rate.Limit;
import io.belac.larajava.rate.RateLimit;
import io.belac.larajava.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class QueueTest {

  @Test
  void syncDriverExecutesImmediatelyWithJobContextAndInvokesFailureHook() {
    List<String> handled = new ArrayList<>();
    List<String> failures = new ArrayList<>();
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));

    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .job(SendEmailJob.class, job -> job
                    .name("mail.send")
                    .queue("emails")
                    .handle(p -> {
                      JobContext ctx = JobContext.current();
                      handled.add(p.email() + ":attempt=" + ctx.attempts() + ":q=" + ctx.queue());
                      if (p.email().contains("fail")) {
                        throw new IllegalStateException("smtp down");
                      }
                    })
                    .failed((p, err) -> failures.add(p.email() + ":" + err.getMessage())))
                .boot())
        .build();

    try (app) {
      app.run(() -> Queue.dispatch(new SendEmailJob(1, "alice@example.com")));
      assertThat(handled).containsExactly("alice@example.com:attempt=1:q=emails");
      assertThat(failures).isEmpty();

      assertThatThrownBy(() -> app.run(() -> Queue.dispatch(new SendEmailJob(2, "fail@example.com"))))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("smtp down");
      assertThat(failures).containsExactly("fail@example.com:smtp down");
    }
  }

  @Test
  void memoryDriverSupportsDelayedJobsPriorityQueuesAndDispatchSync() {
    List<String> order = new ArrayList<>();
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));

    Application app = Application.configure(Env.of(Map.of("QUEUE_CONNECTION", "memory")))
        .withClock(clock)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .handle(SendEmailJob.class, p -> order.add("email:" + p.userId()))
                .handle(ProcessInvoiceJob.class, p -> order.add("invoice:" + p.invoiceId()))
                .boot())
        .build();

    try (app) {
      app.run(() -> {
        Queue.of(new SendEmailJob(1, "low@example.com")).onQueue("low").dispatch();
        Queue.of(new SendEmailJob(2, "high@example.com")).onQueue("high").dispatch();
        Queue.dispatchAfter(Duration.ofSeconds(30), new ProcessInvoiceJob(99, 500));
        Queue.dispatchSync(new ProcessInvoiceJob(0, 100));
      });

      assertThat(order).containsExactly("invoice:0");

      QueueWorker worker = QueueWorker.of(
          app, WorkerOptions.defaults().withQueues("high", "default", "low"));
      assertThat(worker.drain()).isEqualTo(2);
      assertThat(order).containsExactly("invoice:0", "email:2", "email:1");

      // Delayed job is not ready yet at +29s
      clock.advance(Duration.ofSeconds(29));
      assertThat(worker.processNext()).isFalse();

      // Ready at +30s
      clock.advance(Duration.ofSeconds(1));
      assertThat(worker.processNext()).isTrue();
      assertThat(order).containsExactly("invoice:0", "email:2", "email:1", "invoice:99");
    }
  }

  @Test
  void retryWithProgressiveBackoffAndPermanentFailureRecordingAndRetryFailed() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    AtomicInteger attemptsSeen = new AtomicInteger();
    List<String> failures = new ArrayList<>();
    boolean[] shouldFail = new boolean[] {true};

    Application app = Application.configure(Env.of(Map.of("QUEUE_CONNECTION", "memory")))
        .withClock(clock)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .job(ProcessInvoiceJob.class, job -> job
                    .name("billing.invoice")
                    .tries(3)
                    .backoff(Duration.ofSeconds(10), Duration.ofSeconds(30))
                    .handle(p -> {
                      attemptsSeen.incrementAndGet();
                      if (shouldFail[0]) {
                        throw new IllegalStateException("gateway timeout");
                      }
                    })
                    .failed((p, err) -> failures.add(p.invoiceId() + ":" + err.getMessage())))
                .boot())
        .build();

    try (app) {
      app.run(() -> Queue.dispatch(new ProcessInvoiceJob(7, 2500)));
      QueueWorker worker = QueueWorker.of(app);

      // Attempt 1 fails -> backoff 10s
      assertThat(worker.processNext()).isTrue();
      assertThat(attemptsSeen.get()).isEqualTo(1);
      assertThat(failures).isEmpty();
      assertThat(worker.processNext()).isFalse();

      clock.advance(Duration.ofSeconds(9));
      assertThat(worker.processNext()).isFalse();

      // Attempt 2 at +10s fails -> backoff 30s
      clock.advance(Duration.ofSeconds(1));
      assertThat(worker.processNext()).isTrue();
      assertThat(attemptsSeen.get()).isEqualTo(2);

      clock.advance(Duration.ofSeconds(29));
      assertThat(worker.processNext()).isFalse();

      // Attempt 3 at +30s fails -> exhausted, moved to failedJobs and failed hook invoked
      clock.advance(Duration.ofSeconds(1));
      assertThat(worker.processNext()).isTrue();
      assertThat(attemptsSeen.get()).isEqualTo(3);
      assertThat(failures).containsExactly("7:gateway timeout");

      List<FailedJob> failedList = new ArrayList<>();
      app.run(() -> {
        assertThat(Queue.size("default")).isZero();
        failedList.addAll(Queue.driver().failedJobs());
      });
      assertThat(failedList).hasSize(1);
      FailedJob failed = failedList.getFirst();
      assertThat(failed.name()).isEqualTo("billing.invoice");
      assertThat(failed.exception()).contains("gateway timeout");

      // Retry the failed job once gateway recovers
      shouldFail[0] = false;
      app.run(() -> {
        assertThat(Queue.driver().findFailed(failed.uuid())).isNotNull();
        assertThat(Queue.driver().retryFailed(failed.uuid())).isTrue();
        assertThat(Queue.driver().failedJobs()).isEmpty();
      });

      assertThat(worker.processNext()).isTrue();
      assertThat(attemptsSeen.get()).isEqualTo(4);
      app.run(() -> assertThat(Queue.size("default")).isZero());
    }
  }

  @Test
  void tooManyAttemptsExceptionReleasesWithRetryAfterWithoutCountingAsException() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    List<String> log = new ArrayList<>();
    List<String> failures = new ArrayList<>();

    Application app = Application.configure(Env.of(Map.of("QUEUE_CONNECTION", "memory")))
        .withClock(clock)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .job(SendEmailJob.class, job -> job
                    .tries(4)
                    .maxExceptions(1)
                    .backoff(Duration.ofMinutes(5))
                    .handle(p -> {
                      // Real RateLimit integration! Allow 1 per 20 seconds (throws TooManyAttemptsException)
                      RateLimit.attempt("mail:" + p.userId(), Limit.per(1, Duration.ofSeconds(20)));
                      log.add("sent:" + p.email() + ":attempt=" + JobContext.current().attempts());
                    })
                    .failed((p, err) -> failures.add(p.email())))
                .boot())
        .build();

    try (app) {
      app.run(() -> {
        Queue.dispatch(new SendEmailJob(42, "first@example.com"));
        Queue.dispatch(new SendEmailJob(42, "second@example.com"));
      });

      QueueWorker worker = QueueWorker.of(app);
      // First job consumes the rate-limit token and succeeds
      assertThat(worker.processNext()).isTrue();
      // Second job hits TooManyAttemptsException -> released for 20s (not 5m backoff, not failed despite maxExceptions=1!)
      assertThat(worker.processNext()).isTrue();
      assertThat(log).containsExactly("sent:first@example.com:attempt=1");
      assertThat(failures).isEmpty();
      app.run(() -> {
        assertThat(Queue.size("default")).isEqualTo(1);
        assertThat(Queue.driver().failedJobs()).isEmpty();
      });

      // Still delayed at +19s
      clock.advance(Duration.ofSeconds(19));
      assertThat(worker.processNext()).isFalse();

      // At +20s the rate-limit window refills and the released job succeeds!
      clock.advance(Duration.ofSeconds(1));
      assertThat(worker.processNext()).isTrue();
      assertThat(log).containsExactly(
          "sent:first@example.com:attempt=1",
          "sent:second@example.com:attempt=2");
      assertThat(failures).isEmpty();
      app.run(() -> assertThat(Queue.size("default")).isZero());
    }
  }

  @Test
  void retryUntilAndExplicitReleaseFailAndVisibilityTimeoutReclaimWork() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    AtomicInteger runs = new AtomicInteger();
    List<String> failed = new ArrayList<>();

    Application app = Application.configure(Env.of(Map.of("QUEUE_CONNECTION", "memory")))
        .withClock(clock)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .job(SendEmailJob.class, job -> job
                    .tries(1)
                    .retryUntil(Duration.ofSeconds(25))
                    .handle(p -> {
                      int n = runs.incrementAndGet();
                      if (p.email().equals("manual-fail")) {
                        JobContext.current().fail("invalid address");
                        return;
                      }
                      if (n < 3) {
                        JobContext.current().release(Duration.ofSeconds(10));
                      }
                    })
                    .failed((p, err) -> failed.add(p.email() + ":" + err.getMessage())))
                .boot())
        .build();

    try (app) {
      QueueWorker worker = QueueWorker.of(app);

      // retryUntil allows retries even when tries=1, until +25s window passes
      app.run(() -> Queue.dispatch(new SendEmailJob(1, "retry@example.com")));
      assertThat(worker.processNext()).isTrue(); // attempt 1 -> release +10s (at +10s <= +25s)
      clock.advance(Duration.ofSeconds(10));
      assertThat(worker.processNext()).isTrue(); // attempt 2 -> release +10s (at +20s <= +25s)
      clock.advance(Duration.ofSeconds(10));
      assertThat(worker.processNext()).isTrue(); // attempt 3 -> succeeds!
      assertThat(failed).isEmpty();

      // Explicit JobContext.fail fails immediately
      app.run(() -> Queue.dispatch(new SendEmailJob(2, "manual-fail")));
      assertThat(worker.processNext()).isTrue();
      assertThat(failed).containsExactly("manual-fail:invalid address");

      // Visibility timeout reclamation when a worker crashes without deleting/releasing
      app.run(() -> {
        QueueDriver d = Queue.driver();
        d.push("reclaim", SendEmailJob.class.getName(), "{\"user_id\":3,\"email\":\"ok\"}", clock.instant(), null);
        QueuedJob claimed = d.pop("reclaim", Duration.ofSeconds(60));
        assertThat(claimed).isNotNull();
        assertThat(claimed.attempts()).isEqualTo(1);
        assertThat(d.pop("reclaim", Duration.ofSeconds(60))).isNull();

        clock.advance(Duration.ofSeconds(60));
        QueuedJob reclaimed = d.pop("reclaim", Duration.ofSeconds(60));
        assertThat(reclaimed).isNotNull();
        assertThat(reclaimed.attempts()).isEqualTo(2);
      });
    }
  }

  @Test
  void backoffStrategiesCalculateExpectedDelays() {
    assertThat(Backoff.none().delayForAttempt(1)).isEqualTo(Duration.ZERO);
    assertThat(Backoff.fixed(Duration.ofSeconds(5)).delayForAttempt(3))
        .isEqualTo(Duration.ofSeconds(5));
    Backoff steps = Backoff.steps(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(60));
    assertThat(steps.delayForAttempt(1)).isEqualTo(Duration.ofSeconds(5));
    assertThat(steps.delayForAttempt(2)).isEqualTo(Duration.ofSeconds(15));
    assertThat(steps.delayForAttempt(3)).isEqualTo(Duration.ofSeconds(60));
    assertThat(steps.delayForAttempt(9)).isEqualTo(Duration.ofSeconds(60));

    Backoff exp = Backoff.exponential(Duration.ofSeconds(2), Duration.ofSeconds(10));
    assertThat(exp.delayForAttempt(1)).isEqualTo(Duration.ofSeconds(2));
    assertThat(exp.delayForAttempt(2)).isEqualTo(Duration.ofSeconds(4));
    assertThat(exp.delayForAttempt(3)).isEqualTo(Duration.ofSeconds(8));
    assertThat(exp.delayForAttempt(4)).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void concurrentWorkerProcessesJobsOnVirtualThreadsWithStopWhenEmpty() {
    CopyOnWriteArrayList<Boolean> virtualFlags = new CopyOnWriteArrayList<>();
    CopyOnWriteArrayList<Long> processed = new CopyOnWriteArrayList<>();

    Application app = Application.configure(Env.of(Map.of("QUEUE_CONNECTION", "memory")))
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .handle(SendEmailJob.class, p -> {
                  virtualFlags.add(Thread.currentThread().isVirtual());
                  processed.add(p.userId());
                })
                .boot())
        .build();

    try (app) {
      app.run(() -> {
        for (long i = 1; i <= 12; i++) {
          Queue.dispatch(new SendEmailJob(i, "u" + i + "@example.com"));
        }
      });

      QueueWorker worker = QueueWorker.of(
          app,
          WorkerOptions.defaults()
              .withConcurrency(4)
              .withSleep(Duration.ofMillis(5))
              .withStopWhenEmpty(true));
      worker.run();

      assertThat(processed).hasSize(12);
      assertThat(virtualFlags).containsOnly(true);
    }
  }

  @Test
  void afterCommitDefersDispatchAndSupportsAtDispatchJobAndBeforeCommit() {
    List<String> executed = new ArrayList<>();
    Application app = Application.configure(Env.of(Map.of()))
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .handle(SendEmailJob.class, p -> executed.add("email:" + p.userId()))
                .handle(AuditLogJob.class, p -> executed.add("audit:" + p.action()))
                .boot())
        .build();

    try (app) {
      List<Runnable> pendingCommit = new ArrayList<>();
      app.run(() -> ScopedValue.where(AfterCommit.HOOK, pendingCommit::add).run(() -> {
        Queue.dispatch(new SendEmailJob(1, "after@example.com"));
        Queue.dispatch(new AuditLogJob("immediate-marker"));
        Queue.of(new SendEmailJob(2, "before@example.com")).beforeCommit().dispatch();
        Queue.of(new AuditLogJob("forced-after")).afterCommit().dispatch();
      }));

      // Only AtDispatchJob and beforeCommit ran before commit
      assertThat(executed).containsExactly("audit:immediate-marker", "email:2");
      assertThat(pendingCommit).hasSize(2);

      // Simulating commit runs deferred dispatches
      pendingCommit.forEach(Runnable::run);
      assertThat(executed).containsExactly(
          "audit:immediate-marker", "email:2", "email:1", "audit:forced-after");
    }
  }

  @Test
  void queueFakeSupportsAllOnlyExceptAssertionsAndAfterCommit() {
    List<String> realRuns = new ArrayList<>();
    Application app = Application.configure(Env.of(Map.of()))
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .handle(SendEmailJob.class, p -> realRuns.add("email:" + p.userId()))
                .handle(ProcessInvoiceJob.class, p -> realRuns.add("invoice:" + p.invoiceId()))
                .boot())
        .build();

    try (app) {
      try (QueueFake fake = QueueFake.on(app)) {
        fake.assertNothingPushed();
        app.run(() -> {
          Queue.of(new SendEmailJob(1, "a@example.com"))
              .onQueue("emails")
              .delay(Duration.ofSeconds(15))
              .dispatch();
          Queue.dispatch(new SendEmailJob(2, "b@example.com"));
        });
        assertThat(realRuns).isEmpty();
        fake.assertPushed(SendEmailJob.class);
        fake.assertPushed(SendEmailJob.class, j -> j.userId() == 2);
        fake.assertPushedOn("emails", SendEmailJob.class);
        fake.assertPushedOn("emails", SendEmailJob.class, j -> j.email().equals("a@example.com"));
        fake.assertPushedWithDelay(SendEmailJob.class, Duration.ofSeconds(15));
        fake.assertPushedTimes(SendEmailJob.class, 2);
        fake.assertNotPushed(ProcessInvoiceJob.class);

        // Rolled-back transaction never records into QueueFake
        List<Runnable> rolledBack = new ArrayList<>();
        app.run(() -> ScopedValue.where(AfterCommit.HOOK, rolledBack::add).run(() -> {
          Queue.dispatch(new ProcessInvoiceJob(55, 999));
        }));
        fake.assertNotPushed(ProcessInvoiceJob.class);
      }

      // After close, real execution resumes
      app.run(() -> Queue.dispatch(new SendEmailJob(3, "c@example.com")));
      assertThat(realRuns).containsExactly("email:3");

      // QueueFake.only fakes only SendEmailJob
      try (QueueFake fake = QueueFake.only(app, SendEmailJob.class)) {
        app.run(() -> {
          Queue.dispatch(new SendEmailJob(4, "d@example.com"));
          Queue.dispatch(new ProcessInvoiceJob(10, 500));
        });
        fake.assertPushedTimes(SendEmailJob.class, 1);
        fake.assertNotPushed(ProcessInvoiceJob.class);
        assertThat(realRuns).containsExactly("email:3", "invoice:10");
      }

      // QueueFake.except fakes everything except ProcessInvoiceJob
      try (QueueFake fake = QueueFake.except(app, ProcessInvoiceJob.class)) {
        app.run(() -> {
          Queue.dispatch(new SendEmailJob(5, "e@example.com"));
          Queue.dispatch(new ProcessInvoiceJob(11, 600));
        });
        fake.assertPushedTimes(SendEmailJob.class, 1);
        fake.assertNotPushed(ProcessInvoiceJob.class);
        assertThat(realRuns).containsExactly("email:3", "invoice:10", "invoice:11");
      }
    }
  }
}
