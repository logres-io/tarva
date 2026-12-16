---
title: Rate Limiting
lead: Protect API, authentication, and resource-intensive endpoints with token-bucket rate limiters, multi-window route throttling, concurrency limits, and standard HTTP 429 headers.
---

## Configuring Rate Limiters

Tarva Java uses a smooth **token-bucket** algorithm (`RateLimiter`) backed by `MemoryRateLimitStore`, `DatabaseRateLimitStore`, `RedisRateLimitStore`, or `DiscardRateLimitStore`, while Tarva TypeScript's `throttle` middleware uses any `CacheStore` (`MemoryCacheStore`, `DatabaseCacheStore`, or `RedisCacheStore`).

:::tabs
```java Java 27
import dev.tarva.database.rate.DatabaseRateLimits;
import dev.tarva.database.rate.RateLimitSchema;
import dev.tarva.foundation.Application;
import dev.tarva.rate.RateLimiter;
import dev.tarva.redis.RedisRateLimits;

// Default boot uses MemoryRateLimitStore (or DiscardRateLimitStore when CACHE_STORE=discard):
Application app = Application.configure(env)
    .withServices(RateLimiter.KEY, RateLimiter::boot)
    .build();

// Database-backed rate limiter (create table with RateLimitSchema.createTable()):
Application dbApp = Application.configure(env)
    .withServices(RateLimiter.KEY, DatabaseRateLimits::boot)
    .build();

// Redis-backed rate limiter (configurable key prefix via "rate.redis.prefix", default "tarva_rl:"):
Application redisApp = Application.configure(env)
    .withServices(RateLimiter.KEY, RedisRateLimits::boot)
    .build();
```
```ts TypeScript
import { DatabaseCacheStore, MemoryCacheStore, RedisCacheStore, RedisClient } from "@tarva/async";

// Pass any CacheStore to throttle() — memory for single-node/tests, database or Redis for clusters:
const memoryCache = new MemoryCacheStore();

const redis = new RedisClient(process.env.REDIS_URL ?? "redis://127.0.0.1:6379/1");
const redisCache = new RedisCacheStore(redis, "ratelimit:");
```
:::

## Defining Limits & Route Throttling

Attach `Throttle` (Java) or `throttle` (TypeScript) to individual routes or route groups. Every allowed response includes `X-RateLimit-Limit` and `X-RateLimit-Remaining` headers; once exhausted, Tarva responds with HTTP **`429 Too Many Requests`** along with `Retry-After`, `X-RateLimit-Limit`, and `X-RateLimit-Remaining: 0`.

:::tabs
```java Java 27
import dev.tarva.rate.Limit;
import dev.tarva.rate.Throttle;
import java.time.Duration;

// Single window helpers: perSecond, perMinute, perHour, perDay, per(max, Duration)
router.post("/api/login", AuthHandlers::login)
    .middleware(Throttle.perMinute(5).bucket("login"));

// Combine multiple windows on one route — every window must pass before tokens are consumed
router.post("/api/exports", ExportHandlers::store)
    .middleware(
        Throttle.perMinute(10)
            .and(Limit.perHour(60), Limit.perDay(200))
            .bucket("exports")
    );

// Custom interval
router.post("/api/otp", OtpHandlers::send)
    .middleware(Throttle.per(3, Duration.ofMinutes(15)).bucket("otp"));
```
```ts TypeScript
import { throttle } from "@tarva/async";

// 5 attempts per 60 seconds, keyed by route path + client IP by default
router.post("/api/login", AuthHandlers.login).middleware(
  throttle({
    cache: redisCache,
    maxAttempts: 5,
    decaySeconds: 60,
  }),
);

// Apply across a route group
router.group({ prefix: "/api/v1", middleware: [throttle({ cache: redisCache, maxAttempts: 60, decaySeconds: 60 })] }, (r) => {
  r.get("/orders", OrderHandlers.index);
  r.post("/orders", OrderHandlers.store);
});
```
:::

### Reusable Named & Parameterized Throttle Aliases (Java)

Register named rate limiters or Laravel-style `"throttle:60,1"` strings once in `MiddlewareRegistry` so route files stay declarative:

```java Java 27
Application app = Application.configure(env)
    .withMiddleware(m -> {
        // Named alias for a reusable policy
        m.alias("throttle.exports", Throttle.perMinute(10).and(Limit.perDay(100)).bucket("exports"));

        // Parameterized alias supporting "throttle:maxPerMinute" or "throttle:max,decayMinutes"
        m.parameterized("throttle", args -> {
            String[] parts = args.split(",");
            int max = Integer.parseInt(parts[0].strip());
            long minutes = parts.length > 1 ? Long.parseLong(parts[1].strip()) : 1L;
            return Throttle.per(max, Duration.ofMinutes(minutes));
        });
    })
    .withRouting(router -> {
        router.post("/api/login", AuthHandlers::login).middleware("throttle:5,1");
        router.post("/api/exports", ExportHandlers::store).middleware("throttle.exports");
    })
    .build();
```

### Custom Keys, Buckets & Scoping

By default in Java, `Throttle` scopes counters to the authenticated user ID (`Auth.id()`) when logged in, falling back to `request.remoteAddress()` (client IP). Use `.bucket(name)` to isolate routes that share identical limits, `.by(key)` for a static/custom partition key, or `.global()` to share one counter across all callers.

In TypeScript, `throttle` keys on `throttle:<path>:<remoteAddress>` by default and accepts `keyGenerator(remoteAddress)` to customize the key.

:::tabs
```java Java 27
// Isolated per-user/IP bucket so /search and /autocomplete don't share counters
router.get("/api/search", SearchHandlers::query)
    .middleware(Throttle.perMinute(30).bucket("search"));

// Shared global cap across all clients (e.g., expensive public webhook or upstream proxy)
router.post("/api/ai/summarize", AiHandlers::summarize)
    .middleware(Throttle.perSecond(20).bucket("ai-global").global());

// Custom partition key
router.post("/api/partner/sync", PartnerHandlers::sync)
    .middleware(Throttle.perMinute(120).bucket("partner").by("partner-acme"));
```
```ts TypeScript
// Key by IP globally across multiple endpoints (ignoring req.path)
const apiLimiter = throttle({
  cache: redisCache,
  maxAttempts: 100,
  decaySeconds: 60,
  keyGenerator: (ip) => `api-global:${ip}`,
});

router.get("/api/items", ItemHandlers.index).middleware(apiLimiter);
router.post("/api/items", ItemHandlers.store).middleware(apiLimiter);
```
:::

## Programmatic Rate Limiting & Validation Errors (Java)

Use the `RateLimit` static facade inside handlers, jobs, or services for fine-grained checks (such as per-email login throttling) without tying limits to HTTP middleware. Calling `TooManyAttemptsException#on(field, message)` turns a 429 error directly into a 422 `ValidationException` with `:seconds` interpolated:

```java Java 27
import dev.tarva.rate.Limit;
import dev.tarva.rate.Quota;
import dev.tarva.rate.RateLimit;
import dev.tarva.rate.TooManyAttemptsException;

public Response login(Request req, LoginInput input) {
    String key = "login:" + input.email().toLowerCase() + "|" + req.remoteAddress();
    Limit loginLimit = Limit.perMinute(5);

    try {
        // Check without consuming a token; consume only on failed password check
        RateLimit.check(key, loginLimit);
    } catch (TooManyAttemptsException e) {
        throw e.on("email", "Too many login attempts. Please try again in :seconds seconds.");
    }

    User user = authService.verifyCredentials(input.email(), input.password());
    if (user == null) {
        RateLimit.hit(key, loginLimit); // record failed attempt unconditionally
        throw ValidationException.with("email", "Invalid credentials.");
    }

    RateLimit.clear(key); // reset after successful login
    return Response.json(Map.of("ok", true));
}

// Other helpers:
Quota quota = RateLimit.attempt("sms:" + userId, Limit.perMinute(2), Limit.perDay(10));
int left = RateLimit.remaining("sms:" + userId, Limit.perDay(10));
```

When passing multiple `Limit` windows to `RateLimit.attempt(...)`, Tarva checks every secondary window first so a blocked secondary limit never burns tokens from a passing primary window.

## Concurrency Limiting (`ConcurrencyLimit`)

Rate limits cap requests over time; **concurrency limits** cap how many slow requests or jobs may run *simultaneously*.

Tarva Java provides `ConcurrencyLimit` middleware (and `RateLimit.concurrency(...)`) backed by `CacheSemaphore` across `memory`, `database`, and `redis` stores. Each permit holds a safety-net lease TTL (default `60s`) so a crashed node never permanently leaks capacity. Excess requests receive HTTP `429 Too Many Requests`; allowed responses carry an `X-Concurrency-Limit` header.

:::tabs
```java Java 27
import dev.tarva.rate.ConcurrencyLimit;
import dev.tarva.rate.RateLimit;
import java.time.Duration;

// Allow at most 2 simultaneous exports per user (or IP), waiting up to 3s before returning 429:
router.post("/api/exports", ExportHandlers::generate)
    .middleware(
        ConcurrencyLimit.max(2)
            .bucket("exports")
            .lease(Duration.ofMinutes(2))
            .waitUpTo(Duration.ofSeconds(3))
            .store("redis") // optional: pin to a named cache store
    );

// Global concurrency cap across all callers:
router.post("/api/pdf/render", PdfHandlers::render)
    .middleware(ConcurrencyLimit.max(8).bucket("pdf-pool").global());

// Programmatic concurrency gate inside a service or job:
RateLimit.concurrency("stripe:reconcile", 3, Duration.ofMinutes(5))
    .blockRun(Duration.ofSeconds(10), this::reconcileLedger);
```
```ts TypeScript
import { HttpException, type Middleware } from "@tarva/core";
import type { RedisCacheStore } from "@tarva/async";

// Build a cluster-wide concurrency middleware using RedisCacheStore.acquireSemaphore:
function concurrencyLimit(cache: RedisCacheStore, maxConcurrent: number, leaseSeconds = 60): Middleware {
  return async (req, next) => {
    const key = `concurrency:${req.path}:${req.remoteAddress ?? "anonymous"}`;
    const permit = await cache.acquireSemaphore(key, maxConcurrent, leaseSeconds);
    if (!permit) {
      throw new HttpException(429, "Too Many Concurrent Requests", [
        { name: "Retry-After", value: "1" },
      ]);
    }
    try {
      const res = await next(req);
      return res.withHeader("X-Concurrency-Limit", String(maxConcurrent));
    } finally {
      await permit.release();
    }
  };
}
```
:::

## Response Headers Reference

| Header | When Set | Meaning |
| --- | --- | --- |
| `X-RateLimit-Limit` | Every throttled response (`2xx` and `429`) | Maximum burst/attempts allowed for the tightest active window |
| `X-RateLimit-Remaining` | Every throttled response (`2xx` and `429`) | Remaining attempts in the window (`0` on `429`) |
| `Retry-After` | `429 Too Many Requests` only | Whole seconds until the caller may retry |
| `X-Concurrency-Limit` | Allowed `ConcurrencyLimit` responses (Java) | Configured maximum in-flight concurrency |

## Testing Rate Limits

Because rate limiters read time from the application's injected clock, freeze and advance time in tests to verify both throttling and window recovery without real delays:

:::tabs
```java Java 27
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.time.Duration;
import java.util.Map;

MutableClock clock = MutableClock.startingAtEpochOf2026();
Application app = buildApp(clock); // configured via .withClock(clock)
TestClient client = TestClient.of(app);

// First 5 requests succeed with decreasing remaining header
for (int i = 0; i < 5; i++) {
    client.postJson("/api/login", Map.of("email", "a@example.com"))
        .assertStatus(200)
        .assertHeader("X-RateLimit-Limit", "5");
}

// 6th request is rejected with 429 and Retry-After
client.postJson("/api/login", Map.of("email", "a@example.com"))
    .assertStatus(429)
    .assertHeader("X-RateLimit-Remaining", "0")
    .assertHeaderPresent("Retry-After");

// Advance past the decay window and verify recovery
clock.travel(Duration.ofMinutes(1));
client.postJson("/api/login", Map.of("email", "a@example.com"))
    .assertStatus(200);
```
```ts TypeScript
import { MemoryCacheStore, throttle } from "@tarva/async";
import { Application, Env, MutableClock, TarvaResponse } from "@tarva/core";
import { TestClient } from "@tarva/testing";

const clock = new MutableClock("2026-01-01T00:00:00Z");
const cache = new MemoryCacheStore();

const app = Application.configure(Env.of({ APP_ENV: "testing" }))
  .withClock(clock)
  .withRouting((r) => {
    r.post("/api/login", () => TarvaResponse.json({ ok: true })).middleware(
      throttle({ cache, maxAttempts: 2, decaySeconds: 60 }),
    );
  })
  .build();

const client = TestClient.of(app);

(await client.post("/api/login")).assertStatus(200).assertHeader("X-RateLimit-Remaining", "1");
(await client.post("/api/login")).assertStatus(200).assertHeader("X-RateLimit-Remaining", "0");
(await client.post("/api/login")).assertStatus(429).assertHeader("Retry-After", "60");

clock.travelSeconds(61);
(await client.post("/api/login")).assertStatus(200);
```
:::
