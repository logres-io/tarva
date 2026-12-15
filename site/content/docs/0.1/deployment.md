---
title: Deployment
lead: Ship lean JVM jlink + AOT bundles, 7 MB GraalVM native images, Node uWebSockets.js containers, or 18 ms Bun AOT single binaries.
---

## Java 27: `jlink` + JDK 27 AOT Cache Bundle

`tarva build --bundle --aot` links a minimal ~54 MB custom JDK runtime containing only the modules your app uses, records a JDK 27 AOT cache (`app.aot`) via a training pass, and generates a tuned launcher script:

```sh
tarva build --bundle --aot
# Optional: save ~20 MB more idle Linux RAM (disables AOT cache ASLR)
tarva build --bundle --aot --fixed-aot-address
```

## Java 27: GraalVM Native Image (Plain & PGO)

Compile to a single native binary (~7 MB idle, ~29 MB peak under load) with automatic reachability metadata from `tarva-processor`:

```sh
GRAALVM_HOME=/path/to/graalvm-25 tarva build --native --pgo
```

## TypeScript: Bun AOT Single Executable

Compile your TypeScript application into a self-contained native binary (~18 ms cold start, ~8 MB idle footprint) with zero external runtime dependencies:

```sh
tarva build --target=bun-aot
./dist/myapp
```

## TypeScript: Node.js (`uWebSockets.js`) & Bun Bundle

```sh
tarva build --target=node   # Compiles ESM output to dist/ for Node.js
tarva build --target=bun    # Bundles to dist/main.js for Bun
```

## TypeScript: Multi-Core HTTP Workers (`HTTP_WORKERS`)

By default (`HTTP_WORKERS=1` or unset), Tarva TypeScript runs inline on the main thread with **zero** clustering overhead — ideal for 1-vCPU containers and local development.

On multi-core hosts and containers, enable multi-core HTTP workers via `HTTP_WORKERS=auto` (or an explicit count like `HTTP_WORKERS=4`) or `app.serve({ workers: "auto" })`:

```sh
# Auto-detect container-aware CPU count (Linux cgroup v2 cpu.max / v1 quota)
HTTP_WORKERS=auto ./dist/myapp

# Or pin an explicit worker count on Node.js / Bun
HTTP_WORKERS=4 node dist/main.js
```

```ts
const running = await app.serve({
  host: "0.0.0.0",
  port: 8000,
  workers: "auto", // reads HTTP_WORKERS when omitted; defaults to 1
});
```

### How Multi-Core Scaling Works

- **Container-aware CPU detection:** `detectAvailableCores()` starts from `os.availableParallelism()` and caps by Linux cgroup v2 (`/sys/fs/cgroup/cpu.max`) or cgroup v1 quota so a 2-vCPU container on a 64-core node spawns 2 workers, never 64.
- **Bun & Bun AOT:** Spawns `N` worker processes with `reusePort: true` (`SO_REUSEPORT` on Linux) and `TARVA_HTTP_WORKER_ID=1..N` / `TARVA_HTTP_WORKER_COUNT=N`, working identically under `bun run` and `bun build --compile --bytecode` standalone executables.
- **Node.js (`uWebSockets.js` & `node:http`):** Coordinates `N` workers via `node:cluster` with `SO_REUSEPORT` enabled on `uWebSockets.js` sockets and graceful `SIGINT`/`SIGTERM` shutdown propagated to every worker.
- **Automatic DB pool splitting:** `openDatabase()` / `openPostgresDriver()` / `openMysqlDriver()` automatically divide `DB_MAX_CONNECTIONS` across workers via `splitPoolSize(poolMax, workers)` (`Math.max(2, Math.floor(poolMax / workers))`) so total connections across `N` workers never exhaust database `max_connections`.
- **Single-instance background workers:** `app.queue()`, `QueueWorker`, and `Scheduler.start()` automatically skip inside HTTP worker processes so queues and cron tasks execute once on a dedicated worker rather than duplicating `N` times.

:::warning Memory & Shared-State Trade-Offs
Each HTTP worker runs in its own OS process with an independent JS heap, multiplying baseline RSS proportionally to `N`. Keep `HTTP_WORKERS=1` on 1-vCPU instances. Whenever `HTTP_WORKERS > 1`, back sessions, caches, rate limiters, and queues with PostgreSQL or Redis (`DatabaseSessionStore`, `RedisCacheStore`, `DatabaseQueueDriver`, `RedisQueueDriver`) instead of per-process in-memory stores.
:::

:::tip Linux Memory Tuning (JVM)
Tarva's generated launcher automatically sets `MALLOC_ARENA_MAX=2`, `-XX:+UseSerialGC`, `-Xmx64m`, `-Xmn32m`, `-XX:+UseCompactObjectHeaders`, and `-XX:TrimNativeHeapInterval=1000` on Linux for ~60 MB idle RSS.
:::
