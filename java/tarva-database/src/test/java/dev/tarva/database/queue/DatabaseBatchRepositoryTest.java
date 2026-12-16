package dev.tarva.database.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.concurrent.Threads;
import dev.tarva.config.Env;
import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseConfig;
import dev.tarva.foundation.Application;
import dev.tarva.queue.Batch;
import dev.tarva.queue.Queue;
import dev.tarva.queue.QueueException;
import dev.tarva.queue.QueueManager;
import dev.tarva.queue.QueueWorker;
import dev.tarva.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DatabaseBatchRepositoryTest {

  @TempDir
  Path tempDir;

  @Test
  void batchStateSurvivesFreshRepositoryAndAppRestart() {
    Instant t0 = Instant.parse("2026-12-16T10:00:00Z");
    Path dbPath = tempDir.resolve("batches-restart.db");
    String url = "sqlite:" + dbPath.toAbsolutePath();

    try (Threads threads = Threads.create(1);
        Database db1 = Database.open(DatabaseConfig.of(url), threads, new MutableClock(t0))) {
      DB.using(db1, () -> QueueSchema.createBatchesTable());
      DatabaseBatchRepository repo1 = new DatabaseBatchRepository(db1);

      Batch created = repo1.create("batch-1", "import-users", 3, false, t0);
      assertThat(created.id()).isEqualTo("batch-1");
      assertThat(created.name()).isEqualTo("import-users");
      assertThat(created.totalJobs()).isEqualTo(3);
      assertThat(created.pendingJobs()).isEqualTo(3);
      assertThat(created.failedJobs()).isZero();
      assertThat(created.finished()).isFalse();
      assertThat(created.cancelled()).isFalse();

      Batch afterOne = repo1.recordSuccess("batch-1", t0.plusSeconds(5));
      assertThat(afterOne.pendingJobs()).isEqualTo(2);
      assertThat(afterOne.processedJobs()).isEqualTo(1);
      assertThat(afterOne.finished()).isFalse();
    }

    // Reopen fresh Database + fresh DatabaseBatchRepository pointing at the same SQLite file.
    try (Threads threads = Threads.create(1);
        Database db2 = Database.open(DatabaseConfig.of(url), threads, new MutableClock(t0))) {
      DatabaseBatchRepository repo2 = new DatabaseBatchRepository(db2);
      Batch reloaded = repo2.find("batch-1");
      assertThat(reloaded).isNotNull();
      assertThat(reloaded.name()).isEqualTo("import-users");
      assertThat(reloaded.totalJobs()).isEqualTo(3);
      assertThat(reloaded.pendingJobs()).isEqualTo(2);
      assertThat(reloaded.finished()).isFalse();

      Batch expanded = repo2.addJobs("batch-1", 1);
      assertThat(expanded.totalJobs()).isEqualTo(4);
      assertThat(expanded.pendingJobs()).isEqualTo(3);
      assertThat(expanded.finished()).isFalse();

      repo2.recordSuccess("batch-1", t0.plusSeconds(10));
      repo2.recordSuccess("batch-1", t0.plusSeconds(15));
      Batch finished = repo2.recordSuccess("batch-1", t0.plusSeconds(20));
      assertThat(finished.pendingJobs()).isZero();
      assertThat(finished.progress()).isEqualTo(100);
      assertThat(finished.finished()).isTrue();
      assertThat(finished.finishedAt()).isEqualTo(t0.plusSeconds(20));

      assertThat(repo2.find("non-existent")).isNull();
      assertThatThrownBy(() -> repo2.recordSuccess("non-existent", t0))
          .isInstanceOf(QueueException.class);
    }
  }

  @Test
  void allowFailuresCancellationAndFailedJobTrackingPersistInDatabase() {
    Instant t0 = Instant.parse("2026-12-16T11:00:00Z");
    Path dbPath = tempDir.resolve("batches-failures.db");
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(DatabaseConfig.of("sqlite:" + dbPath), threads, new MutableClock(t0))) {
      DB.using(db, () -> QueueSchema.createBatchesTable());
      DatabaseBatchRepository repo = new DatabaseBatchRepository(db);

      // allowFailures = true: does not cancel on failure, tracks failedJobIds, finishes when last job completes
      repo.create("allow-batch", "bulk-email", 3, true, t0);
      Batch f1 = repo.recordFailure("allow-batch", "job-10", t0.plusSeconds(2));
      assertThat(f1.cancelled()).isFalse();
      assertThat(f1.finished()).isFalse();
      assertThat(f1.pendingJobs()).isEqualTo(2);
      assertThat(f1.failedJobs()).isEqualTo(1);
      assertThat(f1.failedJobIds()).containsExactly("job-10");

      Batch f2 = repo.recordSuccess("allow-batch", t0.plusSeconds(4));
      assertThat(f2.pendingJobs()).isEqualTo(1);
      assertThat(f2.finished()).isFalse();

      Batch f3 = repo.recordFailure("allow-batch", "job-12", t0.plusSeconds(6));
      assertThat(f3.cancelled()).isFalse();
      assertThat(f3.finished()).isTrue();
      assertThat(f3.finishedAt()).isEqualTo(t0.plusSeconds(6));
      assertThat(f3.pendingJobs()).isZero();
      assertThat(f3.failedJobs()).isEqualTo(2);
      assertThat(f3.failedJobIds()).containsExactly("job-10", "job-12");

      // allowFailures = false: cancels and finishes immediately on first failure
      repo.create("strict-batch", "strict-import", 3, false, t0);
      Batch strictFailed = repo.recordFailure("strict-batch", "job-99", t0.plusSeconds(8));
      assertThat(strictFailed.cancelled()).isTrue();
      assertThat(strictFailed.cancelledAt()).isEqualTo(t0.plusSeconds(8));
      assertThat(strictFailed.finished()).isTrue();
      assertThat(strictFailed.finishedAt()).isEqualTo(t0.plusSeconds(8));
      assertThat(strictFailed.failedJobIds()).containsExactly("job-99");

      // Explicit cancel is idempotent and preserves first cancelledAt/finishedAt timestamps
      repo.create("cancel-batch", "cancellable", 2, true, t0);
      Batch cancelled = repo.cancel("cancel-batch", t0.plusSeconds(12));
      assertThat(cancelled.cancelled()).isTrue();
      assertThat(cancelled.cancelledAt()).isEqualTo(t0.plusSeconds(12));
      assertThat(cancelled.finishedAt()).isEqualTo(t0.plusSeconds(12));

      Batch cancelledAgain = repo.cancel("cancel-batch", t0.plusSeconds(30));
      assertThat(cancelledAgain.cancelledAt()).isEqualTo(t0.plusSeconds(12));
      assertThat(cancelledAgain.finishedAt()).isEqualTo(t0.plusSeconds(12));
    }
  }

  @Test
  void queueBatchEndToEndWithDatabaseQueueDriverAndBatchRepository() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-16T12:00:00Z"));
    List<String> events = new CopyOnWriteArrayList<>();

    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "DATABASE_URL", "sqlite:" + tempDir.resolve("e2e-batch.db"),
                        "QUEUE_CONNECTION", "database")))
            .withClock(clock)
            .withServices(Database.KEY, Database::boot)
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .driver("database", DatabaseQueue::driver)
                    .batchRepository(DatabaseQueue::batches)
                    .job(
                        DbQueueOrderJob.class,
                        job ->
                            job.name("orders.batch")
                                .tries(1)
                                .handle(
                                    p -> {
                                      events.add("run:" + p.orderId());
                                      if (p.orderId() == 999L) {
                                        throw new IllegalStateException("bad order");
                                      }
                                    }))
                    .boot())
            .build()) {
      app.run(
          () -> {
            QueueSchema.createTables();
            QueueSchema.createBatchesTable();
          });

      // 1. Successful batch with progress, then, and finally callbacks
      AtomicReference<String> okBatchId = new AtomicReference<>();
      app.run(
          () -> {
            Batch batch =
                Queue.batch(new DbQueueOrderJob(1, 100), new DbQueueOrderJob(2, 200))
                    .name("orders-ok")
                    .progress(b -> events.add("progress:" + b.processedJobs()))
                    .then(b -> events.add("then:" + b.name()))
                    .finallyDo(b -> events.add("finally:" + b.totalJobs()))
                    .dispatch();
            okBatchId.set(batch.id());
          });

      clock.advance(Duration.ofSeconds(5));
      assertThat(QueueWorker.of(app).drain()).isEqualTo(2);

      AtomicReference<Batch> loadedOk = new AtomicReference<>();
      app.run(() -> loadedOk.set(Queue.findBatch(okBatchId.get())));
      assertThat(loadedOk.get()).isNotNull();
      assertThat(loadedOk.get().finished()).isTrue();
      assertThat(loadedOk.get().failedJobs()).isZero();
      assertThat(loadedOk.get().progress()).isEqualTo(100);
      assertThat(events)
          .contains("run:1", "run:2", "progress:1", "progress:2", "then:orders-ok", "finally:2");

      // 2. Failing batch without allowFailures cancels remaining jobs
      events.clear();
      AtomicReference<String> failBatchId = new AtomicReference<>();
      app.run(
          () -> {
            Batch batch =
                Queue.batch(new DbQueueOrderJob(999, 0), new DbQueueOrderJob(3, 300))
                    .name("orders-strict")
                    .then(b -> events.add("then-should-not-run"))
                    .onFailure((b, err) -> events.add("failure:" + err.getMessage()))
                    .finallyDo(b -> events.add("finally:cancelled=" + b.cancelled()))
                    .dispatch();
            failBatchId.set(batch.id());
          });

      assertThat(QueueWorker.of(app).drain()).isEqualTo(2);
      AtomicReference<Batch> loadedFail = new AtomicReference<>();
      app.run(() -> loadedFail.set(Queue.findBatch(failBatchId.get())));
      assertThat(loadedFail.get()).isNotNull();
      assertThat(loadedFail.get().cancelled()).isTrue();
      assertThat(loadedFail.get().failedJobs()).isEqualTo(1);
      assertThat(loadedFail.get().failedJobIds()).hasSize(1);
      assertThat(events)
          .containsExactly("run:999", "failure:bad order", "finally:cancelled=true");

      // 3. Failing batch WITH allowFailures continues remaining jobs and records failed job ID
      events.clear();
      AtomicReference<String> allowBatchId = new AtomicReference<>();
      app.run(
          () -> {
            Batch batch =
                Queue.batch(new DbQueueOrderJob(999, 0), new DbQueueOrderJob(4, 400))
                    .name("orders-allow")
                    .allowFailures()
                    .onFailure((b, err) -> events.add("failure:" + b.failedJobs()))
                    .finallyDo(b -> events.add("finally:failed=" + b.failedJobs()))
                    .dispatch();
            allowBatchId.set(batch.id());
          });

      assertThat(QueueWorker.of(app).drain()).isEqualTo(2);
      AtomicReference<Batch> loadedAllow = new AtomicReference<>();
      app.run(() -> loadedAllow.set(Queue.findBatch(allowBatchId.get())));
      assertThat(loadedAllow.get()).isNotNull();
      assertThat(loadedAllow.get().cancelled()).isFalse();
      assertThat(loadedAllow.get().finished()).isTrue();
      assertThat(loadedAllow.get().failedJobs()).isEqualTo(1);
      assertThat(loadedAllow.get().processedJobs()).isEqualTo(2);
      assertThat(events).contains("run:999", "run:4", "failure:1", "finally:failed=1");
    }
  }
}
