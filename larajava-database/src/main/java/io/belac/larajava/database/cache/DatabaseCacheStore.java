package io.belac.larajava.database.cache;

import io.belac.larajava.cache.CacheException;
import io.belac.larajava.cache.CacheStore;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.Values;
import io.belac.larajava.foundation.Lottery;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Database-backed [CacheStore] persisting cache entries and atomic locks in `cache` and
/// `cache_locks` tables.
public final class DatabaseCacheStore implements CacheStore {

  private static final Lottery GC = Lottery.odds(2, 100);

  private final Database db;
  private final InstantSource clock;
  private final String table;
  private final String lockTable;
  private final String semaphoreTable;

  public DatabaseCacheStore(Database db, InstantSource clock) {
    this(
        db,
        clock,
        CacheSchema.DEFAULT_TABLE,
        CacheSchema.DEFAULT_LOCK_TABLE,
        CacheSchema.DEFAULT_SEMAPHORE_TABLE);
  }

  public DatabaseCacheStore(Database db, InstantSource clock, String table, String lockTable) {
    this(db, clock, table, lockTable, CacheSchema.DEFAULT_SEMAPHORE_TABLE);
  }

  public DatabaseCacheStore(
      Database db, InstantSource clock, String table, String lockTable, String semaphoreTable) {
    this.db = db;
    this.clock = clock;
    this.table = table;
    this.lockTable = lockTable;
    this.semaphoreTable = semaphoreTable;
  }

  @Override
  public @Nullable byte[] get(String key) {
    long now = nowMs();
    List<CacheDbRow> rows = db.table(table)
        .select("value", "expires_at_ms")
        .whereEq("key", key)
        .get(DatabaseCacheStore::mapCacheRow);
    if (rows.isEmpty()) {
      return null;
    }
    CacheDbRow row = rows.getFirst();
    if (row.expiresAtMs() <= now) {
      db.table(table).whereEq("key", key).whereLe("expires_at_ms", now).delete();
      return null;
    }
    return row.value();
  }

  @Override
  public void put(String key, byte[] value, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    if (ttl.isZero() || ttl.isNegative()) {
      forget(key);
      return;
    }
    long expires = now + ttl.toMillis();
    inTx(() -> {
      long updated = db.table(table).whereEq("key", key)
          .update(Values.of("value", value, "expires_at_ms", expires));
      if (updated == 0) {
        db.table(table).insert(Values.of("key", key, "value", value, "expires_at_ms", expires));
      }
      return null;
    });
  }

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    if (ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    long expires = now + ttl.toMillis();
    return inTx(() -> {
      List<CacheDbRow> rows = db.table(table)
          .select("value", "expires_at_ms")
          .whereEq("key", key)
          .lockForUpdate()
          .get(DatabaseCacheStore::mapCacheRow);
      if (rows.isEmpty()) {
        db.table(table).insert(Values.of("key", key, "value", value, "expires_at_ms", expires));
        return true;
      }
      if (rows.getFirst().expiresAtMs() <= now) {
        db.table(table).whereEq("key", key)
            .update(Values.of("value", value, "expires_at_ms", expires));
        return true;
      }
      return false;
    });
  }

  @Override
  public boolean touch(String key, Duration ttl) {
    long now = nowMs();
    long expires = now + ttl.toMillis();
    return db.table(table)
        .whereEq("key", key)
        .whereGt("expires_at_ms", now)
        .update(Values.of("expires_at_ms", expires)) > 0;
  }

  @Override
  public @Nullable Long increment(String key, long by) {
    long now = nowMs();
    return inTx(() -> {
      List<CacheDbRow> rows = db.table(table)
          .select("value", "expires_at_ms")
          .whereEq("key", key)
          .lockForUpdate()
          .get(DatabaseCacheStore::mapCacheRow);
      if (rows.isEmpty() || rows.getFirst().expiresAtMs() <= now) {
        return null;
      }
      long next = parseLong(rows.getFirst().value(), key) + by;
      byte[] encoded = Long.toString(next).getBytes(StandardCharsets.UTF_8);
      db.table(table).whereEq("key", key).update(Values.of("value", encoded));
      return next;
    });
  }

  @Override
  public long incrementOrAdd(String key, long by, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    long expires = now + ttl.toMillis();
    return inTx(() -> {
      List<CacheDbRow> rows = db.table(table)
          .select("value", "expires_at_ms")
          .whereEq("key", key)
          .lockForUpdate()
          .get(DatabaseCacheStore::mapCacheRow);
      if (rows.isEmpty()) {
        byte[] encoded = Long.toString(by).getBytes(StandardCharsets.UTF_8);
        db.table(table).insert(Values.of("key", key, "value", encoded, "expires_at_ms", expires));
        return by;
      }
      if (rows.getFirst().expiresAtMs() <= now) {
        byte[] encoded = Long.toString(by).getBytes(StandardCharsets.UTF_8);
        db.table(table).whereEq("key", key)
            .update(Values.of("value", encoded, "expires_at_ms", expires));
        return by;
      }
      long next = parseLong(rows.getFirst().value(), key) + by;
      byte[] encoded = Long.toString(next).getBytes(StandardCharsets.UTF_8);
      db.table(table).whereEq("key", key).update(Values.of("value", encoded));
      return next;
    });
  }

  @Override
  public void forget(String key) {
    db.table(table).whereEq("key", key).delete();
  }

  @Override
  public void flush() {
    db.table(table).delete();
  }

  @Override
  public long prune() {
    long now = nowMs();
    long removed = db.table(table).whereLe("expires_at_ms", now).delete();
    db.table(lockTable).whereLe("expires_at_ms", now).delete();
    db.table(semaphoreTable).whereLe("expires_at_ms", now).delete();
    return removed;
  }

  @Override
  public boolean acquireLock(String name, String owner, Duration ttl) {
    long now = nowMs();
    long expires = now + ttl.toMillis();
    return inTx(() -> {
      List<LockDbRow> rows = db.table(lockTable)
          .select("owner", "expires_at_ms")
          .whereEq("name", name)
          .lockForUpdate()
          .get(DatabaseCacheStore::mapLockRow);
      if (rows.isEmpty()) {
        db.table(lockTable).insert(Values.of("name", name, "owner", owner, "expires_at_ms", expires));
        return true;
      }
      if (rows.getFirst().expiresAtMs() <= now) {
        db.table(lockTable).whereEq("name", name)
            .update(Values.of("owner", owner, "expires_at_ms", expires));
        return true;
      }
      return false;
    });
  }

  @Override
  public boolean releaseLock(String name, String owner) {
    return db.table(lockTable)
        .whereEq("name", name)
        .whereEq("owner", owner)
        .delete() > 0;
  }

  @Override
  public boolean refreshLock(String name, String owner, Duration ttl) {
    long now = nowMs();
    long expires = now + ttl.toMillis();
    return inTx(() -> {
      List<LockDbRow> rows = db.table(lockTable)
          .select("owner", "expires_at_ms")
          .whereEq("name", name)
          .lockForUpdate()
          .get(DatabaseCacheStore::mapLockRow);
      if (rows.isEmpty()) {
        db.table(lockTable).insert(Values.of("name", name, "owner", owner, "expires_at_ms", expires));
        return true;
      }
      LockDbRow row = rows.getFirst();
      if (row.expiresAtMs() <= now || row.owner().equals(owner)) {
        db.table(lockTable).whereEq("name", name)
            .update(Values.of("owner", owner, "expires_at_ms", expires));
        return true;
      }
      return false;
    });
  }

  @Override
  public void forceReleaseLock(String name) {
    db.table(lockTable).whereEq("name", name).delete();
  }

  @Override
  public @Nullable String lockOwner(String name) {
    long now = nowMs();
    List<LockDbRow> rows = db.table(lockTable)
        .select("owner", "expires_at_ms")
        .whereEq("name", name)
        .get(DatabaseCacheStore::mapLockRow);
    if (rows.isEmpty() || rows.getFirst().expiresAtMs() <= now) {
      return null;
    }
    return rows.getFirst().owner();
  }

  @Override
  public boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl) {
    if (maxPermits <= 0 || ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    long now = nowMs();
    long expires = now + ttl.toMillis();
    return inTx(() -> {
      db.table(semaphoreTable).whereEq("name", name).whereLe("expires_at_ms", now).delete();
      long updated = db.table(semaphoreTable)
          .whereEq("name", name)
          .whereEq("owner", owner)
          .update(Values.of("expires_at_ms", expires));
      if (updated > 0) {
        return true;
      }
      long active = db.table(semaphoreTable)
          .whereEq("name", name)
          .whereGt("expires_at_ms", now)
          .count();
      if (active >= maxPermits) {
        return false;
      }
      db.table(semaphoreTable)
          .insert(Values.of("name", name, "owner", owner, "expires_at_ms", expires));
      return true;
    });
  }

  @Override
  public boolean releasePermit(String name, String owner) {
    return db.table(semaphoreTable)
        .whereEq("name", name)
        .whereEq("owner", owner)
        .delete() > 0;
  }

  @Override
  public boolean refreshPermit(String name, String owner, Duration ttl) {
    if (ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    long now = nowMs();
    long expires = now + ttl.toMillis();
    return db.table(semaphoreTable)
        .whereEq("name", name)
        .whereEq("owner", owner)
        .whereGt("expires_at_ms", now)
        .update(Values.of("expires_at_ms", expires)) > 0;
  }

  @Override
  public int activePermits(String name) {
    long now = nowMs();
    return (int) db.table(semaphoreTable)
        .whereEq("name", name)
        .whereGt("expires_at_ms", now)
        .count();
  }

  @Override
  public void forceReleaseSemaphore(String name) {
    db.table(semaphoreTable).whereEq("name", name).delete();
  }

  private void maybePrune(long now) {
    if (GC.wins()) {
      db.table(table).whereLe("expires_at_ms", now).delete();
    }
  }

  private long nowMs() {
    return clock.instant().toEpochMilli();
  }

  private <T> T inTx(java.util.concurrent.Callable<T> work) {
    try {
      return db.transactionValue(work);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new CacheException("database cache operation failed", e);
    }
  }

  private static CacheDbRow mapCacheRow(Row row) {
    return new CacheDbRow(row.bytes("value"), row.longValue("expires_at_ms"));
  }

  private static LockDbRow mapLockRow(Row row) {
    return new LockDbRow(row.string("owner"), row.longValue("expires_at_ms"));
  }

  private static long parseLong(byte[] bytes, String key) {
    try {
      return Long.parseLong(new String(bytes, StandardCharsets.UTF_8).strip());
    } catch (NumberFormatException e) {
      throw new CacheException("cache key '" + key + "' is not an integer counter", e);
    }
  }
}
