package dev.tarva.database.queue;

import dev.tarva.database.Database;
import dev.tarva.foundation.BootContext;
import dev.tarva.queue.BatchRepository;
import dev.tarva.queue.QueueDriver;
import dev.tarva.queue.QueueManager;

/// Boot helpers wiring [DatabaseQueueDriver] and [DatabaseBatchRepository] into [QueueManager].
public final class DatabaseQueue {

  private DatabaseQueue() {}

  /// Creates a [DatabaseQueueDriver] from the booted [Database] and `DB_QUEUE_TABLE` /
  /// `DB_QUEUE_FAILED_TABLE` config, suitable for `QueueManager.builder().driver("database", DatabaseQueue::driver)`.
  public static QueueDriver driver(BootContext ctx) {
    Database db = ctx.service(Database.KEY);
    String jobsTable = ctx.config().string("db.queue.table", QueueSchema.DEFAULT_TABLE);
    String failedTable =
        ctx.config().string("db.queue.failed_table", QueueSchema.DEFAULT_FAILED_TABLE);
    return new DatabaseQueueDriver(db, ctx.clock(), jobsTable, failedTable);
  }

  /// Creates a [DatabaseBatchRepository] using the default `job_batches` table.
  public static BatchRepository batches(Database db) {
    return new DatabaseBatchRepository(db);
  }

  /// Creates a [DatabaseBatchRepository] using a custom batches table name.
  public static BatchRepository batches(Database db, String table) {
    return new DatabaseBatchRepository(db, table);
  }

  /// Creates a [DatabaseBatchRepository] from the booted [Database] and `DB_QUEUE_BATCHES_TABLE`
  /// config, suitable for `QueueManager.builder().batchRepository(DatabaseQueue::batches)`.
  public static BatchRepository batches(BootContext ctx) {
    Database db = ctx.service(Database.KEY);
    String batchesTable =
        ctx.config().string("db.queue.batches_table", QueueSchema.DEFAULT_BATCHES_TABLE);
    return new DatabaseBatchRepository(db, batchesTable);
  }

  /// Convenience boot helper registering `"database"` and [DatabaseBatchRepository] alongside
  /// built-in queue drivers.
  public static QueueManager boot(BootContext ctx) {
    return QueueManager.builder()
        .driver("database", DatabaseQueue::driver)
        .batchRepository(DatabaseQueue::batches)
        .boot()
        .apply(ctx);
  }
}
