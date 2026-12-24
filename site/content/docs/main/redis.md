---
title: Redis
lead: Zero-dependency RESP2 Redis/Valkey clients for Java 27 and TypeScript powering caches, atomic locks, counting semaphores, sessions, queues, and Pub/Sub broadcasting.
---

## Zero-Dependency RESP2 Clients

Both Tarva Java (`tarva-redis`) and Tarva TypeScript (`@tarvajs/async`) implement RESP2 directly over native sockets (`java.net.Socket` on virtual threads in Java; `node:net` / `node:tls` in Node.js, Bun, and Bun AOT) — no Lettuce/Netty event-loop jars and no `ioredis` dependency.

Both implementations back the same set of distributed primitives:
- **`RedisCacheStore`**: byte/JSON caching, atomic owner-checked Lua locks, and ZSET-backed distributed counting semaphores (`acquirePermit` in Java, `acquireSemaphore` in TypeScript).
- **`RedisSessionStore`**: TTL-enforced HTTP sessions compatible with `StartSession` / `startSession`.
- **`RedisQueueDriver`**: at-least-once background queues with Redis Cluster hash-tagged keys (`{queue}`), delayed/expired promotion Lua scripts, reservation leases, and attempt-fenced ack/release/fail.
- **`RedisBroadcaster`**: horizontal multi-node WebSocket/SSE fan-out over Redis Pub/Sub.

## Connecting & Running Commands

:::tabs
```java Java 27
var app = Application.configure(env)
    .withServices(RedisClient.KEY, RedisClient::boot)
    .build();

// Inside a request, job, or app.call(...):
RedisClient redis = RedisClient.KEY.get();
String pong = redis.ping();
redis.setPx("banner:v1", "hello".getBytes(StandardCharsets.UTF_8), 60_000);
long count = redis.incrBy("metrics:signups", 1);
```
```ts TypeScript
import { RedisClient } from "@tarvajs/async";

const redis = new RedisClient(process.env.REDIS_URL ?? "redis://127.0.0.1:6379/0");

const pong = await redis.ping();
await redis.set("banner:v1", "hello", { px: 60_000 });
const count = await redis.incrBy("metrics:signups", 1);

await redis.close();
```
:::

## Cache, Locks, Sessions, Queues & Broadcasting

:::tabs
```java Java 27
var redis = RedisClient.connect(RedisConfig.fromUrl(env.get("REDIS_URL")));

var cache = new RedisCacheStore(redis, clock);
var sessions = new RedisSessionStore(redis);
var queue = new RedisQueueDriver(redis, clock);
var broadcaster = new RedisBroadcaster(redis, hub);

// Atomic owner-checked lock & counting semaphore:
boolean locked = cache.acquireLock("billing:sync", ownerId, Duration.ofSeconds(30));
boolean permit = cache.acquirePermit("pdf:render", ownerId, 4, Duration.ofSeconds(60));
```
```ts TypeScript
import {
  RedisBroadcaster,
  RedisCacheStore,
  RedisClient,
  RedisQueueDriver,
  RedisSessionStore,
} from "@tarvajs/async";

const redis = new RedisClient(process.env.REDIS_URL ?? "redis://127.0.0.1:6379/0");

const cache = new RedisCacheStore(redis);
const sessions = new RedisSessionStore(redis);
const queue = new RedisQueueDriver(redis);
const broadcaster = new RedisBroadcaster(redis);

// Atomic owner-checked lock & ZSET counting semaphore:
const lock = await cache.acquireLock("billing:sync", 30);
const permit = await cache.acquireSemaphore("pdf:render", 4, 60);
try {
  // critical section
} finally {
  await permit?.release();
  await lock?.release();
}
```
:::

## Configuration

```sh
REDIS_URL=redis://127.0.0.1:6379/0
CACHE_STORE=redis
QUEUE_CONNECTION=redis
```

Use `rediss://` for TLS connections; in Java, `RedisConfig.forCache(config)` defaults to DB `1` (`REDIS_CACHE_DB`) so `Cache.flush()` never clears application keys in DB `0`.
