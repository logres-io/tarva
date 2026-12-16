package dev.tarva.database;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.concurrent.Threads;
import dev.tarva.database.cache.CacheSchema;
import dev.tarva.database.cache.DatabaseCacheStore;
import dev.tarva.database.model.Models;
import dev.tarva.database.model.VersionedDoc;
import dev.tarva.database.model.VersionedDoc_;
import dev.tarva.database.queue.DatabaseQueueDriver;
import dev.tarva.database.queue.QueueSchema;
import dev.tarva.database.schema.Schema;
import dev.tarva.queue.QueuedJob;
import dev.tarva.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ConcurrencyStressTest {

  @TempDir
  Path tempDir;

  @Test
  void virtualThreadsUpdateWithRetryResolvesAllOptimisticLockConflicts() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-16T10:00:00Z"));
    String url = "sqlite:" + tempDir.resolve("version-stress.db").toAbsolutePath();
    int threadCount = 10;
    int updatesPerThread = 4;

    try (Threads threads = Threads.create(2);
        Database db = Database.open(DatabaseConfig.of(url), threads, clock)) {
      long docId =
          DB.using(
              db,
              () -> {
                Schema.create(
                    "versioned_docs",
                    t -> {
                      t.id();
                      t.string("title");
                      t.integer("rev").defaultValue(1);
                      t.timestamp("deleted_at").nullable();
                    });
                VersionedDoc created =
                    Models.create(VersionedDoc.class, Values.of(VersionedDoc_.TITLE, "0"));
                return created.id();
              });

      CountDownLatch ready = new CountDownLatch(threadCount);
      CountDownLatch go = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>(threadCount);

      try (ExecutorService vthreads = Executors.newVirtualThreadPerTaskExecutor()) {
        for (int i = 0; i < threadCount; i++) {
          futures.add(
              vthreads.submit(
                  () -> {
                    ready.countDown();
                    try {
                      go.await();
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                      return;
                    }
                    DB.using(
                        db,
                        () -> {
                          for (int j = 0; j < updatesPerThread; j++) {
                            Models.updateWithRetry(
                                VersionedDoc.class,
                                docId,
                                50,
                                doc -> {
                                  int next = Integer.parseInt(doc.title()) + 1;
                                  return Values.of(VersionedDoc_.TITLE, Integer.toString(next));
                                });
                          }
                        });
                  }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
          f.get();
        }
      }

      VersionedDoc finalDoc = DB.using(db, () -> Models.find(VersionedDoc.class, docId));
      int totalUpdates = threadCount * updatesPerThread;
      assertThat(Integer.parseInt(finalDoc.title())).isEqualTo(totalUpdates);
      assertThat(finalDoc.rev()).isEqualTo(1 + totalUpdates);
    }
  }

  @Test
  void virtualThreadsDatabaseCacheStoreLockAcquisitionAndExpiryTakeover() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-16T11:00:00Z"));
    String url = "sqlite:" + tempDir.resolve("cache-lock-stress.db").toAbsolutePath();
    int contenders = 16;

    try (Threads threads = Threads.create(2);
        Database db = Database.open(DatabaseConfig.of(url), threads, clock)) {
      DB.using(db, () -> CacheSchema.createTables());
      DatabaseCacheStore store = new DatabaseCacheStore(db, clock);

      // Round 1: 16 virtual threads race to acquire the same lock -> exactly 1 wins
      CountDownLatch ready1 = new CountDownLatch(contenders);
      CountDownLatch go1 = new CountDownLatch(1);
      AtomicInteger wins1 = new AtomicInteger();
      List<String> winners1 = new ArrayList<>();

      try (ExecutorService vthreads = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<String>> futures = new ArrayList<>(contenders);
        for (int i = 0; i < contenders; i++) {
          String owner = "worker-r1-" + i;
          futures.add(
              vthreads.submit(
                  () -> {
                    ready1.countDown();
                    go1.await();
                    boolean acquired = store.acquireLock("billing-run", owner, Duration.ofSeconds(10));
                    if (acquired) {
                      wins1.incrementAndGet();
                      return owner;
                    }
                    return "";
                  }));
        }
        ready1.await();
        go1.countDown();
        for (Future<String> f : futures) {
          String w = f.get();
          if (!w.isEmpty()) {
            winners1.add(w);
          }
        }
      }

      assertThat(wins1.get()).isEqualTo(1);
      assertThat(winners1).hasSize(1);
      assertThat(store.lockOwner("billing-run")).isEqualTo(winners1.getFirst());

      // Advance past TTL so the lock expires
      clock.advance(Duration.ofSeconds(15));
      assertThat(store.lockOwner("billing-run")).isNull();

      // Round 2: 16 new virtual threads race to take over the expired lock -> exactly 1 wins
      CountDownLatch ready2 = new CountDownLatch(contenders);
      CountDownLatch go2 = new CountDownLatch(1);
      AtomicInteger wins2 = new AtomicInteger();
      List<String> winners2 = new ArrayList<>();

      try (ExecutorService vthreads = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<String>> futures = new ArrayList<>(contenders);
        for (int i = 0; i < contenders; i++) {
          String owner = "worker-r2-" + i;
          futures.add(
              vthreads.submit(
                  () -> {
                    ready2.countDown();
                    go2.await();
                    boolean acquired = store.acquireLock("billing-run", owner, Duration.ofSeconds(10));
                    if (acquired) {
                      wins2.incrementAndGet();
                      return owner;
                    }
                    return "";
                  }));
        }
        ready2.await();
        go2.countDown();
        for (Future<String> f : futures) {
          String w = f.get();
          if (!w.isEmpty()) {
            winners2.add(w);
          }
        }
      }

      assertThat(wins2.get()).isEqualTo(1);
      assertThat(winners2).hasSize(1);
      assertThat(store.lockOwner("billing-run")).isEqualTo(winners2.getFirst());
      assertThat(store.releaseLock("billing-run", winners1.getFirst())).isFalse();
      assertThat(store.releaseLock("billing-run", winners2.getFirst())).isTrue();
      assertThat(store.lockOwner("billing-run")).isNull();
    }
  }

  @Test
  void virtualThreadsDatabaseQueueDriverClaimsEachJobExactlyOnce() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-16T12:00:00Z"));
    String url = "sqlite:" + tempDir.resolve("queue-claim-stress.db").toAbsolutePath();
    int totalJobs = 60;
    int workers = 12;

    try (Threads threads = Threads.create(2);
        Database db = Database.open(DatabaseConfig.of(url), threads, clock)) {
      DB.using(db, () -> QueueSchema.createTables());
      DatabaseQueueDriver driver = new DatabaseQueueDriver(db, clock);

      Set<String> pushedIds = ConcurrentHashMap.newKeySet();
      for (int i = 0; i < totalJobs; i++) {
        String id = driver.push("stress", "job.work", "{\"n\":" + i + "}", clock.instant(), null);
        pushedIds.add(id);
      }
      assertThat(driver.size("stress")).isEqualTo(totalJobs);

      Set<String> claimedIds = ConcurrentHashMap.newKeySet();
      AtomicInteger duplicateClaims = new AtomicInteger();
      AtomicInteger totalClaims = new AtomicInteger();
      CountDownLatch ready = new CountDownLatch(workers);
      CountDownLatch go = new CountDownLatch(1);

      try (ExecutorService vthreads = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<?>> futures = new ArrayList<>(workers);
        for (int i = 0; i < workers; i++) {
          futures.add(
              vthreads.submit(
                  () -> {
                    ready.countDown();
                    try {
                      go.await();
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                      return;
                    }
                    while (true) {
                      QueuedJob job = driver.pop("stress", Duration.ofSeconds(60));
                      if (job == null) {
                        return;
                      }
                      totalClaims.incrementAndGet();
                      if (!claimedIds.add(job.id())) {
                        duplicateClaims.incrementAndGet();
                      }
                      driver.delete(job);
                    }
                  }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
          f.get();
        }
      }

      assertThat(duplicateClaims.get()).isZero();
      assertThat(totalClaims.get()).isEqualTo(totalJobs);
      assertThat(claimedIds).containsExactlyInAnyOrderElementsOf(pushedIds);
      assertThat(driver.size("stress")).isZero();
    }
  }
}
