package dev.seroni.database.queue;

import dev.seroni.database.Database;
import dev.seroni.foundation.BootContext;
import dev.seroni.queue.QueueDriver;
import dev.seroni.queue.QueueManager;

/// Boot helpers wiring [DatabaseQueueDriver] into [QueueManager].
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

  /// Convenience boot helper registering `"database"` alongside built-in queue drivers.
  public static QueueManager boot(BootContext ctx) {
    return QueueManager.builder().driver("database", DatabaseQueue::driver).boot().apply(ctx);
  }
}
