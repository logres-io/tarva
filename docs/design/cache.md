# Design: Cache & Atomic Locks (phase 6a)

Reference: Laravel Go (`go.laravel.com/cache`) and Laravel Rust (`laravel::cache`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; virtual
threads (`Tasks.background`) for stale-while-revalidate refresh; SLF4J structured key-value logging
(never logging cached values); no `ThreadLocal`; no mocks.

## Core (`larajava-core`, package `io.belac.larajava.cache`)

1. **`CacheStore`** interface (bytes-in/bytes-out backend):
   - `get(String key)` -> `@Nullable byte[]`
   - `put(String key, byte[] value, Duration ttl)`
   - `add(String key, byte[] value, Duration ttl)` -> `boolean` (atomic put-if-absent)
   - `touch(String key, Duration ttl)` -> `boolean`
   - `increment(String key, long by)` -> `@Nullable Long`
   - `incrementOrAdd(String key, long by, Duration ttl)` -> `long`
   - `forget(String key)`
   - `flush()`
   - `prune()` -> `long` (default 0)
   - `acquireLock(String name, String owner, Duration ttl)` -> `boolean`
   - `releaseLock(String name, String owner)` -> `boolean`
   - `refreshLock(String name, String owner, Duration ttl)` -> `boolean`
   - `forceReleaseLock(String name)`
   - `lockOwner(String name)` -> `@Nullable String`
2. **Built-in stores:**
   - `MemoryCacheStore`: `ConcurrentHashMap`, `InstantSource`, `Lottery.odds(2, 100)` expiration GC.
   - `DiscardCacheStore`: every read misses, locks always succeed.
   - `FailoverCacheStore`: tries stores in order on cache operations, logs warning on failure; atomic
     locks always use the primary store (never fail over!).
3. **`CacheRepository`** (named store wrapper with `CACHE_PREFIX`, JSON encoding via `Json`, debug
   logging, and per-request memoization):
   - `get(key, Class<T>)`, `has(key)`, `pull(key, Class<T>)`, `many(Class<T>, String... keys)`
   - `put(key, value, ttl)`, `add(key, value, ttl)`, `putMany(map, ttl)`, `touch(key, ttl)`
   - `remember(key, ttl, Class<T>, Supplier<T>)` (treats decode errors on stale schema as cache miss)
   - `flexible(key, freshTtl, staleTtl, Class<T>, Supplier<T>)` (stale-while-revalidate refreshing on
     `Tasks.background`)
   - `increment(key, by)`, `incrementOrAdd(key, by, ttl)`
   - `forget(key)`, `flush()`, `prune()`
   - `memo()` (per-request memoization stored in `Current.attribute(...)`, invalidated on writes)
   - `lock(name, ttl)`, `restoreLock(name, owner)`, `forceReleaseLock(name)`
4. **`CacheLock` & `LockTimeoutException`** (extends `HttpException(423, "Locked")`):
   - `acquire()`, `release()`, `refresh()`, `refreshFor(Duration)`, `owner()`
   - `run(Runnable)` / `call(Callable<T>)` (auto-releases on return or exception)
   - `block(Duration wait)` / `blockRun(Duration wait, Runnable)` (throws `LockTimeoutException` on timeout)
5. **`CacheManager`** (`ServiceKey<CacheManager> KEY`, auto-booted in `ApplicationBuilder` with
   `memory`, `discard`, `failover` + extensible named stores) & **`Cache`** static facade (`Cache.get`,
   `Cache.put`, `Cache.remember`, `Cache.flexible`, `Cache.lock`, `Cache.memo`, `Cache.use(name)`, …).

## Database (`larajava-database`, package `io.belac.larajava.database.cache`)

- `CacheSchema.createTables()` creating `cache` (`key` PK, `value` blob/text, `expires_at_ms` bigint)
  and `cache_locks` (`name` PK, `owner` text, `expires_at_ms` bigint).
- `DatabaseCacheStore` implementing `CacheStore` with atomic lock acquisition, owner-checked release,
  refresh, pruning, and counter updates.
- `DatabaseCache.boot(BootContext)` registering `database`, `memory`, `discard`, and `failover`
  stores on `CacheManager`.

## Redis / Valkey (`larajava-redis`, package `io.belac.larajava.redis`)

- Zero-platform-thread RESP2 `RedisClient` built directly on JDK 27 virtual-thread `Socket` /
  `SSLSocket` with bounded connection pooling, `redis://` and `rediss://` URL parsing (`REDIS_URL`,
  `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `REDIS_DB`, `REDIS_CACHE_DB`), `AUTH`, `SELECT`,
  `PING`, `GET`, `SET` (`PX`/`NX`), `MGET`, `INCRBY`, `DEL`, `PEXPIRE`, `FLUSHDB`, and `EVAL` Lua
  scripts.
- `RedisCacheStore` implementing `CacheStore` with atomic `SET NX PX` locks, Lua-scripted
  owner-checked `releaseLock` / `refreshLock` / `increment`, and atomic Lua ZSET distributed
  semaphores (`acquirePermit`, `releasePermit`, `refreshPermit`, `activePermits`,
  `forceReleaseSemaphore`).
- `RedisCache.boot(BootContext)` registering `redis` (`REDIS_CACHE_DB`, default DB 1) alongside
  `memory`/`discard`/`failover`.
- `RedisRateLimitStore` implementing `RateLimitStore` with an atomic Lua token-bucket script in a
  per-key Redis Hash (so `clear(key)` is a single `DEL`).

## Distributed Semaphores & Concurrency Limiting

- `CacheStore` primitives (`acquirePermit`, `releasePermit`, `refreshPermit`, `activePermits`,
  `forceReleaseSemaphore`) across `MemoryCacheStore`, `DatabaseCacheStore` (`cache_semaphores`
  table), `RedisCacheStore` (Lua ZSETs), `DiscardCacheStore`, and primary-only `FailoverCacheStore`.
- `CacheSemaphore` (`Cache.semaphore(name, maxPermits, ttl)`, `Cache.restorePermit(name, owner)`,
  `Cache.forceReleaseSemaphore(name)`): `acquire`, `release`, `refresh`/`refreshFor`, `activeCount`,
  `run`, `block`/`blockRun`/`blockCall` (`LockTimeoutException` -> HTTP 423).
- `RateLimit.concurrency(key, maxConcurrent, lease)` and `ConcurrencyLimit` route middleware (`max`,
  `lease`, `waitUpTo`, `bucket`, `by`, `global`, `store`) rejecting excess concurrent requests with
  HTTP 429 (`TooManyAttemptsException`) and emitting `X-Concurrency-Limit`.
