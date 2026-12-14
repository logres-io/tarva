---
title: Redis
lead: Virtual-thread-native RESP2 Redis/Valkey client powering cache, atomic locks, distributed semaphores, sessions, queues, and Pub/Sub broadcasting.
---

## Zero-Dependency RESP2 Client (Java)

`seroni-redis` speaks RESP2 directly over JDK 27 virtual-thread sockets — zero Lettuce/Netty event-loop threads and zero third-party jars. It backs:
- `RedisCacheStore`, `RedisLock`, and `RedisSemaphore`
- `RedisSessionStore`
- `RedisQueueDriver`
- `RedisBroadcaster` (multi-node WebSocket fan-out)

```sh
REDIS_URL=redis://127.0.0.1:6379/0
CACHE_STORE=redis
QUEUE_CONNECTION=redis
```
