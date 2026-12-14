---
title: Runtime Engines
lead: Understand how Seroni specializes HTTP, SQL, hashing, and packaging for Java 27, Node.js, Bun, and Bun AOT.
---

## Runtime Adapter Matrix

| Layer | Seroni Java 27 | Seroni TS (Node.js) | Seroni TS (Bun / Bun AOT) |
|---|---|---|---|
| **HTTP Server** | Vert.x 5 + Virtual Threads (`nio`/`epoll`/`io_uring`) | **`uWebSockets.js` v20.72** (auto fallback to `node:http`) | Native Zig **`Bun.serve()`** |
| **SQLite** | `sqlite-jdbc` | Built-in **`node:sqlite`** (`DatabaseSync`) | Built-in **`bun:sqlite`** |
| **PostgreSQL** | Custom VT JDBC Pool or Vert.x 5 SQL | **`postgres.js`** (16-conn pool) | Native Zig **`Bun.SQL`** |
| **MySQL 8.4** | Custom VT JDBC Pool | **`mysql2/promise`** | Native Zig **`Bun.SQL`** |
| **Password Hashing** | Pure-Java Argon2id / BCrypt | Built-in `node:crypto.scrypt` | Native Zig **`Bun.password`** (Argon2id) |
| **Post-Quantum Crypto** | JDK 27 JCA (`ML-DSA`, `ML-KEM`) | `@noble/post-quantum` (pure audited JS) | `@noble/post-quantum` (AOT safe) |
| **Packaging** | `jlink` + AOT cache or GraalVM Native PGO | ESM `dist/` + Node.js | Single executable (`bun build --compile --bytecode`) |

## Zero-Overhead Conditional Exports (TypeScript)

Application code imports only `@seroni/runtime`:

```ts
import { defaultServer, openDatabase, runtimeInfo } from "@seroni/runtime";
```

Because `@seroni/runtime/package.json` defines standard conditional `"exports"` (`"bun"` vs `"node"` / `"default"`), Bun and Bun AOT resolve `@seroni/runtime-bun` directly at bundle time (shipping **zero** `uWebSockets.js` or `node:http` code), while Node.js resolves `@seroni/runtime-node` automatically.

:::tip Controlling the Node.js HTTP Engine
On Node.js, `@seroni/runtime-node` uses `uWebSockets.js` by default and automatically falls back to `node:http` with a warning if a host platform lacks a prebuilt binary. Set `HTTP_ENGINE=node` to opt into `node:http` explicitly.
:::
