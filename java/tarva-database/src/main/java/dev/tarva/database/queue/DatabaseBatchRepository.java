package dev.tarva.database.queue;

import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.Identifiers;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import dev.tarva.json.Json;
import dev.tarva.queue.Batch;
import dev.tarva.queue.BatchRepository;
import dev.tarva.queue.QueueException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Durable database-backed [BatchRepository] persisting batch state in `job_batches` using atomic
/// SQL counter updates so `Queue.batch` survives process restarts and multi-worker execution.
public final class DatabaseBatchRepository implements BatchRepository {

  private final Database db;
  private final String table;

  public DatabaseBatchRepository(Database db) {
    this(db, QueueSchema.DEFAULT_BATCHES_TABLE);
  }

  public DatabaseBatchRepository(Database db, String table) {
    this.db = db;
    this.table = Identifiers.check(table);
  }

  @Override
  public Batch create(
      String id, String name, int totalJobs, boolean allowFailures, Instant createdAt) {
    Instant storedCreatedAt = db.timePrecision().truncate(createdAt);
    Instant finishedAt = totalJobs == 0 ? storedCreatedAt : null;
    Values row =
        Values.of(
                "id", id,
                "name", name,
                "total_jobs", totalJobs,
                "pending_jobs", totalJobs,
                "failed_jobs", 0)
            .with("failed_job_ids", "[]")
            .with("allow_failures", allowFailures)
            .with("cancelled_at", null)
            .with("created_at", storedCreatedAt)
            .with("finished_at", finishedAt);
    db.table(table).insert(row);
    return new Batch(
        id,
        name,
        totalJobs,
        totalJobs,
        0,
        List.of(),
        allowFailures,
        false,
        storedCreatedAt,
        null,
        finishedAt);
  }

  @Override
  public @Nullable Batch find(String id) {
    List<Batch> rows =
        db.table(table)
            .select(
                "id",
                "name",
                "total_jobs",
                "pending_jobs",
                "failed_jobs",
                "failed_job_ids",
                "allow_failures",
                "cancelled_at",
                "created_at",
                "finished_at")
            .whereEq("id", id)
            .limit(1)
            .get(DatabaseBatchRepository::mapBatch);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  @Override
  public Batch recordSuccess(String id, Instant now) {
    Instant ts = db.timePrecision().truncate(now);
    String pendingCol = Identifiers.quote(db.dialect(), "pending_jobs");
    String finishedCol = Identifiers.quote(db.dialect(), "finished_at");
    return inTx(() -> {
      // Evaluate finished_at before decrementing pending_jobs so MySQL, PostgreSQL, and SQLite
      // all agree on the pre-update pending_jobs value.
      long updated =
          db.table(table)
              .whereEq("id", id)
              .update(
                  Values.of(
                      "finished_at",
                      DB.raw(
                          "case when " + finishedCol + " is null and " + pendingCol
                              + " <= 1 then ? else " + finishedCol + " end",
                          ts),
                      "pending_jobs",
                      DB.raw(
                          "case when " + pendingCol + " > 0 then " + pendingCol
                              + " - 1 else 0 end")));
      if (updated == 0) {
        throw new QueueException("unknown batch id: " + id);
      }
      return requireBatch(id);
    });
  }

  @Override
  public Batch recordFailure(String id, String jobId, Instant now) {
    Instant ts = db.timePrecision().truncate(now);
    String pendingCol = Identifiers.quote(db.dialect(), "pending_jobs");
    String failedCol = Identifiers.quote(db.dialect(), "failed_jobs");
    String cancelledCol = Identifiers.quote(db.dialect(), "cancelled_at");
    String finishedCol = Identifiers.quote(db.dialect(), "finished_at");
    return inTx(() -> {
      List<Batch> rows =
          db.table(table)
              .select(
                  "id",
                  "name",
                  "total_jobs",
                  "pending_jobs",
                  "failed_jobs",
                  "failed_job_ids",
                  "allow_failures",
                  "cancelled_at",
                  "created_at",
                  "finished_at")
              .whereEq("id", id)
              .limit(1)
              .lockForUpdate()
              .get(DatabaseBatchRepository::mapBatch);
      if (rows.isEmpty()) {
        throw new QueueException("unknown batch id: " + id);
      }
      Batch current = rows.getFirst();
      List<String> failedIds = new ArrayList<>(current.failedJobIds().size() + 1);
      failedIds.addAll(current.failedJobIds());
      failedIds.add(jobId);
      String failedJson = Json.string(failedIds);

      Values set;
      if (current.allowFailures()) {
        set =
            Values.of(
                    "finished_at",
                    DB.raw(
                        "case when " + finishedCol + " is null and " + pendingCol
                            + " <= 1 then ? else " + finishedCol + " end",
                        ts),
                    "pending_jobs",
                    DB.raw(
                        "case when " + pendingCol + " > 0 then " + pendingCol + " - 1 else 0 end"),
                    "failed_jobs",
                    DB.raw(failedCol + " + 1"))
                .with("failed_job_ids", failedJson);
      } else {
        set =
            Values.of(
                    "cancelled_at",
                    DB.raw(
                        "case when " + cancelledCol + " is null then ? else " + cancelledCol
                            + " end",
                        ts),
                    "finished_at",
                    DB.raw(
                        "case when " + finishedCol + " is null then ? else " + finishedCol + " end",
                        ts),
                    "pending_jobs",
                    DB.raw(
                        "case when " + pendingCol + " > 0 then " + pendingCol + " - 1 else 0 end"),
                    "failed_jobs",
                    DB.raw(failedCol + " + 1"))
                .with("failed_job_ids", failedJson);
      }
      db.table(table).whereEq("id", id).update(set);
      return requireBatch(id);
    });
  }

  @Override
  public Batch addJobs(String id, int count) {
    if (count < 0) {
      throw new IllegalArgumentException("count must be >= 0");
    }
    String totalCol = Identifiers.quote(db.dialect(), "total_jobs");
    String pendingCol = Identifiers.quote(db.dialect(), "pending_jobs");
    return inTx(() -> {
      long updated =
          db.table(table)
              .whereEq("id", id)
              .update(
                  Values.of(
                      "total_jobs", DB.raw(totalCol + " + ?", count),
                      "pending_jobs", DB.raw(pendingCol + " + ?", count),
                      "finished_at", null));
      if (updated == 0) {
        throw new QueueException("unknown batch id: " + id);
      }
      return requireBatch(id);
    });
  }

  @Override
  public Batch cancel(String id, Instant now) {
    Instant ts = db.timePrecision().truncate(now);
    String cancelledCol = Identifiers.quote(db.dialect(), "cancelled_at");
    String finishedCol = Identifiers.quote(db.dialect(), "finished_at");
    return inTx(() -> {
      long updated =
          db.table(table)
              .whereEq("id", id)
              .update(
                  Values.of(
                      "cancelled_at",
                      DB.raw(
                          "case when " + cancelledCol + " is null then ? else " + cancelledCol
                              + " end",
                          ts),
                      "finished_at",
                      DB.raw(
                          "case when " + finishedCol + " is null then ? else " + finishedCol
                              + " end",
                          ts)));
      if (updated == 0) {
        throw new QueueException("unknown batch id: " + id);
      }
      return requireBatch(id);
    });
  }

  private Batch requireBatch(String id) {
    Batch batch = find(id);
    if (batch == null) {
      throw new QueueException("unknown batch id: " + id);
    }
    return batch;
  }

  private <T> T inTx(Callable<T> work) {
    try {
      return db.transactionValueWithAttempts(5, work);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new QueueException("database batch repository operation failed", e);
    }
  }

  private static Batch mapBatch(Row row) {
    Instant cancelledAt = row.instantOrNull("cancelled_at");
    Instant createdAt = row.instant("created_at");
    Instant finishedAt = row.instantOrNull("finished_at");
    List<String> failedIds = decodeFailedIds(row.string("failed_job_ids"));
    return new Batch(
        row.string("id"),
        row.string("name"),
        row.intValue("total_jobs"),
        row.intValue("pending_jobs"),
        row.intValue("failed_jobs"),
        failedIds,
        row.bool("allow_failures"),
        cancelledAt != null,
        createdAt,
        cancelledAt,
        finishedAt);
  }

  private static List<String> decodeFailedIds(String json) {
    if (json.isBlank() || "[]".equals(json.strip())) {
      return List.of();
    }
    List<?> raw = Json.read(json.getBytes(StandardCharsets.UTF_8), List.class);
    List<String> out = new ArrayList<>(raw.size());
    for (Object item : raw) {
      out.add(String.valueOf(item));
    }
    return out;
  }
}
