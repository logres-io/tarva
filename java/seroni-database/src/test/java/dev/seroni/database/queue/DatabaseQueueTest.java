package dev.seroni.database.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.config.Env;
import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.foundation.Application;
import dev.seroni.queue.FailedJob;
import dev.seroni.queue.JobContext;
import dev.seroni.queue.Queue;
import dev.seroni.queue.QueueDriver;
import dev.seroni.queue.QueueFake;
import dev.seroni.queue.QueueManager;
import dev.seroni.queue.QueueWorker;
import dev.seroni.queue.QueuedJob;
import dev.seroni.rate.Limit;
import dev.seroni.rate.RateLimit;
import dev.seroni.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseQueueTest {

  @TempDir
  Path tempDir;

  @Test
  void databaseDriverPersistsDelayedJobsRetriesBackoffFailedJobsAndReclaimsStalled() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    AtomicInteger attempts = new AtomicInteger();
    List<String> failedCallbacks = new ArrayList<>();
    boolean[] failNow = new boolean[] {true};

    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:" + tempDir.resolve("queue.db"),
            "QUEUE_CONNECTION", "database")))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .driver("database", DatabaseQueue::driver)
                .job(DbQueueOrderJob.class, job -> job
                    .name("orders.process")
                    .tries(3)
                    .backoff(Duration.ofSeconds(15), Duration.ofSeconds(45))
                    .handle(p -> {
                      attempts.incrementAndGet();
                      if (failNow[0]) {
                        throw new IllegalStateException("transient db error");
                      }
                    })
                    .failed((p, err) -> failedCallbacks.add("order:" + p.orderId())))
                .boot())
        .build();

    try (app) {
      app.run(QueueSchema::createTables);

      app.run(() -> Queue.dispatchAfter(Duration.ofSeconds(10), new DbQueueOrderJob(101, 5000)));
      QueueWorker worker = QueueWorker.of(app);

      // Not due yet
      assertThat(worker.processNext()).isFalse();
      clock.advance(Duration.ofSeconds(10));

      // Attempt 1 fails -> backoff 15s
      assertThat(worker.processNext()).isTrue();
      assertThat(attempts.get()).isEqualTo(1);
      clock.advance(Duration.ofSeconds(14));
      assertThat(worker.processNext()).isFalse();

      // Attempt 2 fails -> backoff 45s
      clock.advance(Duration.ofSeconds(1));
      assertThat(worker.processNext()).isTrue();
      assertThat(attempts.get()).isEqualTo(2);
      clock.advance(Duration.ofSeconds(44));
      assertThat(worker.processNext()).isFalse();

      // Attempt 3 fails -> permanently failed in failed_jobs table
      clock.advance(Duration.ofSeconds(1));
      assertThat(worker.processNext()).isTrue();
      assertThat(attempts.get()).isEqualTo(3);
      assertThat(failedCallbacks).containsExactly("order:101");

      List<FailedJob> failed = new ArrayList<>();
      app.run(() -> {
        assertThat(Queue.size("default")).isZero();
        failed.addAll(Queue.driver().failedJobs());
      });
      assertThat(failed).hasSize(1);
      FailedJob record = failed.getFirst();
      assertThat(record.connection()).isEqualTo("database");
      assertThat(record.name()).isEqualTo("orders.process");

      // Retry from failed_jobs table
      failNow[0] = false;
      app.run(() -> {
        assertThat(Queue.driver().retryFailed(record.uuid())).isTrue();
        assertThat(Queue.driver().failedJobs()).isEmpty();
      });
      assertThat(worker.processNext()).isTrue();
      assertThat(attempts.get()).isEqualTo(4);
      app.run(() -> assertThat(Queue.size("default")).isZero());

      // Stalled reserved job reclamation after retryAfter
      app.run(() -> {
        QueueDriver d = Queue.driver();
        d.push("stalled", "orders.process", "{\"order_id\":9,\"amount_cents\":10}", clock.instant(), null);
        QueuedJob claimed = d.pop("stalled", Duration.ofSeconds(30));
        assertThat(claimed).isNotNull();
        assertThat(claimed.attempts()).isEqualTo(1);
        assertThat(d.pop("stalled", Duration.ofSeconds(30))).isNull();

        clock.advance(Duration.ofSeconds(30));
        QueuedJob reclaimed = d.pop("stalled", Duration.ofSeconds(30));
        assertThat(reclaimed).isNotNull();
        assertThat(reclaimed.attempts()).isEqualTo(2);

        // Lease fencing: stale Worker A finishing late cannot delete, release, or fail Worker B's reclaimed job
        d.delete(claimed);
        d.release(claimed, Duration.ZERO, 1);
        d.fail(claimed, new IllegalStateException("stale failure"));
        assertThat(d.size("stalled")).isEqualTo(1);
        assertThat(d.failedJobs()).isEmpty();
        assertThat(d.pop("stalled", Duration.ofSeconds(30))).isNull();

        // Worker B (current lease holder) completes normally
        d.delete(reclaimed);
        assertThat(d.size("stalled")).isZero();
      });
    }
  }

  @Test
  void databaseDriverReleasesOnTooManyAttemptsExceptionAndHonorsRealTransactionAfterCommit()
      throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    List<String> executed = new ArrayList<>();

    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:" + tempDir.resolve("tx-queue.db"),
            "QUEUE_CONNECTION", "database")))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .driver("database", DatabaseQueue::driver)
                .job(DbQueueOrderJob.class, job -> job
                    .tries(4)
                    .maxExceptions(1)
                    .backoff(Duration.ofMinutes(10))
                    .handle(p -> {
                      RateLimit.attempt("db-order", Limit.per(1, Duration.ofSeconds(12)));
                      executed.add("order:" + p.orderId() + ":attempt=" + JobContext.current().attempts());
                    }))
                .handle(DbQueueImmediateJob.class, p -> executed.add("immediate:" + p.label()))
                .boot())
        .build();

    try (app) {
      app.run(QueueSchema::createTables);

      // Rolled-back DB transaction discards normal afterCommit job; memory driver proves
      // AtDispatchJob & beforeCommit bypass afterCommit deferral immediately!
      assertThatThrownBy(() -> app.call(() -> {
        DB.transaction(() -> {
          Queue.dispatch(new DbQueueOrderJob(1, 100));
          Queue.of(new DbQueueImmediateJob("kept-on-rollback")).onConnection("memory").dispatch();
          Queue.of(new DbQueueOrderJob(2, 200)).onConnection("memory").beforeCommit().dispatch();
          throw new IllegalStateException("rollback!");
        });
        return null;
      })).hasMessage("rollback!");

      app.run(() -> {
        assertThat(Queue.size("default")).isZero();
        assertThat(Queue.driver("memory").size("default")).isEqualTo(2);
      });

      // Committed DB transaction: immediate/beforeCommit visible inside TX, normal afterCommit only after commit
      app.call(() -> {
        DB.transaction(() -> {
          Queue.dispatch(new DbQueueOrderJob(3, 300));
          assertThat(Queue.size("default")).isZero();
          Queue.dispatch(new DbQueueImmediateJob("visible-in-tx"));
          Queue.of(new DbQueueOrderJob(2, 200)).beforeCommit().dispatch();
          assertThat(Queue.size("default")).isEqualTo(2);
        });
        return null;
      });
      app.run(() -> assertThat(Queue.size("default")).isEqualTo(3));

      // Process database queue jobs: immediate runs, order 2 consumes rate limit, order 3 hits
      // TooManyAttemptsException -> released 12s!
      QueueWorker worker = QueueWorker.of(app);
      assertThat(worker.drain()).isEqualTo(3);
      assertThat(executed).containsExactly("immediate:visible-in-tx", "order:2:attempt=1");
      app.run(() -> {
        assertThat(Queue.size("default")).isEqualTo(1);
        assertThat(Queue.driver().failedJobs()).isEmpty();
      });

      clock.advance(Duration.ofSeconds(12));
      assertThat(worker.processNext()).isTrue();
      assertThat(executed).containsExactly(
          "immediate:visible-in-tx", "order:2:attempt=1", "order:3:attempt=2");

      // QueueFake also respects real DB transaction rollbacks
      try (QueueFake fake = QueueFake.on(app)) {
        assertThatThrownBy(() -> app.call(() -> {
          DB.transaction(() -> {
            Queue.dispatch(new DbQueueOrderJob(99, 999));
            throw new IllegalStateException("abort");
          });
          return null;
        })).hasMessage("abort");
        fake.assertNothingPushed();

        app.call(() -> {
          DB.transaction(() -> Queue.dispatch(new DbQueueOrderJob(100, 1000)));
          return null;
        });
        fake.assertPushedTimes(DbQueueOrderJob.class, 1);
      }
    }
  }
}
