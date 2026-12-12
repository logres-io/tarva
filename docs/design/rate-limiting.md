# Design: Rate Limiting (phase 4a)

Reference: Laravel Go (`go.laravel.com/rate`, `middleware.Throttle`) and Laravel Rust (`laravel::rate_limit`, `Throttle`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource` (no `Instant.now()`);
no `ThreadLocal`; no mocks.

## Core (`larajava-core`, package `io.belac.larajava.rate`)

1. **`Limit`** (`@ValueBased` record `(int maxAttempts, Duration decay)`):
   - Factories: `Limit.perSecond(n)`, `Limit.perMinute(n)`, `Limit.perHour(n)`, `Limit.perDay(n)`,
     `Limit.per(n, Duration)`.
   - Validates `maxAttempts >= 1` and `decay > 0`.
2. **`Quota`** (`@ValueBased` record `(int limit, int remaining, Instant resetAt)`).
3. **`TooManyAttemptsException`** (extends `HttpException`):
   - HTTP `429 Too Many Requests` with `Retry-After`, `X-RateLimit-Limit`, `X-RateLimit-Remaining: 0`.
   - Exposes `limit()`, `retryAfter()` (`Duration`), `retryAfterSeconds()` (`long >= 1`).
   - `.on(String field, String message)` returns a `ValidationException` replacing `:seconds` with
     `retryAfterSeconds()` (matching Go's `tooMany.On("email", "Too many login attempts. Please try again in :seconds seconds.")`).
4. **Token-bucket store (`RateLimitStore`)**:
   - `Quota attempt(String key, Limit limit, InstantSource clock)` (consumes 1 token or throws `TooManyAttemptsException`).
   - `Quota check(String key, Limit limit, InstantSource clock)` (peeks without consuming, throws if `< 1` token).
   - `Quota hit(String key, Limit limit, InstantSource clock)` (consumes 1 token even if already at 0, clamps at 0).
   - `void clear(String key)` (clears all buckets for `key`).
   - Implementations:
     - `MemoryRateLimitStore` (`ConcurrentHashMap`, lock-free per-key `compute`, `Lottery.odds(2, 100)` stale GC).
     - `DiscardRateLimitStore` (never throttles).
5. **`RateLimiter`** (`ServiceKey<RateLimiter> KEY`, booted via `RateLimiter::boot` defaulting to `MemoryRateLimitStore`, or `DatabaseRateLimits::boot` in `larajava-database`):
   - Multi-limit `attempt(key, limits...)`: checks EVERY limit first before consuming so a failing secondary limit does not waste tokens on a passing primary limit, returning the tightest `Quota`.
   - `check(key, limits...)`, `hit(key, limits...)`, `clear(key)`, `remaining(key, limit)`.
6. **`RateLimit`** static facade delegating to `RateLimiter.KEY.get()` (with fallback to a process-scoped default if not registered? No — like `SessionManager` / `Encrypter`, bound via `RateLimiter.KEY`, and `ApplicationBuilder` registers an in-memory `RateLimiter` by default if none was configured so `Throttle` works out of the box just like Laravel Go/Rust!).
7. **`Throttle`** middleware (`io.belac.larajava.rate.Throttle`):
   - Factories: `Throttle.perSecond(n)`, `Throttle.perMinute(n)`, `Throttle.perHour(n)`, `Throttle.perDay(n)`, `Throttle.per(n, duration)`, `Throttle.of(Limit)`.
   - Immutable fluent refinements: `.and(Limit...)`, `.bucket(String)`, `.by(String)`, `.global()`.
   - Client key: explicit `by(key)` > `global` > authenticated user `"user:" + Auth.id()` > guest `"ip:" + remoteAddress` (defaulting to `"127.0.0.1"`).
   - Adds `X-RateLimit-Limit` and `X-RateLimit-Remaining` headers to every response (including 429 + `Retry-After`).

## Database (`larajava-database`, package `io.belac.larajava.database.rate`)

- `RateLimitSchema.createTable()` (`rate_limits`: `bucket_key` PK, `base_key` indexed, `tokens` double, `updated_at_nanos` bigint, `expires_at` bigint).
- `DatabaseRateLimitStore` implementing `RateLimitStore` (transactional read-modify-write on SQLite/Postgres/MySQL/MariaDB).
- `DatabaseRateLimits.boot(BootContext)` for `withServices(RateLimiter.KEY, DatabaseRateLimits::boot)`.

## Testing (`larajava-testing`)

- `TestClient.withIp(String ip)` (defaults to `"127.0.0.1"`).
- `TestResponse.assertTooManyRequests()` (asserts 429).
