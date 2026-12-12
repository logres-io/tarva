package io.belac.larajava.database.cache;

import io.belac.larajava.cache.CacheManager;
import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.BootContext;

/// Boots a [CacheManager] with `database` (plus `memory`, `discard`, `failover`) registered.
public final class DatabaseCache {

  private DatabaseCache() {}

  public static CacheManager boot(BootContext ctx) {
    Database db = ctx.service(Database.KEY);
    String table = ctx.config().string("db.cache.table", CacheSchema.DEFAULT_TABLE);
    String lockTable = ctx.config().string("db.cache.lock_table", CacheSchema.DEFAULT_LOCK_TABLE);
    String semTable =
        ctx.config().string("db.cache.semaphore_table", CacheSchema.DEFAULT_SEMAPHORE_TABLE);
    CacheManager manager = CacheManager.base(ctx);
    manager.register("database", new DatabaseCacheStore(db, ctx.clock(), table, lockTable, semTable));
    manager.registerFailover(ctx.config());
    return manager;
  }
}
