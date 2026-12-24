package dev.tarva.database.queue;

import dev.tarva.database.schema.Schema;

/// Schema helper creating the `jobs`, `failed_jobs`, and `job_batches` tables for
/// [DatabaseQueueDriver] and [DatabaseBatchRepository].
public final class QueueSchema {

  public static final String DEFAULT_TABLE = "jobs";
  public static final String DEFAULT_FAILED_TABLE = "failed_jobs";
  public static final String DEFAULT_BATCHES_TABLE = "job_batches";

  private QueueSchema() {}

  public static void createTables() {
    createTables(DEFAULT_TABLE, DEFAULT_FAILED_TABLE);
  }

  public static void createTables(String jobsTable, String failedTable) {
    Schema.create(jobsTable, t -> {
      t.id();
      t.string("queue").index();
      t.string("name");
      t.longText("payload");
      t.integer("attempts").defaultValue(0);
      t.integer("exceptions").defaultValue(0);
      t.bigInteger("reserved_at_ms").nullable();
      t.bigInteger("available_at_ms");
      t.bigInteger("created_at_ms");
      t.bigInteger("retry_until_ms").nullable();
      t.index("queue", "reserved_at_ms", "available_at_ms");
      t.index("queue", "available_at_ms", "id");
    });
    Schema.create(failedTable, t -> {
      t.id();
      t.string("uuid").unique();
      t.string("connection");
      t.string("queue");
      t.string("name");
      t.longText("payload");
      t.longText("exception");
      t.bigInteger("failed_at_ms").index();
    });
  }

  /// Creates the default `job_batches` table for [DatabaseBatchRepository].
  public static void createBatchesTable() {
    createBatchesTable(DEFAULT_BATCHES_TABLE);
  }

  /// Creates a job batches table with the given name for [DatabaseBatchRepository].
  public static void createBatchesTable(String batchesTable) {
    Schema.create(batchesTable, t -> {
      t.string("id").primary();
      t.string("name");
      t.integer("total_jobs").defaultValue(0);
      t.integer("pending_jobs").defaultValue(0);
      t.integer("failed_jobs").defaultValue(0);
      t.longText("failed_job_ids");
      t.bool("allow_failures").defaultValue(false);
      t.timestamp("cancelled_at").nullable();
      t.timestamp("created_at").index();
      t.timestamp("finished_at").nullable();
    });
  }
}
