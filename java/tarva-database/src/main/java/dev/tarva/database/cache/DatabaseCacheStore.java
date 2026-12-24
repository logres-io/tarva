package dev.tarva.database.cache;

import dev.tarva.cache.CacheException;
import dev.tarva.cache.CacheStore;
import dev.tarva.database.Database;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import dev.tarva.foundation.Lottery;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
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
    inTx(() -> db.table(table)
        .upsert(
            List.of(Values.of("key", key, "value", value, "expires_at_ms", expires)),
            List.of("key"),
            null));
  }

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    long now = nowMs();
    maybePrune(now);
    if (ttl.isZero() || ttl.isNegative()) {
      return false;
    }
    long expires = now + ttl.toMillis();
    if (db.table(table)
        .insertIfAbsent(Values.of("key", key, "value", value, "expires_at_ms", expires))) {
      return true;
    }
    // Take over an expired entry; the condition lets only one caller do so.
    return inTx(() -> db.table(table)
        .whereEq("key", key)
        .whereLe("expires_at_ms", now)
        .update(Values.of("value", value, "expires_at_ms", expires))) > 0;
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
    byte[] first = Long.toString(by).getBytes(StandardCharsets.UTF_8);
    return changeRow(
        () -> {
          List<CacheDbRow> rows = db.table(table)
              .select("value", "expires_at_ms")
              .whereEq("key", key)
              .lockForUpdate()
              .get(DatabaseCacheStore::mapCacheRow);
          if (rows.isEmpty()) {
            return null;
          }
          if (rows.getFirst().expiresAtMs() <= now) {
            db.table(table).whereEq("key", key)
                .update(Values.of("value", first, "expires_at_ms", expires));
            return by;
          }
          long next = parseLong(rows.getFirst().value(), key) + by;
          byte[] encoded = Long.toString(next).getBytes(StandardCharsets.UTF_8);
          db.table(table).whereEq("key", key).update(Values.of("value", encoded));
          return next;
        },
        () -> db.table(table)
                .insertIfAbsent(Values.of("key", key, "value", first, "expires_at_ms", expires))
            ? by
            : null);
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
    // Each statement lets one caller through: for a free lock, then for an expired one.
    return db.table(lockTable)
            .insertIfAbsent(Values.of("name", name, "owner", owner, "expires_at_ms", expires))
        || inTx(() -> db.table(lockTable)
            .whereEq("name", name)
            .whereLe("expires_at_ms", now)
            .update(Values.of("owner", owner, "expires_at_ms", expires))) > 0;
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
    return inTx(() -> db.table(lockTable)
            .whereEq("name", name)
            .whereGroup(q -> q.whereEq("owner", owner).orWhereLe("expires_at_ms", now))
            .update(Values.of("owner", owner, "expires_at_ms", expires))) > 0
        || db.table(lockTable)
            .insertIfAbsent(Values.of("name", name, "owner", owner, "expires_at_ms", expires));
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
    // A row without an owner stands for the semaphore. Callers lock it to count one after another.
    return changeRow(
        () -> {
          boolean found = !db.table(semaphoreTable)
              .select("id")
              .whereEq("name", name)
              .whereEq("owner", "")
              .lockForUpdate()
              .get(row -> row.longValue("id"))
              .isEmpty();
          return found ? addPermit(name, owner, maxPermits, now, expires) : null;
        },
        () -> {
          db.table(semaphoreTable)
              .insertIfAbsent(Values.of("name", name, "owner", "", "expires_at_ms", 0L));
          return null;
        });
  }

  private boolean addPermit(String name, String owner, int maxPermits, long now, long expires) {
    db.table(semaphoreTable)
        .whereEq("name", name)
        .whereNe("owner", "")
        .whereLe("expires_at_ms", now)
        .delete();
    long updated = db.table(semaphoreTable)
        .whereEq("name", name)
        .whereEq("owner", owner)
        .update(Values.of("expires_at_ms", expires));
    if (updated > 0) {
      return true;
    }
    if (activePermits(name) >= maxPermits) {
      return false;
    }
    db.table(semaphoreTable)
        .insert(Values.of("name", name, "owner", owner, "expires_at_ms", expires));
    return true;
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

  /// Runs `change`, which locks a row and uses it, until it gives a result. When it finds no row
  /// it returns null and `create` may add one, or return null to look again. That happens outside
  /// the transaction: on MySQL the lock on a missing row makes concurrent inserts deadlock.
  private <T> T changeRow(
      Callable<@Nullable T> change, Supplier<@Nullable T> create) {
    for (int attempt = 0; attempt < 100; attempt++) {
      T done = inTx(change);
      if (done == null) {
        done = create.get();
      }
      if (done != null) {
        return done;
      }
    }
    throw new CacheException("the database row kept disappearing while it was being changed");
  }

  private <T extends @Nullable Object> T inTx(Callable<T> work) {
    try {
      return db.transactionValueWithAttempts(5, work);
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
