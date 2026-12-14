package dev.seroni.database.queue;

import dev.seroni.database.schema.Schema;

/// Schema helper creating the `jobs` and `failed_jobs` tables for [DatabaseQueueDriver].
public final class QueueSchema {

  public static final String DEFAULT_TABLE = "jobs";
  public static final String DEFAULT_FAILED_TABLE = "failed_jobs";

  private QueueSchema() {}

  public static void createTables() {
    createTables(DEFAULT_TABLE, DEFAULT_FAILED_TABLE);
  }

  public static void createTables(String jobsTable, String failedTable) {
    Schema.create(jobsTable, t -> {
      t.id();
      t.string("queue").index();
      t.string("name");
      t.text("payload");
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
      t.text("payload");
      t.text("exception");
      t.bigInteger("failed_at_ms").index();
    });
  }
}
