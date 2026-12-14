---
title: Cache & Atomic Locks
lead: Cache computed values, coordinate exclusive work with atomic locks, and cap concurrency with distributed semaphores.
---

## Cache Operations

Seroni provides `Memory`, `Database`, and `Redis` cache backends behind one unified API with deterministic injected `Clock` TTL expiration:

:::tabs
```java Java 27
Cache.put("pricing:tier1", rates, Duration.ofMinutes(15));
Rates cached = Cache.remember("pricing:tier1", Duration.ofMinutes(15), this::loadRates);
Cache.forget("pricing:tier1");
```
```ts TypeScript
await cache.put("pricing:tier1", rates, 900);
const cached = await cache.remember("pricing:tier1", 900, () => loadRates());
await cache.forget("pricing:tier1");
```
:::

## Atomic Locks

Prevent race conditions across workers or scheduled tasks with owner-verified atomic locks (`acquireLock` / `Cache.lock`):

:::tabs
```java Java 27
Cache.lock("billing:monthly", Duration.ofMinutes(5)).block(Duration.ofSeconds(10), () -> {
    runMonthlyBilling();
});
```
```ts TypeScript
const lock = await cache.acquireLock("billing:monthly", 300);
if (lock) {
  try {
    await runMonthlyBilling();
  } finally {
    await lock.release();
  }
}
```
:::
