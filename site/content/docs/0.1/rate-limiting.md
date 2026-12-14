---
title: Rate Limiting
lead: Throttle API and authentication endpoints with atomic Memory, Database, or Redis counters and standard HTTP 429 headers.
---

## Route Throttling

Seroni's throttle middleware sets `X-RateLimit-Limit` and `X-RateLimit-Remaining` on every response, and rejects excess traffic with HTTP **`429 Too Many Requests`** + `Retry-After`:

:::tabs
```java Java 27
router.post("/api/login", AuthHandlers::login)
    .middleware("throttle:5,1"); // 5 attempts per minute
```
```ts TypeScript
router.post("/api/login", AuthHandlers.login).middleware(
  throttle({ cache, maxAttempts: 5, decaySeconds: 60 }),
);
```
:::
