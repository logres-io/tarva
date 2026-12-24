package dev.tarva.database.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.concurrent.Threads;
import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseConfig;
import dev.tarva.database.Values;
import dev.tarva.database.cache.CacheSchema;
import dev.tarva.database.cache.DatabaseCacheStore;
import dev.tarva.database.queue.DatabaseBatchRepository;
import dev.tarva.database.queue.DatabaseQueueDriver;
import dev.tarva.database.queue.QueueSchema;
import dev.tarva.database.rate.DatabaseRateLimitStore;
import dev.tarva.database.rate.RateLimitSchema;
import dev.tarva.database.schema.Schema;
import dev.tarva.queue.Batch;
import dev.tarva.queue.QueuedJob;
import dev.tarva.rate.Limit;
import dev.tarva.rate.TooManyAttemptsException;
import dev.tarva.testing.MutableClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/// Locks, counters, permits, rate limits, batches and jobs used by many callers at the same
/// moment on real databases. SQLite runs one transaction at a time, so it cannot show these races.
/// MySQL runs when `TARVA_TEST_MYSQL_URL` is set.
final class SharedStoresConcurrencyTest {

  private static final int CALLERS = 8;
  private static final int ROUNDS = 25;
  private static final Duration TTL = Duration.ofMinutes(1);

  private static @Nullable EphemeralPostgres pg;

  @BeforeAll
  static void startPostgres() {
    pg = EphemeralPostgres.startIfAvailable();
  }

  @AfterAll
  static void stopPostgres() {
    if (pg != null) {
      pg.close();
    }
  }

  static Stream<String> databases() {
    return Stream.of("postgres", "mysql");
  }

  @FunctionalInterface
  private interface Body {
    void run(Database db, MutableClock clock) throws Exception;
  }

  private static void on(String database, Body body) throws Exception {
    String url = database.equals("postgres")
        ? (pg == null ? null : pg.url())
        : System.getenv("TARVA_TEST_MYSQL_URL");
    Assumptions.assumeTrue(url != null && !url.isBlank(), database + " is not available");
    MutableClock clock = new MutableClock(Instant.parse("2026-12-16T10:00:00Z"));
    try (Threads threads = Threads.create(2);
        Database db = VertxDatabase.open(DatabaseConfig.of(url), threads, clock)) {
      DB.using(db, () -> {
        for (String table : List.of(
            "cache", "cache_locks", "cache_semaphores", "rate_limits",
            "jobs", "failed_jobs", "job_batches")) {
          Schema.dropIfExists(table);
        }
        CacheSchema.createTables();
        RateLimitSchema.createTable();
        QueueSchema.createTables();
        QueueSchema.createBatchesTable();
      });
      body.run(db, clock);
    }
  }

  /// Runs `call` from every caller at once and returns the results by caller.
  private static <T> List<T> together(java.util.function.IntFunction<Callable<T>> call)
      throws Exception {
    CyclicBarrier start = new CyclicBarrier(CALLERS);
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<T>> futures = new ArrayList<>();
      for (int i = 0; i < CALLERS; i++) {
        Callable<T> work = call.apply(i);
        futures.add(pool.submit(() -> {
          start.await();
          return work.call();
        }));
      }
      List<T> results = new ArrayList<>();
      for (Future<T> future : futures) {
        results.add(future.get());
      }
      return results;
    }
  }

  @ParameterizedTest
  @MethodSource("databases")
  void onlyOneCallerGetsALock(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseCacheStore store = new DatabaseCacheStore(db, clock);
      for (int round = 0; round < ROUNDS; round++) {
        String name = "schedule:tick:" + round;
        if (round % 2 == 1) {
          db.table("cache_locks")
              .insert(Values.of("name", name, "owner", "gone", "expires_at_ms", 1L));
        }
        boolean refresh = round % 3 == 0;
        List<Boolean> got = together(i -> () -> refresh
            ? store.refreshLock(name, "owner-" + i, TTL)
            : store.acquireLock(name, "owner-" + i, TTL));
        assertThat(got).containsOnlyOnce(true);
        assertThat(store.lockOwner(name)).isEqualTo("owner-" + got.indexOf(true));
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void onlyOneCallerAddsAKey(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseCacheStore store = new DatabaseCacheStore(db, clock);
      for (int round = 0; round < ROUNDS; round++) {
        String key = "add-" + round;
        if (round % 2 == 1) {
          db.table("cache")
              .insert(Values.of("key", key, "value", bytes("old"), "expires_at_ms", 1L));
        }
        List<Boolean> added = together(i -> () -> store.add(key, bytes("v" + i), TTL));
        assertThat(added).containsOnlyOnce(true);
        assertThat(store.get(key)).isEqualTo(bytes("v" + added.indexOf(true)));
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void putFromEveryCallerAtOnceKeepsOneOfTheValues(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseCacheStore store = new DatabaseCacheStore(db, clock);
      for (int round = 0; round < ROUNDS; round++) {
        String key = "put-" + round;
        together(i -> () -> {
          store.put(key, bytes("v" + i), TTL);
          return i;
        });
        assertThat(new String(store.get(key), StandardCharsets.UTF_8)).startsWith("v");
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void everyIncrementCounts(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseCacheStore store = new DatabaseCacheStore(db, clock);
      for (int round = 0; round < ROUNDS; round++) {
        String key = "count-" + round;
        if (round % 2 == 1) {
          db.table("cache")
              .insert(Values.of("key", key, "value", bytes("99"), "expires_at_ms", 1L));
        }
        List<Long> seen = together(i -> () -> store.incrementOrAdd(key, 1, TTL));
        assertThat(seen)
            .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, CALLERS).boxed().toList());
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void aSemaphoreGivesOutNoMorePermitsThanItHas(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseCacheStore store = new DatabaseCacheStore(db, clock);
      for (int round = 0; round < ROUNDS; round++) {
        String name = "sem-" + round;
        List<Boolean> got = together(i -> () -> store.acquirePermit(name, "o" + i, 3, TTL));
        assertThat(got).filteredOn(ok -> ok).hasSize(3);
        assertThat(store.activePermits(name)).isEqualTo(3);
        store.releasePermit(name, "o" + got.indexOf(true));
        store.prune();
        List<Boolean> next = together(i -> () -> store.acquirePermit(name, "n" + i, 3, TTL));
        assertThat(next).containsOnlyOnce(true);
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void aRateLimitAllowsNoMoreThanItsAttempts(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseRateLimitStore store = new DatabaseRateLimitStore(db);
      Limit limit = Limit.perMinute(3);
      for (int round = 0; round < ROUNDS; round++) {
        String key = "login-" + round;
        List<Boolean> allowed = together(i -> () -> {
          try {
            store.attempt(key, limit, clock);
            return true;
          } catch (TooManyAttemptsException e) {
            return false;
          }
        });
        assertThat(allowed).filteredOn(ok -> ok).hasSize(3);
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void aBatchCountsEveryJobAndFinishesOnce(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseBatchRepository batches = new DatabaseBatchRepository(db);
      for (int round = 0; round < ROUNDS; round++) {
        String id = "batch-" + round;
        batches.create(id, "b", CALLERS, true, clock.instant());
        List<Batch> results = together(i -> () -> i % 2 == 0
            ? batches.recordSuccess(id, clock.instant())
            : batches.recordFailure(id, "job-" + i, clock.instant()));
        assertThat(results).filteredOn(Batch::finished).hasSize(1);
        Batch batch = batches.find(id);
        assertThat(batch.pendingJobs()).isZero();
        assertThat(batch.failedJobIds()).hasSize(CALLERS / 2);
      }
    });
  }

  @ParameterizedTest
  @MethodSource("databases")
  void everyJobIsClaimedOnce(String database) throws Exception {
    on(database, (db, clock) -> {
      DatabaseQueueDriver driver = new DatabaseQueueDriver(db, clock);
      int jobs = 120;
      for (int i = 0; i < jobs; i++) {
        driver.push("q", "job", "{}", clock.instant(), null);
      }
      List<List<String>> claimed = together(i -> () -> {
        List<String> ids = new ArrayList<>();
        QueuedJob job;
        while ((job = driver.pop("q", TTL)) != null) {
          ids.add(job.id());
          driver.delete(job);
        }
        return ids;
      });
      List<String> all = claimed.stream().flatMap(List::stream).toList();
      Set<String> unique = new HashSet<>(all);
      assertThat(all).hasSize(jobs);
      assertThat(unique).hasSize(jobs);
    });
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.UTF_8);
  }
}
