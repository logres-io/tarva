package io.belac.larajava.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.rate.ConcurrencyLimit;
import io.belac.larajava.rate.RateLimit;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CacheTest {

  @Test
  void memoryStoreCrudExpiryCountersRememberAndFlexible() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .build();

    try (app) {
      app.run(() -> {
        CachedItem item = new CachedItem("sku-1", 7);
        Cache.put("item:1", item, Duration.ofSeconds(30));
        assertThat(Cache.has("item:1")).isTrue();
        assertThat(Cache.get("item:1", CachedItem.class)).isEqualTo(item);

        // add does not overwrite existing key
        assertThat(Cache.add("item:1", new CachedItem("sku-1", 99), Duration.ofSeconds(30)))
            .isFalse();
        assertThat(Cache.add("item:2", new CachedItem("sku-2", 2), Duration.ofSeconds(30)))
            .isTrue();

        // many & pull
        Map<String, CachedItem> batch = Cache.many(CachedItem.class, "item:1", "item:2", "missing");
        assertThat(batch).containsOnlyKeys("item:1", "item:2");
        assertThat(Cache.pull("item:2", CachedItem.class)).isEqualTo(new CachedItem("sku-2", 2));
        assertThat(Cache.has("item:2")).isFalse();

        // touch extends lifetime
        clock.advance(Duration.ofSeconds(20));
        assertThat(Cache.touch("item:1", Duration.ofSeconds(30))).isTrue();
        clock.advance(Duration.ofSeconds(20));
        assertThat(Cache.has("item:1")).isTrue();
        clock.advance(Duration.ofSeconds(15));
        assertThat(Cache.get("item:1", CachedItem.class)).isNull();

        // counters
        assertThat(Cache.increment("views", 1)).isNull();
        assertThat(Cache.incrementOrAdd("views", 5, Duration.ofMinutes(1))).isEqualTo(5L);
        assertThat(Cache.increment("views", 3)).isEqualTo(8L);

        // remember
        AtomicInteger calls = new AtomicInteger();
        CachedItem r1 = Cache.remember("rem", Duration.ofMinutes(1), CachedItem.class, () -> {
          calls.incrementAndGet();
          return new CachedItem("rem", 1);
        });
        CachedItem r2 = Cache.remember("rem", Duration.ofMinutes(1), CachedItem.class, () -> {
          calls.incrementAndGet();
          return new CachedItem("rem", 2);
        });
        assertThat(r1).isEqualTo(new CachedItem("rem", 1));
        assertThat(r2).isEqualTo(r1);
        assertThat(calls.get()).isEqualTo(1);

        // flexible stale-while-revalidate
        AtomicInteger flexCalls = new AtomicInteger();
        CountDownLatch refreshed = new CountDownLatch(1);
        CachedItem f1 = Cache.flexible(
            "flex", Duration.ofSeconds(10), Duration.ofSeconds(60), CachedItem.class,
            () -> new CachedItem("v", flexCalls.incrementAndGet()));
        assertThat(f1.count()).isEqualTo(1);

        // Advance into stale window: serves stale value immediately and refreshes in background
        clock.advance(Duration.ofSeconds(15));
        CachedItem f2 = Cache.flexible(
            "flex", Duration.ofSeconds(10), Duration.ofSeconds(60), CachedItem.class,
            () -> {
              int n = flexCalls.incrementAndGet();
              refreshed.countDown();
              return new CachedItem("v", n);
            });
        assertThat(f2.count()).isEqualTo(1);
        AtomicInteger unexpectedCalls = new AtomicInteger();
        try {
          assertThat(refreshed.await(5, TimeUnit.SECONDS)).isTrue();
          // Give the background thread a moment to write back
          for (int i = 0; i < 40; i++) {
            CachedItem current = Cache.flexible(
                "flex", Duration.ofSeconds(10), Duration.ofSeconds(60), CachedItem.class,
                () -> {
                  unexpectedCalls.incrementAndGet();
                  return new CachedItem("v", 999);
                });
            if (current.count() == 2) {
              break;
            }
            Thread.sleep(10);
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
        CachedItem f3 = Cache.flexible(
            "flex", Duration.ofSeconds(10), Duration.ofSeconds(60), CachedItem.class,
            () -> {
              unexpectedCalls.incrementAndGet();
              return new CachedItem("v", 999);
            });
        byte[] rawFlex = Cache.store().store().get("larajava_cache_flex");
        assertThat(f3.count())
            .as("raw=%s flexCalls=%d unexpected=%d",
                rawFlex == null ? "null" : new String(rawFlex),
                flexCalls.get(),
                unexpectedCalls.get())
            .isEqualTo(2);
        assertThat(unexpectedCalls.get()).isEqualTo(0);

        // discard store always misses
        Cache.use("discard").put("k", "v", Duration.ofMinutes(1));
        assertThat(Cache.use("discard").get("k", String.class)).isNull();

        Cache.flush();
        assertThat(Cache.has("views")).isFalse();
      });
    }
  }

  @Test
  void requestMemoizationCachesWithinRequestAndInvalidatesOnWrite() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withRouting(r -> r.get("/memo", req -> {
          Cache.put("greeting", "hello", Duration.ofMinutes(1));
          String first = Cache.memo().get("greeting", String.class);
          // Mutate backing store directly without clearing memo
          Cache.store().store().put("larajava_cache_greeting", "\"mutated\"".getBytes(),
              Duration.ofMinutes(1));
          String second = Cache.memo().get("greeting", String.class);
          // Writing via Cache invalidates request memo
          Cache.put("greeting", "updated", Duration.ofMinutes(1));
          String third = Cache.memo().get("greeting", String.class);
          return Response.json(Map.of("first", first, "second", second, "third", third));
        }))
        .build();

    try (app) {
      TestClient.of(app).get("/memo")
          .assertOk()
          .assertJsonPath("first", "hello")
          .assertJsonPath("second", "hello")
          .assertJsonPath("third", "updated");
    }
  }

  @Test
  void failoverFallsBackForCacheReadsButNeverForLocksOrSemaphores() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    MemoryCacheStore backup = new MemoryCacheStore(clock);
    FailoverCacheStore failover = new FailoverCacheStore(List.of(new FailingCacheStore(), backup));

    failover.put("k", "ok".getBytes(), Duration.ofMinutes(1));
    assertThat(new String(failover.get("k"))).isEqualTo("ok");

    assertThatThrownBy(() -> failover.acquireLock("l", "o1", Duration.ofSeconds(10)))
        .isInstanceOf(CacheException.class)
        .hasMessageContaining("lock primary down");
    assertThatThrownBy(() -> failover.acquirePermit("s", "o1", 2, Duration.ofSeconds(10)))
        .isInstanceOf(CacheException.class)
        .hasMessageContaining("semaphore primary down");
  }

  @Test
  void atomicLocksAcquireReleaseRefreshRestoreAndBlock() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .build();

    try (app) {
      app.run(() -> {
        CacheLock lock1 = Cache.lock("billing", Duration.ofSeconds(30));
        CacheLock lock2 = Cache.lock("billing", Duration.ofSeconds(30));
        assertThat(lock1.acquire()).isTrue();
        assertThat(lock2.acquire()).isFalse();

        // Wrong owner cannot release or refresh
        assertThat(lock2.release()).isFalse();
        assertThat(lock2.refresh()).isFalse();

        // Restore by owner token & refresh
        CacheLock restored = Cache.restoreLock("billing", lock1.owner());
        assertThat(restored.refreshFor(Duration.ofSeconds(60))).isTrue();

        // Blocking times out with HTTP 423 LockTimeoutException
        assertThatThrownBy(() -> lock2.block(Duration.ofMillis(40)))
            .isInstanceOf(LockTimeoutException.class)
            .satisfies(e -> assertThat(((LockTimeoutException) e).status()).isEqualTo(423));

        // Release on another thread unblocks waiter
        Thread.startVirtualThread(() -> {
          try {
            Thread.sleep(30);
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          }
          restored.release();
        });
        boolean[] unblocked = new boolean[1];
        lock2.blockRun(Duration.ofSeconds(2), () -> unblocked[0] = true);
        assertThat(unblocked[0]).isTrue();
      });
    }
  }

  @Test
  void distributedSemaphoreLimitsPermitsRefreshesExpiresAndBacksConcurrencyMiddleware()
      throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    CountDownLatch twoEntered = new CountDownLatch(2);
    CountDownLatch releaseGate = new CountDownLatch(1);

    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withRouting(r -> r.post("/exports", req -> {
          twoEntered.countDown();
          releaseGate.await(5, TimeUnit.SECONDS);
          return Response.json(Map.of("status", "done"));
        }).middleware(ConcurrencyLimit.max(2).bucket("exports").global()))
        .build();

    try (app) {
      // Direct Cache.semaphore & RateLimit.concurrency tests
      app.run(() -> {
        CacheSemaphore p1 = Cache.semaphore("pdf", 2, Duration.ofSeconds(30));
        CacheSemaphore p2 = Cache.semaphore("pdf", 2, Duration.ofSeconds(30));
        CacheSemaphore p3 = Cache.semaphore("pdf", 2, Duration.ofSeconds(30));

        assertThat(p1.acquire()).isTrue();
        assertThat(p1.acquire()).isTrue(); // idempotent for same owner
        assertThat(p1.activeCount()).isEqualTo(1);
        assertThat(p2.acquire()).isTrue();
        assertThat(p1.activeCount()).isEqualTo(2);
        assertThat(p3.acquire()).isFalse(); // at capacity

        // Refresh p1 before advancing clock past p2's TTL
        clock.advance(Duration.ofSeconds(20));
        assertThat(p1.refresh()).isTrue();
        clock.advance(Duration.ofSeconds(15)); // p2 expired, p1 still active!
        assertThat(p1.activeCount()).isEqualTo(1);
        assertThat(p3.acquire()).isTrue();
        assertThat(p1.activeCount()).isEqualTo(2);

        // Restore permit by owner token and release
        assertThat(Cache.restorePermit("pdf", p1.owner()).release()).isTrue();
        assertThat(p3.activeCount()).isEqualTo(1);

        Cache.forceReleaseSemaphore("pdf");
        assertThat(p3.activeCount()).isEqualTo(0);

        // RateLimit.concurrency facade
        CacheSemaphore funnel = RateLimit.concurrency("stripe", 1, Duration.ofSeconds(10));
        assertThat(funnel.run(() -> assertThat(funnel.activeCount()).isEqualTo(1))).isTrue();
        assertThat(funnel.activeCount()).isEqualTo(0);
      });

      // ConcurrencyLimit HTTP middleware: 2 concurrent requests hold both slots; 3rd gets 429!
      TestClient client = TestClient.of(app);
      Future<Integer> req1 = app.threads().io().submit(
          () -> client.postJson("/exports", Map.of()).status());
      Future<Integer> req2 = app.threads().io().submit(
          () -> client.postJson("/exports", Map.of()).status());

      assertThat(twoEntered.await(5, TimeUnit.SECONDS)).isTrue();
      client.postJson("/exports", Map.of()).assertTooManyRequests();

      releaseGate.countDown();
      assertThat(req1.get(5, TimeUnit.SECONDS)).isEqualTo(200);
      assertThat(req2.get(5, TimeUnit.SECONDS)).isEqualTo(200);

      // Once released, a new request succeeds immediately with X-Concurrency-Limit header
      client.postJson("/exports", Map.of())
          .assertOk()
          .assertHeader("X-Concurrency-Limit", "2");
    }
  }
}
