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

Application code imports only `@tarvajs/runtime`:

```ts
import {
  createCpuPool,
  defaultServer,
  detectAvailableCores,
  openDatabase,
  runtimeInfo,
} from "@tarvajs/runtime";
```

Because `@tarvajs/runtime/package.json` defines standard conditional `"exports"` (`"bun"` vs `"node"` / `"default"`), Bun and Bun AOT resolve `@tarvajs/runtime-bun` directly at bundle time (shipping **zero** `uWebSockets.js` or `node:http` code), while Node.js resolves `@tarvajs/runtime-node` automatically.

## CPU Worker Offload Pool (`app.cpu` / `createCpuPool`)

Keep the HTTP event loop responsive during CPU-heavy work (hashing, crypto, PDF/report rendering, compression, large JSON transforms) by offloading compute to Tarva's fixed-size `node:worker_threads` pool — works identically on Node.js, Bun, and Bun AOT binaries:

```ts
import { Application, Cpu, TarvaResponse } from "@tarvajs/core";
import { defaultServer } from "@tarvajs/runtime";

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
      return TarvaResponse.bytes(200, new Uint8Array(gz), "application/gzip");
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
On Node.js, `@tarvajs/runtime-node` uses `uWebSockets.js` by default and automatically falls back to `node:http` with a warning if a host platform lacks a prebuilt binary. Set `HTTP_ENGINE=node` to opt into `node:http` explicitly. See [Deployment](../deployment/) for multi-core `HTTP_WORKERS` tuning. It comes from GitHub, not npm, so your app lists it in its own `optionalDependencies`, as new projects do.
:::

## Experimental: Perry (TypeScript)

[Perry](https://perryts.com) compiles TypeScript ahead of time to a native binary, with no JavaScript engine inside. Tarva TypeScript applications compile with it unmodified and run on `@tarvajs/runtime-node`, but **it is not a supported production target**: some features below do not work. For a single-file executable, use [Bun AOT](../deployment/).

```sh
npx @perryts/perry@0.5.1665 compile src/main.ts -o dist/myapp
HTTP_ENGINE=node ./dist/myapp
```

Tested with Perry 0.5.1665:

| Area | On Perry |
|---|---|
| Routing, middleware, validation, sessions, Datastar SSE | Works |
| HTTP server | `node:http` only; Perry cannot load `uWebSockets.js`, a V8 addon |
| `HTTP_WORKERS` | Works |
| SQLite (`node:sqlite`) and PostgreSQL (`postgres.js`) | Works |
| Encryption, signed URLs, `scrypt` password hashing | Works |
| Reverb WebSocket server | Accepts clients and broadcasts to them |
| WebSocket client | Does not work: receives no messages |
| `CpuPool` and isolated workers | Simple synchronous tasks only; `async` tasks fail |
| OIDC sign-in (RS256) | Does not work: valid ID tokens are rejected |
| Token signing keys (`SigningKeyPair`) | Unreliable: exporting a public key failed in one test run and passed in another |
| Inertia v3, outbound HTTP client | Some tests fail |
| MySQL, Redis | Not tested against a live server |

Perry's own Bun mode (`--platform bun`) is not usable with Tarva: `Bun.serve` cuts streamed responses short, and `Bun.SQL` does not support PostgreSQL.

**Seroni TypeScript** also runs on Perry 0.5.1665, but has been tried less. One application, with JSON routes, validation, health checks, metrics and PostgreSQL reads, gave the same answers as on Node.js. Seroni must be bundled first, because Perry does not compile its Kysely dependency directly:

```sh
bun build src/main.ts --target=node --conditions=node --outdir dist --external uWebSockets.js
npx @perryts/perry@0.5.1665 compile dist/main.js -o dist/myapp
```
