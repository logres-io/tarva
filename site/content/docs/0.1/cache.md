---
title: Cache & Atomic Locks
lead: Unified caching across Memory, Database, Redis, and Failover stores with request memoization, stale-while-revalidate, owner-verified atomic locks, and distributed semaphores.
---

## Configuring Cache Stores

Tarva ships with `Memory`, `Database`, `Redis`, `Discard`, and `Failover` cache backends in both Java 27 (`CacheManager` / `CacheRepository`) and TypeScript (`CacheManager` / `CacheRepository` in `@tarvajs/async`), all respecting the application's injected clock for deterministic TTL expiration in production and tests.

:::tabs
```java Java 27
import dev.tarva.cache.CacheManager;
import dev.tarva.database.cache.CacheSchema;
import dev.tarva.database.cache.DatabaseCache;
import dev.tarva.foundation.Application;
import dev.tarva.redis.RedisCache;

// Default boot registers "memory", "discard", and "failover":
Application app = Application.configure(env)
    .withServices(CacheManager.KEY, CacheManager::boot)
    .build();

// Database-backed cache (registers "database", "memory", "discard", and "failover"):
// Create tables in a migration with CacheSchema.createTables();
Application dbApp = Application.configure(env)
    .withServices(CacheManager.KEY, DatabaseCache::boot)
    .build();

// Redis-backed cache (uses REDIS_CACHE_DB, default DB 1; failover defaults to "redis,memory"):
Application redisApp = Application.configure(env)
    .withServices(CacheManager.KEY, RedisCache::boot)
    .build();
```
```ts TypeScript
import {
  CacheManager,
  DatabaseCacheStore,
  DiscardCacheStore,
  FailoverCacheStore,
  MemoryCacheStore,
  RedisCacheStore,
  RedisClient,
} from "@tarvajs/async";

// In-memory store (zero external dependencies, ideal for local dev & tests):
const memoryCache = new MemoryCacheStore();

// Database-backed store (tables: "tarva_cache" and "tarva_cache_locks" by default):
const dbCache = new DatabaseCacheStore(db);
await dbCache.ensureTables();

// Redis / Valkey store using Tarva's zero-dependency RESP2 client:
const redis = new RedisClient(process.env.REDIS_URL ?? "redis://127.0.0.1:6379/1");
const redisCache = new RedisCacheStore(redis, "cache:");

// Manage named stores with automatic failover and prefixing:
const failover = new FailoverCacheStore([redisCache, memoryCache]);
const cache = new CacheManager(failover, { defaultName: "failover" })
  .register("memory", memoryCache)
  .register("database", dbCache)
  .register("redis", redisCache)
  .register("discard", new DiscardCacheStore());
```
:::

In Java, configure the active store via `CACHE_STORE` (`cache.store`, default `"memory"`), key prefix via `CACHE_PREFIX` (`cache.prefix`, default `<app_slug>_cache_`), and failover order via `CACHE_FAILOVER_STORES` (`cache.failover_stores`). Database table names default to `cache`, `cache_locks`, and `cache_semaphores` (customizable via `db.cache.table`, `db.cache.lock_table`, and `db.cache.semaphore_table`).

### Failover Behavior

When using `FailoverCacheStore` (via `Cache.use("failover")` / `CACHE_STORE=failover` in Java or `new FailoverCacheStore([redisCache, memoryCache])` in TypeScript), reads and writes walk each configured store in order. **Atomic locks and distributed semaphores never fail over** — they always target the primary store so cluster-wide mutual exclusion never degrades into process-local locking.

## Reading & Writing Values

Values are serialized as JSON automatically. In Java, the `Cache` static facade delegates to the default `CacheRepository`, or you can target a named store with `Cache.use("redis")`.

:::tabs
```java Java 27
import dev.tarva.cache.Cache;
import java.time.Duration;
import java.util.Map;

// Store, read, check existence, and remove
Cache.put("pricing:tier1", rates, Duration.ofMinutes(15));
Rates current = Cache.get("pricing:tier1", Rates.class);
boolean exists = Cache.has("pricing:tier1");

// Store only if the key does not already exist (atomic add)
boolean inserted = Cache.add("onboarding:42", true, Duration.ofHours(1));

// Read and delete in one step, or batch read/write
String token = Cache.pull("otp:user:42", String.class);
Cache.putMany(Map.of("plan:free", freePlan, "plan:pro", proPlan), Duration.ofHours(6));
Map<String, Plan> plans = Cache.many(Plan.class, "plan:free", "plan:pro");

// Extend TTL without rewriting the payload
boolean extended = Cache.touch("pricing:tier1", Duration.ofMinutes(30));

// Delete a key, clear the store, or prune expired rows (DatabaseCacheStore)
Cache.forget("pricing:tier1");
Cache.flush();
long pruned = Cache.prune();

// Target a specific named store
Cache.use("redis").put("session:flag", true, Duration.ofMinutes(5));
```
```ts TypeScript
// Store with TTL in seconds (omit ttlSeconds to store without expiration)
await cache.put("pricing:tier1", rates, 900);
await cache.put("app:version", "1.4.0");

const current = await cache.get<Rates>("pricing:tier1");
const exists = await cache.has("pricing:tier1");

// Atomic add, pull, batch many/putMany, touch, and prune:
const inserted = await cache.add("onboarding:42", true, 3600);
const token = await cache.pull<string>("otp:user:42");
await cache.putMany({ "plan:free": freePlan, "plan:pro": proPlan }, 21600);
const plans = await cache.many<Plan>(["plan:free", "plan:pro"]);
await cache.touch("pricing:tier1", 1800);
const pruned = await cache.prune();

// Delete one key, flush the store, or target a named store:
const removed = await cache.forget("pricing:tier1");
await cache.flush();
await cache.store("redis").put("session:flag", true, 300);
```
:::

### Compute-on-Miss (`remember`)

Use `remember` to fetch a cached value or compute and store it on a miss. In Java, if an existing entry fails JSON deserialization (for example after a record schema change), `remember` treats it as a cache miss and overwrites it cleanly.

:::tabs
```java Java 27
Rates rates = Cache.remember(
    "pricing:tier1",
    Duration.ofMinutes(15),
    Rates.class,
    () -> billingService.loadRates("tier1")
);
```
```ts TypeScript
const rates = await cache.remember("pricing:tier1", 900, async () => {
  return billingService.loadRates("tier1");
});
```
:::

### Atomic Counters

Use `increment` (and `incrementOrAdd` in Java) for atomic numeric counters without race conditions. Pass a negative step to decrement.

:::tabs
```java Java 27
// Increment an existing key (returns null if missing or expired)
Long next = Cache.increment("downloads:42", 1);
Long remaining = Cache.increment("credits:42", -5);

// Atomically create with TTL on first hit, or increment while preserving the window
long hits = Cache.incrementOrAdd("views:post:42", 1, Duration.ofHours(1));
```
```ts TypeScript
// Atomically increments, initializing to 0 + by with optional ttlSeconds on first write
const hits = await cache.increment("views:post:42", 1, 3600);
const remaining = await cache.increment("credits:42", -5);
```
:::

## Stale-While-Revalidate (`flexible`) & Request Memoization

Both Java and TypeScript provide two caching patterns on `CacheRepository` / `CacheManager` for high-throughput endpoints:

- **`flexible(...)`**: Serves the cached value immediately during the fresh TTL. Between the fresh and stale TTLs, it returns the stale value with zero tail latency while triggering a background refresh guarded by a distributed lock. Once the stale TTL expires, the next caller recomputes inline.
- **`memo()`**: Returns a request-scoped memoized view of the store. Repeated `get` / `remember` calls for the same key within one HTTP request hit an in-request map without extra Redis or database round-trips, and writes automatically invalidate the memoized entry.

:::tabs
```java Java 27
// Serve fresh for 5m; between 5m and 30m return stale immediately & refresh in background:
CatalogSummary summary = Cache.flexible(
    "catalog:summary",
    Duration.ofMinutes(5),
    Duration.ofMinutes(30),
    CatalogSummary.class,
    catalogService::buildSummary
);

// Deduplicate repeated cache reads within the same HTTP request:
CacheRepository memo = Cache.memo();
TenantConfig cfg1 = memo.get("tenant:" + tenantId, TenantConfig.class); // hits store
TenantConfig cfg2 = memo.get("tenant:" + tenantId, TenantConfig.class); // served from request memo
```
```ts TypeScript
// Serve fresh for 5m (300s); between 5m and 30m return stale immediately & refresh in background:
const summary = await cache.flexible<CatalogSummary>(
  "catalog:summary",
  [300_000, 1_800_000],
  () => catalogService.buildSummary(),
);

// Deduplicate repeated cache reads within the same HTTP request (AsyncLocalStorage-scoped):
const memo = cache.memo();
const cfg1 = await memo.get<TenantConfig>(`tenant:${tenantId}`); // hits store
const cfg2 = await memo.get<TenantConfig>(`tenant:${tenantId}`); // served from request memo
```
:::

## Atomic Locks

Atomic locks coordinate mutually exclusive work across workers, servers, or scheduled tasks. Every lock carries a unique **owner token** so a slow worker whose lease expired can never accidentally release a lock later acquired by another worker.

:::tabs
```java Java 27
import dev.tarva.cache.Cache;
import dev.tarva.cache.CacheLock;
import dev.tarva.cache.LockTimeoutException;
import java.time.Duration;

// Non-blocking: acquire, run, and always release (returns false if busy)
boolean ran = Cache.lock("billing:monthly", Duration.ofMinutes(5))
    .run(this::runMonthlyBilling);

// Blocking: wait up to 10s for the lock, or throw LockTimeoutException (HTTP 423 Locked)
Cache.lock("billing:monthly", Duration.ofMinutes(5))
    .blockRun(Duration.ofSeconds(10), this::runMonthlyBilling);

// Blocking with a return value
Invoice invoice = Cache.lock("invoice:" + orderId, Duration.ofSeconds(30))
    .blockCall(Duration.ofSeconds(5), () -> generateInvoice(orderId));

// Manual acquire / refresh / release
CacheLock lock = Cache.lock("import:catalog", Duration.ofSeconds(60));
if (lock.acquire()) {
    try {
        for (Batch batch : batches) {
            process(batch);
            lock.refresh(); // extend lease by original TTL (or lock.refreshFor(Duration))
        }
    } finally {
        lock.release();
    }
}
```
```ts TypeScript
// Acquire an owner-verified lock (returns undefined if already held)
const lock = await cache.acquireLock("billing:monthly", 300);
if (lock) {
  try {
    await runMonthlyBilling();
  } finally {
    await lock.release();
  }
}

// Supply an explicit owner token when coordinating across steps
const owned = await cache.acquireLock("export:42", 120, workerId);
```
:::

### Restoring & Force-Releasing Locks Across Processes (Java)

When one request acquires a lock and a queued job releases it, pass `lock.owner()` in the job payload and reconstruct the handle with `Cache.restoreLock(name, owner)`. To recover from an operator-level deadlock without knowing the owner, use `Cache.forceReleaseLock(name)`.

```java Java 27
// In the HTTP handler:
CacheLock lock = Cache.lock("export:" + accountId, Duration.ofMinutes(10));
if (!lock.acquire()) {
    throw new LockTimeoutException("export:" + accountId); // 423 Locked
}
Queue.dispatch(new RunExportJob(accountId, lock.owner()));

// Inside RunExportJob.handle():
CacheLock restored = Cache.restoreLock("export:" + accountId, lockOwner);
try {
    restored.refreshFor(Duration.ofMinutes(10)); // extend if needed
    performExport(accountId);
} finally {
    restored.release();
}
```

## Distributed Semaphores

When you need to allow up to `N` concurrent holders instead of strictly `1` (for example capping parallel calls to an upstream API or heavy report generator), use a distributed counting semaphore. Each permit carries its own lease TTL so crashed workers never permanently leak capacity.

:::tabs
```java Java 27
import dev.tarva.cache.Cache;
import dev.tarva.cache.CacheSemaphore;
import java.time.Duration;

// Works across memory, database, and redis stores:
CacheSemaphore sem = Cache.semaphore("openai:embeddings", 5, Duration.ofMinutes(2));

// Wait up to 15s for one of the 5 slots, then automatically release:
Embedding result = sem.blockCall(Duration.ofSeconds(15), () -> callEmbeddingsApi(text));

// Non-blocking try-run & inspection:
int inFlight = sem.activeCount();
boolean started = sem.run(() -> syncCustomer(customerId));

// Cross-process release or administrative reset:
Cache.restorePermit("openai:embeddings", permitOwner).release();
Cache.forceReleaseSemaphore("openai:embeddings");
```
```ts TypeScript
// RedisCacheStore provides atomic ZSET-backed distributed semaphores via Lua:
const permit = await redisCache.acquireSemaphore("openai:embeddings", 5, 120);
if (!permit) {
  throw new Error("Embeddings worker pool is at capacity");
}
try {
  await callEmbeddingsApi(text);
} finally {
  await permit.release();
}
```
:::

## Testing with Time Travel

Because both `MemoryCacheStore` and `DatabaseCacheStore` read timestamps from the application's injected clock (`Clock` / `Time`), you can test TTL expiration, `flexible` stale windows, and lock lease expiry instantaneously without sleeping.

:::tabs
```java Java 27
import dev.tarva.cache.Cache;
import dev.tarva.foundation.Application;
import dev.tarva.testing.MutableClock;
import java.time.Duration;

MutableClock clock = MutableClock.startingAtEpochOf2026();
Application app = Application.configure(env)
    .withClock(clock)
    .withServices(CacheManager.KEY, CacheManager::boot)
    .build();

app.run(() -> {
    Cache.put("otp:42", "123456", Duration.ofMinutes(5));
    assertThat(Cache.get("otp:42", String.class)).isEqualTo("123456");

    clock.travel(Duration.ofMinutes(6));
    assertThat(Cache.get("otp:42", String.class)).isNull();

    // Test atomic lock expiry
    var lock = Cache.lock("job:sync", Duration.ofSeconds(30));
    assertThat(lock.acquire()).isTrue();
    assertThat(Cache.lock("job:sync", Duration.ofSeconds(30)).acquire()).isFalse();

    clock.travel(Duration.ofSeconds(31));
    assertThat(Cache.lock("job:sync", Duration.ofSeconds(30)).acquire()).isTrue();
});
```
```ts TypeScript
import { MemoryCacheStore } from "@tarvajs/async";
import { Application, Env, MutableClock } from "@tarvajs/core";

const clock = new MutableClock("2026-01-01T00:00:00Z");
const app = Application.configure(Env.of({ APP_ENV: "testing" }))
  .withClock(clock)
  .build();
const cache = new MemoryCacheStore();

await app.call(async () => {
  await cache.put("otp:42", "123456", 300);
  expect(await cache.get("otp:42")).toBe("123456");

  clock.travelSeconds(301);
  expect(await cache.get("otp:42")).toBeUndefined();
});
```
:::
