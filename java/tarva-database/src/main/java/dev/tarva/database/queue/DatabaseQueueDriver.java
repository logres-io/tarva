package dev.tarva.database.queue;

import dev.tarva.database.Database;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import dev.tarva.queue.FailedJob;
import dev.tarva.queue.QueueDriver;
import dev.tarva.queue.QueueException;
import dev.tarva.queue.QueuedJob;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Database-backed [QueueDriver] persisting active jobs in `jobs` and failed jobs in `failed_jobs`.
public final class DatabaseQueueDriver implements QueueDriver {

  private final Database db;
  private final InstantSource clock;
  private final String jobsTable;
  private final String failedTable;

  public DatabaseQueueDriver(Database db, InstantSource clock) {
    this(db, clock, QueueSchema.DEFAULT_TABLE, QueueSchema.DEFAULT_FAILED_TABLE);
  }

  public DatabaseQueueDriver(
      Database db, InstantSource clock, String jobsTable, String failedTable) {
    this.db = db;
    this.clock = clock;
    this.jobsTable = jobsTable;
    this.failedTable = failedTable;
  }

  @Override
  public String driverName() {
    return "database";
  }

  @Override
  public String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    long nowMs = clock.instant().toEpochMilli();
    Values row =
        Values.of(
                "queue", queue,
                "name", jobName,
                "payload", payloadJson,
                "attempts", 0,
                "exceptions", 0)
            .with("reserved_at_ms", null)
            .with("available_at_ms", availableAt.toEpochMilli())
            .with("created_at_ms", nowMs)
            .with("retry_until_ms", retryUntil == null ? null : retryUntil.toEpochMilli());
    long id = db.table(jobsTable).insertGetId(row);
    return Long.toString(id);
  }

  @Override
  public @Nullable QueuedJob pop(String queue, Duration retryAfter) {
    long nowMs = clock.instant().toEpochMilli();
    long staleMs = nowMs - retryAfter.toMillis();
    return inTx(() -> {
      List<QueuedJob> rows = db.table(jobsTable)
          .select(
              "id",
              "queue",
              "name",
              "payload",
              "attempts",
              "exceptions",
              "available_at_ms",
              "created_at_ms",
              "retry_until_ms")
          .whereEq("queue", queue)
          .whereLe("available_at_ms", nowMs)
          .whereGroup(q -> q.whereNull("reserved_at_ms").orWhereLe("reserved_at_ms", staleMs))
          .orderBy("id")
          .limit(1)
          .lockForUpdateSkipLocked()
          .get(DatabaseQueueDriver::mapQueuedJob);
      if (rows.isEmpty()) {
        return null;
      }
      QueuedJob found = rows.getFirst();
      int nextAttempts = found.attempts() + 1;
      long id = Long.parseLong(found.id());
      db.table(jobsTable)
          .whereEq("id", id)
          .update(Values.of("attempts", nextAttempts, "reserved_at_ms", nowMs));
      return new QueuedJob(
          found.id(),
          found.queue(),
          found.name(),
          found.payloadJson(),
          nextAttempts,
          found.exceptions(),
          found.createdAt(),
          found.availableAt(),
          found.retryUntil());
    });
  }

  @Override
  public void delete(QueuedJob job) {
    db.table(jobsTable)
        .whereEq("id", Long.parseLong(job.id()))
        .whereEq("attempts", job.attempts())
        .whereNotNull("reserved_at_ms")
        .delete();
  }

  @Override
  public void release(QueuedJob job, Duration delay, int exceptions) {
    long availableMs = clock.instant().plus(delay).toEpochMilli();
    db.table(jobsTable)
        .whereEq("id", Long.parseLong(job.id()))
        .whereEq("attempts", job.attempts())
        .whereNotNull("reserved_at_ms")
        .update(
            Values.of("available_at_ms", availableMs, "exceptions", exceptions)
                .with("reserved_at_ms", null));
  }

  @Override
  public void fail(QueuedJob job, Throwable error) {
    FailedJob failure =
        new FailedJob(
            UUID.randomUUID().toString(),
            driverName(),
            job.queue(),
            job.name(),
            job.payloadJson(),
            FailedJob.formatException(error),
            clock.instant());
    inTx(() -> {
      long deleted =
          db.table(jobsTable)
              .whereEq("id", Long.parseLong(job.id()))
              .whereEq("attempts", job.attempts())
              .whereNotNull("reserved_at_ms")
              .delete();
      if (deleted == 0) {
        return null;
      }
      recordFailed(failure);
      return null;
    });
  }

  @Override
  public void recordFailed(FailedJob job) {
    db.table(failedTable)
        .insert(
            Values.of(
                    "uuid", job.uuid(),
                    "connection", job.connection(),
                    "queue", job.queue(),
                    "name", job.name(),
                    "payload", job.payloadJson())
                .with("exception", job.exception())
                .with("failed_at_ms", job.failedAt().toEpochMilli()));
  }

  @Override
  public long size(String queue) {
    return db.table(jobsTable).whereEq("queue", queue).count();
  }

  @Override
  public void clear(String queue) {
    db.table(jobsTable).whereEq("queue", queue).delete();
  }

  @Override
  public List<FailedJob> failedJobs() {
    return db.table(failedTable)
        .select("uuid", "connection", "queue", "name", "payload", "exception", "failed_at_ms")
        .orderByDesc("id")
        .get(DatabaseQueueDriver::mapFailedJob);
  }

  @Override
  public @Nullable FailedJob findFailed(String uuid) {
    List<FailedJob> rows = db.table(failedTable)
        .select("uuid", "connection", "queue", "name", "payload", "exception", "failed_at_ms")
        .whereEq("uuid", uuid)
        .limit(1)
        .get(DatabaseQueueDriver::mapFailedJob);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public boolean retryFailed(String uuid) {
    return inTx(() -> {
      FailedJob failed = findFailed(uuid);
      if (failed == null || !forgetFailed(uuid)) {
        return false; // unknown, or another call is retrying it
      }
      push(failed.queue(), failed.name(), failed.payloadJson(), clock.instant(), null);
      return true;
    });
  }

  @Override
  public boolean forgetFailed(String uuid) {
    return db.table(failedTable).whereEq("uuid", uuid).delete() > 0;
  }

  @Override
  public long flushFailed() {
    return db.table(failedTable).delete();
  }

  private <T> T inTx(Callable<T> work) {
    try {
      return db.transactionValueWithAttempts(5, work);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new QueueException("database queue operation failed", e);
    }
  }

  private static QueuedJob mapQueuedJob(Row row) {
    Long retryUntilMs = row.longOrNull("retry_until_ms");
    return new QueuedJob(
        Long.toString(row.longValue("id")),
        row.string("queue"),
        row.string("name"),
        row.string("payload"),
        row.intValue("attempts"),
        row.intValue("exceptions"),
        Instant.ofEpochMilli(row.longValue("created_at_ms")),
        Instant.ofEpochMilli(row.longValue("available_at_ms")),
        retryUntilMs == null ? null : Instant.ofEpochMilli(retryUntilMs));
  }

  private static FailedJob mapFailedJob(Row row) {
    return new FailedJob(
        row.string("uuid"),
        row.string("connection"),
        row.string("queue"),
        row.string("name"),
        row.string("payload"),
        row.string("exception"),
        Instant.ofEpochMilli(row.longValue("failed_at_ms")));
  }
}
