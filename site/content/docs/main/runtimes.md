---
title: Runtime Engines
lead: Understand how Tarva specializes HTTP, SQL, hashing, multi-core scaling, and CPU offload pools for Java 27, Node.js, Bun, and Bun AOT.
---

## Runtime Adapter Matrix

| Layer | Tarva Java 27 | Tarva TS (Node.js) | Tarva TS (Bun / Bun AOT) |
|---|---|---|---|
| **HTTP Server** | Vert.x 5 + Virtual Threads (`nio`/`epoll`/`io_uring`) | **`uWebSockets.js` v20.72** (auto fallback to `node:http`) | Native Zig **`Bun.serve()`** |
| **Multi-Core HTTP** | Multi-event-loop Vert.x + Virtual Threads | `HTTP_WORKERS=auto\|N` (`node:cluster` + `SO_REUSEPORT`) | `HTTP_WORKERS=auto\|N` (`Bun.spawn` + `reusePort: true`) |
| **CPU Offload Pool** | Virtual / Platform Worker Executors | `CpuPool` / `app.cpu()` (`node:worker_threads`) | `CpuPool` / `app.cpu()` (`node:worker_threads`, AOT safe) |
| **SQLite** | `sqlite-jdbc` | Built-in **`node:sqlite`** (`DatabaseSync`) | Built-in **`bun:sqlite`** |
| **PostgreSQL** | Custom VT JDBC Pool or Vert.x 5 SQL | **`postgres.js`** (auto-split pool) | Native Zig **`Bun.SQL`** (auto-split pool) |
| **MySQL 8.4** | Custom VT JDBC Pool | **`mysql2/promise`** (auto-split pool) | Native Zig **`Bun.SQL`** (auto-split pool) |
| **Password Hashing** | Pure-Java Argon2id / BCrypt | Built-in `node:crypto.scrypt` | Native Zig **`Bun.password`** (Argon2id) |
| **Post-Quantum Crypto** | JDK 27 JCA (`ML-DSA`, `ML-KEM`) | `@noble/post-quantum` (pure audited JS) | `@noble/post-quantum` (AOT safe) |
| **Packaging** | `jlink` + AOT cache or GraalVM Native PGO | ESM `dist/` + Node.js | Single executable (`bun build --compile --bytecode`) |

## Zero-Overhead Conditional Exports (TypeScript)

Application code imports only `@tarva/runtime`:

```ts
import {
  createCpuPool,
  defaultServer,
  detectAvailableCores,
  openDatabase,
  runtimeInfo,
} from "@tarva/runtime";
```

Because `@tarva/runtime/package.json` defines standard conditional `"exports"` (`"bun"` vs `"node"` / `"default"`), Bun and Bun AOT resolve `@tarva/runtime-bun` directly at bundle time (shipping **zero** `uWebSockets.js` or `node:http` code), while Node.js resolves `@tarva/runtime-node` automatically.

## CPU Worker Offload Pool (`app.cpu` / `createCpuPool`)

Keep the HTTP event loop responsive during CPU-heavy work (hashing, crypto, PDF/report rendering, compression, large JSON transforms) by offloading compute to Tarva's fixed-size `node:worker_threads` pool — works identically on Node.js, Bun, and Bun AOT binaries:

```ts
import { Application, Cpu, TarvaResponse } from "@tarva/core";
import { defaultServer } from "@tarva/runtime";

const app = Application.configure()
  .withServer(defaultServer())
  .withCpuPool({
    size: "auto",          // Container-aware core count (or explicit N)
    maxQueue: 256,         // Backpressure cap (rejects with 503 CpuPoolQueueFullError)
    defaultTimeoutMs: 10_000,
    tasks: {
      compress: (buf: ArrayBuffer, ctx) => {
        const zlib = require("node:zlib");
        const out = zlib.gzipSync(new Uint8Array(buf));
        const ab = out.buffer.slice(out.byteOffset, out.byteOffset + out.byteLength);
        return ctx.transfer(ab, [ab]); // Zero-copy transferable ArrayBuffer return
      },
    },
  })
  .withRouting((r) => {
    r.post("/compress", async (req) => {
      const ab = req.body.buffer.slice(req.body.byteOffset, req.body.byteOffset + req.body.byteLength);
      const gz = await Cpu.exec<ArrayBuffer, ArrayBuffer>("compress", ab, {
        transfer: [ab],   // Zero-copy input transfer (detaches caller buffer)
        timeoutMs: 5_000, // Terminates & replaces hung worker on timeout (504)
      });
      return TarvaResponse.bytes(new Uint8Array(gz), 200, "application/gzip");
    });
  })
  .build();

// Direct usage outside routes & O(1) pool telemetry
const digest = await app.cpu((text: string) => text.toUpperCase(), "tarva");
const { size, active, queued } = app.cpuPool().stats();

// Cleanly terminates all worker threads
await app.close();
```

You can also create standalone pools with `createCpuPool({ size: 4, maxQueue: 128 })`. Timed-out tasks throw `CpuPoolTimeoutError` (`status: 504`), immediately terminate the stuck worker thread, and replace it automatically; full queues throw `CpuPoolQueueFullError` (`status: 503`).

:::tip Controlling the Node.js HTTP Engine
On Node.js, `@tarva/runtime-node` uses `uWebSockets.js` by default and automatically falls back to `node:http` with a warning if a host platform lacks a prebuilt binary. Set `HTTP_ENGINE=node` to opt into `node:http` explicitly. See [Deployment](../deployment/) for multi-core `HTTP_WORKERS` tuning.
:::
