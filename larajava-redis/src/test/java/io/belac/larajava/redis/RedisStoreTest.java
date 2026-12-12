package io.belac.larajava.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.cache.Cache;
import io.belac.larajava.cache.CacheLock;
import io.belac.larajava.cache.CacheManager;
import io.belac.larajava.cache.CacheSemaphore;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.rate.ConcurrencyLimit;
import io.belac.larajava.rate.RateLimit;
import io.belac.larajava.rate.RateLimiter;
import io.belac.larajava.rate.Throttle;
import io.belac.larajava.testing.MutableClock;
import io.belac.larajava.testing.TestClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RedisStoreTest {

  @Test
  void configParsesRedisAndRedissUrlsWithAuthDbAndQueryOptions() {
    RedisConfig cfg = RedisConfig.fromUrl(
        "rediss://app:p%40ss@redis.internal:6380/3?pool_size=24&timeout_ms=2500");
    assertThat(cfg.tls()).isTrue();
    assertThat(cfg.host()).isEqualTo("redis.internal");
    assertThat(cfg.port()).isEqualTo(6380);
    assertThat(cfg.username()).isEqualTo("app");
    assertThat(cfg.password()).isEqualTo("p@ss");
    assertThat(cfg.database()).isEqualTo(3);
    assertThat(cfg.poolSize()).isEqualTo(24);
    assertThat(cfg.timeout()).isEqualTo(Duration.ofMillis(2500));
  }

  @Test
  void redisClientStartsZeroPlatformThreadsAndSupportsCacheLocksSemaphoresAndRateLimits(
      @TempDir Path dir) throws Exception {
    try (EphemeralRedis redis = EphemeralRedis.start(dir)) {
      int platformBefore = liveNonVirtualThreads();
      try (RedisClient raw = RedisClient.connect(RedisConfig.fromUrl(redis.url()))) {
        assertThat(raw.ping()).isEqualTo("PONG");
        raw.set("hello", "world".getBytes());
        assertThat(new String(raw.get("hello"))).isEqualTo("world");
        assertThat(raw.incrBy("num", 5)).isEqualTo(5L);
        assertThat(raw.del("hello", "num")).isEqualTo(2L);
      }
      int platformAfter = liveNonVirtualThreads();
      assertThat(platformAfter).isLessThanOrEqualTo(platformBefore + 1);

      MutableClock clock = MutableClock.startingAtEpochOf2026();
      CountDownLatch twoEntered = new CountDownLatch(2);
      CountDownLatch gate = new CountDownLatch(1);

      Application app = Application.configure(Env.of(Map.of(
              "REDIS_URL", redis.url(),
              "CACHE_STORE", "redis")))
          .withClock(clock)
          .withServices(RedisClient.KEY, RedisClient::boot)
          .withServices(CacheManager.KEY, RedisCache::boot)
          .withServices(RateLimiter.KEY, RedisRateLimits::boot)
          .withRouting(r -> {
            r.post("/api/rate", req -> Response.text("ok"))
                .middleware(Throttle.perMinute(2).bucket("redis-rate"));
            r.post("/api/heavy", req -> {
              twoEntered.countDown();
              gate.await(5, TimeUnit.SECONDS);
              return Response.text("done");
            }).middleware(ConcurrencyLimit.max(2).bucket("redis-heavy").global());
          })
          .build();

      try (app) {
        // 1. Redis Cache CRUD + counters + atomic locks + ZSET distributed semaphore
        app.run(() -> {
          Cache.flush();

          RedisCachedValue val = new RedisCachedValue("alpha", 99);
          Cache.put("v:1", val, Duration.ofSeconds(30));
          assertThat(Cache.get("v:1", RedisCachedValue.class)).isEqualTo(val);
          assertThat(Cache.add("v:1", new RedisCachedValue("beta", 1), Duration.ofSeconds(30)))
              .isFalse();
          assertThat(Cache.touch("v:1", Duration.ofSeconds(60))).isTrue();

          assertThat(Cache.increment("counter", 1)).isNull();
          assertThat(Cache.incrementOrAdd("counter", 10, Duration.ofSeconds(60))).isEqualTo(10L);
          assertThat(Cache.increment("counter", 4)).isEqualTo(14L);
          Cache.forget("v:1");
          assertThat(Cache.get("v:1", RedisCachedValue.class)).isNull();

          // Atomic lock with owner check, refresh, restore, forceRelease
          CacheLock l1 = Cache.lock("settlement", Duration.ofSeconds(30));
          CacheLock l2 = Cache.lock("settlement", Duration.ofSeconds(30));
          assertThat(l1.acquire()).isTrue();
          assertThat(l2.acquire()).isFalse();
          assertThat(l2.release()).isFalse();
          assertThat(l2.refresh()).isFalse();
          assertThat(Cache.restoreLock("settlement", l1.owner()).refreshFor(Duration.ofSeconds(60)))
              .isTrue();
          assertThat(Cache.restoreLock("settlement", l1.owner()).release()).isTrue();
          assertThat(l2.acquire()).isTrue();
          Cache.forceReleaseLock("settlement");
          assertThat(l1.acquire()).isTrue();
          l1.release();

          // Redis ZSET distributed semaphore
          CacheSemaphore s1 = Cache.semaphore("render", 2, Duration.ofSeconds(30));
          CacheSemaphore s2 = Cache.semaphore("render", 2, Duration.ofSeconds(30));
          CacheSemaphore s3 = Cache.semaphore("render", 2, Duration.ofSeconds(30));
          assertThat(s1.acquire()).isTrue();
          assertThat(s1.acquire()).isTrue(); // idempotent for same owner
          assertThat(s1.activeCount()).isEqualTo(1);
          assertThat(s2.acquire()).isTrue();
          assertThat(s1.activeCount()).isEqualTo(2);
          assertThat(s3.acquire()).isFalse();

          // Refresh s1, advance MutableClock past s2 expiry -> s2 auto-pruned from ZSET!
          clock.advance(Duration.ofSeconds(20));
          assertThat(s1.refresh()).isTrue();
          clock.advance(Duration.ofSeconds(15));
          assertThat(s1.activeCount()).isEqualTo(1);
          assertThat(s3.acquire()).isTrue();
          assertThat(s1.activeCount()).isEqualTo(2);

          // Release via restorePermit & forceReleaseSemaphore
          assertThat(Cache.restorePermit("render", s1.owner()).release()).isTrue();
          assertThat(s3.activeCount()).isEqualTo(1);
          Cache.forceReleaseSemaphore("render");
          assertThat(s3.activeCount()).isEqualTo(0);

          // RateLimit.concurrency backed by Redis
          CacheSemaphore funnel = RateLimit.concurrency("llm", 1, Duration.ofSeconds(20));
          assertThat(funnel.run(() -> assertThat(funnel.activeCount()).isEqualTo(1))).isTrue();
          assertThat(funnel.activeCount()).isEqualTo(0);
        });

        // 2. RedisRateLimitStore + Throttle middleware
        TestClient client = TestClient.of(app);
        client.post("/api/rate", "").assertOk().assertHeader("X-RateLimit-Remaining", "1");
        client.post("/api/rate", "").assertOk().assertHeader("X-RateLimit-Remaining", "0");
        client.post("/api/rate", "").assertTooManyRequests();

        // Advance clock by 30 seconds (for 2/min = 1 token per 30s) -> allowed again!
        clock.advance(Duration.ofSeconds(30));
        client.post("/api/rate", "").assertOk().assertHeader("X-RateLimit-Remaining", "0");

        // 3. ConcurrencyLimit middleware backed by Redis ZSET semaphore
        Future<Integer> f1 = app.threads().io().submit(() -> client.post("/api/heavy", "").status());
        Future<Integer> f2 = app.threads().io().submit(() -> client.post("/api/heavy", "").status());
        assertThat(twoEntered.await(5, TimeUnit.SECONDS)).isTrue();
        client.post("/api/heavy", "").assertTooManyRequests();

        gate.countDown();
        assertThat(f1.get(5, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(f2.get(5, TimeUnit.SECONDS)).isEqualTo(200);
        client.post("/api/heavy", "").assertOk().assertHeader("X-Concurrency-Limit", "2");
      }
    }
  }

  private static int liveNonVirtualThreads() {
    int count = 0;
    for (Thread t : Thread.getAllStackTraces().keySet()) {
      if (!t.isVirtual()) {
        count++;
      }
    }
    return count;
  }
}
