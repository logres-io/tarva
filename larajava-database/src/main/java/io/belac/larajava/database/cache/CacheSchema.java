package io.belac.larajava.database.cache;

import io.belac.larajava.database.schema.Schema;

/// Schema helper creating the `cache`, `cache_locks`, and `cache_semaphores` tables for
/// [DatabaseCacheStore].
public final class CacheSchema {

  public static final String DEFAULT_TABLE = "cache";
  public static final String DEFAULT_LOCK_TABLE = "cache_locks";
  public static final String DEFAULT_SEMAPHORE_TABLE = "cache_semaphores";

  private CacheSchema() {}

  public static void createTables() {
    createTables(DEFAULT_TABLE, DEFAULT_LOCK_TABLE, DEFAULT_SEMAPHORE_TABLE);
  }

  public static void createTables(String cacheTable, String lockTable) {
    createTables(cacheTable, lockTable, DEFAULT_SEMAPHORE_TABLE);
  }

  public static void createTables(String cacheTable, String lockTable, String semaphoreTable) {
    Schema.create(cacheTable, t -> {
      t.string("key").primary();
      t.binary("value");
      t.bigInteger("expires_at_ms").index();
    });
    Schema.create(lockTable, t -> {
      t.string("name").primary();
      t.string("owner");
      t.bigInteger("expires_at_ms").index();
    });
    Schema.create(semaphoreTable, t -> {
      t.id();
      t.string("name");
      t.string("owner");
      t.bigInteger("expires_at_ms").index();
      t.unique("name", "owner");
      t.index("name", "expires_at_ms");
    });
  }
}
