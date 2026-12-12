package io.belac.larajava.database.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.cache.Cache;
import io.belac.larajava.cache.CacheLock;
import io.belac.larajava.cache.CacheManager;
import io.belac.larajava.cache.CacheSemaphore;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.event.EventDispatcher;
import io.belac.larajava.event.EventFake;
import io.belac.larajava.event.Events;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseCacheAndEventsTest {

  private static Application bootCacheApp(Path dbFile, MutableClock clock) {
    return Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:///" + dbFile.toAbsolutePath(),
            "CACHE_STORE", "database")))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(CacheManager.KEY, DatabaseCache::boot)
        .build();
  }

  @Test
  void databaseCacheLocksAndSemaphoresPersistAcrossRestartsAndPrune(@TempDir Path dir) {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Path dbFile = dir.resolve("cache.db");

    String lockOwner;
    String permitOwner;
    try (Application app1 = bootCacheApp(dbFile, clock)) {
      app1.run(CacheSchema::createTables);
      String[] holders = new String[2];
      app1.run(() -> {
        Cache.put("profile:1", new DbCachedProfile(1, "Ada"), Duration.ofSeconds(60));
        assertThat(Cache.add("profile:1", new DbCachedProfile(1, "Other"), Duration.ofSeconds(60)))
            .isFalse();
        assertThat(Cache.incrementOrAdd("hits", 10, Duration.ofSeconds(60))).isEqualTo(10L);
        assertThat(Cache.increment("hits", 5)).isEqualTo(15L);

        CacheLock lock = Cache.lock("invoice", Duration.ofSeconds(60));
        assertThat(lock.acquire()).isTrue();
        holders[0] = lock.owner();

        CacheSemaphore s1 = Cache.semaphore("workers", 2, Duration.ofSeconds(30));
        CacheSemaphore s2 = Cache.semaphore("workers", 2, Duration.ofSeconds(60));
        CacheSemaphore s3 = Cache.semaphore("workers", 2, Duration.ofSeconds(60));
        assertThat(s1.acquire()).isTrue();
        assertThat(s2.acquire()).isTrue();
        assertThat(s3.acquire()).isFalse();
        assertThat(s1.activeCount()).isEqualTo(2);
        holders[1] = s2.owner();
      });
      lockOwner = holders[0];
      permitOwner = holders[1];
    }

    // Second app instance reads persisted values, lock, and semaphore from SQLite
    try (Application app2 = bootCacheApp(dbFile, clock)) {
      app2.run(() -> {
        assertThat(Cache.get("profile:1", DbCachedProfile.class))
            .isEqualTo(new DbCachedProfile(1, "Ada"));
        assertThat(Cache.increment("hits", 1)).isEqualTo(16L);

        // Lock still held by app1's owner
        assertThat(Cache.lock("invoice", Duration.ofSeconds(60)).acquire()).isFalse();
        assertThat(Cache.restoreLock("invoice", lockOwner).release()).isTrue();
        assertThat(Cache.lock("invoice", Duration.ofSeconds(60)).acquire()).isTrue();

        // Advance past s1's 30s TTL; s2 (60s) remains active so 1 slot opens
        clock.advance(Duration.ofSeconds(35));
        CacheSemaphore s4 = Cache.semaphore("workers", 2, Duration.ofSeconds(60));
        assertThat(s4.activeCount()).isEqualTo(1);
        assertThat(s4.acquire()).isTrue();
        assertThat(s4.activeCount()).isEqualTo(2);

        // Restore s2 permit and release
        assertThat(Cache.restorePermit("workers", permitOwner).release()).isTrue();
        assertThat(s4.activeCount()).isEqualTo(1);

        // Advance past all TTLs and verify prune() cleans expired cache rows
        clock.advance(Duration.ofSeconds(120));
        assertThat(Cache.prune()).isGreaterThanOrEqualTo(2L);
        assertThat(Cache.get("profile:1", DbCachedProfile.class)).isNull();
        assertThat(s4.activeCount()).isEqualTo(0);
      });
    }
  }

  @Test
  void eventsDeferUntilTransactionCommitDiscardOnRollbackAndSupportAtDispatch(@TempDir Path dir)
      throws Exception {
    Path dbFile = dir.resolve("events.db");
    List<String> trace = new ArrayList<>();

    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:///" + dbFile.toAbsolutePath())))
        .withServices(Database.KEY, Database::boot)
        .withServices(
            EventDispatcher.KEY,
            EventDispatcher.builder()
                .listen(DbOrderEvent.class, e -> trace.add("after-commit:" + e.orderId()))
                .listenAtDispatch(DbOrderEvent.class, e -> trace.add("in-tx:" + e.orderId()))
                .listen(DbImmediateEvent.class, e -> trace.add("at-dispatch-event:" + e.orderId()))
                .boot())
        .build();

    try (app) {
      // 1. Committed transaction: in-tx & AtDispatchEvent run inside TX; normal listener runs AFTER
      app.call(() -> {
        DB.transaction(() -> {
          trace.add("tx-start");
          Events.dispatch(new DbOrderEvent(10));
          Events.dispatch(new DbImmediateEvent(10));
          trace.add("tx-end");
        });
        return null;
      });
      assertThat(trace).containsExactly(
          "tx-start", "in-tx:10", "at-dispatch-event:10", "tx-end", "after-commit:10");

      // 2. Rolled-back transaction: normal listener is discarded; in-tx listener ran before failure
      trace.clear();
      assertThatThrownBy(() -> app.call(() -> {
        DB.transaction(() -> {
          Events.dispatch(new DbOrderEvent(20));
          throw new IllegalStateException("abort");
        });
        return null;
      })).isInstanceOf(IllegalStateException.class);
      assertThat(trace).containsExactly("in-tx:20");

      // 3. EventFake respects transaction commit/rollback
      try (EventFake fake = EventFake.on(app)) {
        assertThatThrownBy(() -> app.call(() -> {
          DB.transaction(() -> {
            Events.dispatch(new DbOrderEvent(30));
            throw new IllegalStateException("rollback");
          });
          return null;
        })).isInstanceOf(IllegalStateException.class);
        fake.assertNotDispatched(DbOrderEvent.class);

        app.call(() -> {
          DB.transaction(() -> Events.dispatch(new DbOrderEvent(31)));
          return null;
        });
        fake.assertDispatchedTimes(DbOrderEvent.class, 1);
        fake.assertDispatched(DbOrderEvent.class, e -> e.orderId() == 31);
      }
    }
  }
}
