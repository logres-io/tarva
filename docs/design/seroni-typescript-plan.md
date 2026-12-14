# Seroni TypeScript — Architectural Plan (Node.js + Bun + Bun AOT)

**Goal:** Build **Seroni TypeScript** (`@seroni/*`) as a first-class twin to **Seroni Java** — delivering identical Laravel parity + Seroni's architectural improvements (`@Version` optimistic locking, compile-time typed SQL, sealed B2C/B2B/M2M principals, Post-Quantum Passport/Exports/Webhooks, Enterprise OIDC, Datastar 1.0.5 + UI kit, Inertia v3, Wayfinder, OpenAPI 3.1.0, and `SeroniDashboard`) — while **automatically selecting the best-in-class runtime primitives for Node.js, Bun, or Bun AOT (`bun build --compile`)** at deploy/build time with **zero runtime branching overhead and zero dead polyfills**.

**Status (2026-12-14):** Phases **T1–T6 implemented and verified** under `typescript/` and unified Go `cli/`:
- 9 packages: `@seroni/core`, `@seroni/database`, `@seroni/security`, `@seroni/async`, `@seroni/ui`, `@seroni/runtime`, `@seroni/runtime-node`, `@seroni/runtime-bun`, `@seroni/testing`.
- Verified on **Node.js v26.15.0** (native `uWebSockets.js` v20.72.0 + `node:http` fallback + `node:sqlite`), **Bun 1.4.5** (`Bun.serve` + `bun:sqlite`), and compiled **Bun AOT** (`bun build --compile --bytecode`) single executables, plus end-to-end `seroni new --ts`, `seroni test`, and `seroni build --target=bun-aot`.

---

## 1. Core Architectural Principle: Write Once, Specialize at Build Time

Application code imports only `@seroni/*` — never `node:http`, `uWebSockets`, `pg`, `Bun.serve`, or `Bun.sql` directly.

### How Node vs. Bun Switching Works (Zero Overhead)
Every runtime-sensitive package (`@seroni/http`, `@seroni/database`, `@seroni/redis`, `@seroni/crypto`, `@seroni/storage`, `@seroni/process`, `@seroni/ui`) defines **standard `package.json` conditional `"exports"`**:

```json
{
  "name": "@seroni/runtime",
  "exports": {
    "./http": {
      "bun": "./dist/adapters/bun/http.js",
      "node": "./dist/adapters/node/http.js",
      "default": "./dist/adapters/node/http.js"
    },
    "./sql": {
      "bun": "./dist/adapters/bun/sql.js",
      "node": "./dist/adapters/node/sql.js",
      "default": "./dist/adapters/node/sql.js"
    }
  }
}
```

- **Running on Node.js (`seroni dev --runtime=node` / `seroni build --target=node`):** Node resolves the `"node"` export condition (and `esbuild`/`rolldown` bundles with `--conditions=node`). Zero Bun APIs ever enter the bundle.
- **Running on Bun (`seroni dev --runtime=bun` / `seroni build --target=bun`):** Bun natively resolves the `"bun"` export condition. Zero Node third-party server/driver overhead is loaded.
- **Compiling to Bun AOT Single Binary (`seroni build --target=bun-aot`):** Runs `bun build --compile --minify --bytecode` with `--conditions=bun`, producing a single standalone executable (comparable to Seroni Java's GraalVM native image, Laravel Go, and Laravel Rust) with static UI assets & migrations embedded via Bun's `import ... with { type: "file" }`.

---

## 2. Best-in-Class Dual-Target Runtime Matrix

| Subsystem | Node.js Target (Node 24/25+ LTS) | Bun / Bun AOT Target (Bun 1.3+) | Shared Seroni Contract |
|---|---|---|---|
| **HTTP Server & WebSockets** | **uWebSockets.js** (or **Fastify / Undici + `ws`** fallback when native binary unavailable; `node:http` fallback) | **`Bun.serve()`** (native Zig/uWS HTTP/1.1 + WebSockets + `routes` radix dispatch + zero-copy `Bun.file`) | `@seroni/http` (`Request`, `Response`, `Router`, middleware, SSE, Reverb/Pusher v7 WS `/app/{appKey}`) |
| **Ambient Request/Service Scope** | **`AsyncLocalStorage`** (`node:async_hooks`) | **`AsyncLocalStorage`** (natively optimized in Bun/JSC) | Mirrors Java 27 `ScopedValue`: `Current`, `DB`, `Auth`, `Session`, `Context`, `Tracer`, `Lang`, `TrustProxies` — zero DI container! |
| **PostgreSQL** | **`postgres` (postgres.js)** — fastest pure-JS pipelined PG driver, tagged template & prepared-statement cache | **`Bun.sql` (native Zig PostgreSQL client)** — zero-copy, native pipelining, built into binary | `SqlExecutor` SPI (`query`, `exec`, `transaction`, savepoints, `= any($1::bigint[])`, read/write replicas) |
| **MySQL / MariaDB** | **`mysql2`** (prepared-statement cache) | **`Bun.sql` (native Zig MySQL client)** (or `mysql2` fallback if needed) | Same `SqlExecutor` SPI & `Dialect` SQL rewriter |
| **SQLite** | **`node:sqlite` (`DatabaseSync`)** or **`better-sqlite3`** | **`bun:sqlite`** (native Zig SQLite, WAL mode, prepared-statement cache) | Same `SqlExecutor` SPI; rejects `:memory:` for pooled apps unless single-conn |
| **Redis / Valkey** | **`ioredis`** (or lightweight RESP2 pooled client over `node:net`) | **`Bun.redis`** (native Zig Redis/Valkey client) + Pub/Sub | `@seroni/redis`: `RedisCacheStore`, Lua locks & ZSET semaphores, `RedisQueueDriver`, `RedisSessionStore`, `RedisBroadcaster` |
| **Password Hashing** | **`@node-rs/argon2` & `@node-rs/bcrypt`** (or native `node:crypto.scrypt` + pure-TS Argon2id/bcrypt fallback) | **`Bun.password.hash` / `Bun.password.verify`** (native Zig Argon2id & bcrypt!) | `Hash.make`/`check`/`needsRehash`, `PasswordHash` redacted wrapper |
| **Post-Quantum Crypto (ML-DSA / ML-KEM)** | **Node 24/25+ native `node:crypto`** (OpenSSL 3.5 FIPS 203/204 `ML-DSA-44/65/87`, `ML-KEM-768/1024`, `Ed25519`) with automatic **`@noble/post-quantum`** fallback on older builds | **`@noble/post-quantum`** (pure audited audited-JS FIPS 203/204, compiles cleanly into Bun AOT with zero native addons!) + `Bun.CryptoHasher` / `node:crypto` for `Ed25519` & `AES-256-GCM` | Identical wire formats to Seroni Java: `SigningAlgorithm`, `SigningKeyRing`, JWKS, `ExportSigner`, `PqEnvelope` (cross-verifiable between Java & TS!) |
| **Outbound HTTP Client** | **`undici`** (Node's native HTTP/1.1 + HTTP/2 connection pool) | **`fetch` (Bun native Zig HTTP client)** | `@seroni/http-client`: retries, timeouts, SSE streaming, W3C `traceparent`, `HttpFake` |
| **Filesystem & S3 Storage** | `node:fs/promises` + lightweight SigV4 `S3Disk` (no bloated AWS SDK!) | `Bun.file` / `Bun.write` + **`Bun.s3` (`S3Client`)** (native Zig S3/R2/MinIO client!) | `Storage.disk("local" \| "s3" \| "memory")`, presigned URLs, `StorageFake` |
| **Process Runner** | `node:child_process` (`spawn`) | **`Bun.spawn`** (native Zig subprocess with `ReadableStream` piping) | `Processes`, timeouts, streaming, `ProcessFake` |
| **Logging** | Zero-XML structured logger (`LOG_LEVEL`, `LOG_CHANNEL`, `LOG_FORMAT=text\|json`) writing directly to `process.stdout`/`fs` | Same structured logger using `Bun.write(Bun.stdout, ...)` | Automatic `Context.all()` emission, identical JSON log schema to `seroni-logging` |
| **Testing** | **`vitest`** (or `node:test`) + `@seroni/testing` | **`bun test`** (native Zig test runner, ~10× faster startup) + `@seroni/testing` | Same `TestClient`, `AssertableJson`, `RefreshDatabase`, `DatabaseTransactions`, `MutableClock`, and all 11 fakes |
| **Packaging & Deployment** | `seroni build --target=node` (single ESM bundle via `esbuild`/`rolldown` + minimal `package.json` / container) | `seroni build --target=bun` (ESM + bytecode) OR **`seroni build --target=bun-aot`** (`bun build --compile --bytecode --minify` single binary!) | Same CLI UX as Seroni Java's `seroni build --bundle --aot` / `--native --pgo` |

---

## 3. Shared Cross-Language Contracts with Seroni Java

Designing Seroni TypeScript alongside Seroni Java unlocks **genuine wire-level interoperability**:

1. **Identical Post-Quantum & Passport Wire Formats:**
   - A Passport JWS token (`ML-DSA-65` or `Ed25519+ML-DSA-65` hybrid) minted by **Seroni Java** verifies seamlessly in **Seroni TypeScript** via `/.well-known/jwks.json`, and vice versa.
   - `ExportSignatureManifest` (`seroni-export-sig/v1`), `PqEnvelope` (`seroni-pq-envelope/v1`), and `WebhookSignature` headers (`X-Seroni-Timestamp`, `X-Seroni-Signature`, `X-Seroni-Signature-Alg`, `X-Seroni-Key-Id`) are byte-for-byte identical.
2. **Identical UI Kit & 765 Golden Fixtures:**
   - `@seroni/ui` ships the **exact same static assets** (`kit.css`, `datastar.js` 1.0.5, `lucide-sprite.svg`, `fc-code-editor.js`, `fc-diagram.js`, `mermaid.min.js`, `tokens.json`, `en.json`, `af.json`) and implements all 118 components as fast TypeScript template functions (`Kit.badge(...)`, `Kit.appShell(...)`, `Kit.dataTable(...)`) verified against the **exact same 765 golden HTML fixtures and XSS sweep**!
   - `@seroni/ui` also supports **JSX-compiled static HTML templates** (zero Virtual DOM, compiled to string concatenation — like Hono JSX / KitaJS HTML) alongside `UiViews`, `Patches`, `ViewCsp`, `ClientTheme`, and `SeroniDashboard`.
3. **Identical Database & ORM Safety Rules:**
   - Immutable model objects, typed column descriptors, automated **`@Version` / `version()` optimistic locking** (`OptimisticLockException` → HTTP `409 Conflict`, `updateWithRetry`, `ETag`/`If-Match`).
   - **No non-SARGable `whereDate`/`whereYear` helpers** — index-friendly range predicates only.
   - **Compile-time / build-time verified Typed SQL (`defineQueries` + `.sql` files + `seroni sql:check`)** validating `:param` names and DDL table references at typecheck/build time, with `IN (:ids)` expansion and zero-overhead row mappers.
   - **Mandatory `authorize()`** on every `FormRequest` enforced by TypeScript's type system (`interface FormRequest<T> { authorize(req: Request): boolean | Promise<boolean>; schema: Schema<T>; }`).
   - **Sealed Discriminated-Union `Principal`** (`CustomerPrincipal | WorkforcePrincipal | ApplicationPrincipal`) with exhaustive `switch (principal.type)` type checking.
   - **Enterprise OIDC (`@seroni/oidc`)** strictly separate from consumer Socialite (`@seroni/oauth`).

---

## 4. Monorepo & Package Layout (`seroni-ts/`)

Managed with **pnpm workspaces** (compatible with both Node and Bun):

```text
seroni-ts/
├── packages/
│   ├── core/            # @seroni/core — Config, Env, Router, Middleware, Validation, AsyncLocalStorage scope,
│   │                    #   Auth, Sealed Principals, PQ Crypto, Passport, OIDC, Webhooks, TOTP 2FA,
│   │                    #   Cache, Queue, Scheduler, Workflows, Mail, Notifications, Storage, Broadcast,
│   │                    #   OAuth, Feature Flags, OTel Tracing, Lang, Datastar 1.0.5, Inertia v3, Wayfinder, OpenAPI 3.1
│   ├── runtime-node/    # @seroni/runtime-node — Node adapters (uWS/http, postgres.js, mysql2, node:sqlite,
│   │                    #   ioredis, node:crypto PQ / @noble/post-quantum, undici, fs, child_process)
│   ├── runtime-bun/     # @seroni/runtime-bun  — Bun adapters (Bun.serve, Bun.sql, bun:sqlite, Bun.redis,
│   │                    #   Bun.password, Bun.s3, Bun.spawn, Bun.file, embedded AOT asset loader)
│   ├── database/        # @seroni/database — Query builder, Schema builder, Migrations, Models, @Version,
│   │                    #   Relationships, Cursor & offset pagination, Typed SQL, Factories, Seeders,
│   │                    #   DB stores (sessions, passwords, identities, passport, cache, queues, features, workflows)
│   ├── ui/              # @seroni/ui — 118 Datastar + HTML kit components, kit.css, icons, islands,
│   │                    #   ThemeFile/ThemeTokens/ThemeValues, ClientTheme, i18n, UiViews, Patches, SeroniDashboard
│   ├── testing/         # @seroni/testing — TestClient, AssertableJson, RefreshDatabase, DatabaseTransactions,
│   │                    #   DatabaseAssertions, MutableClock, TestConsole, all 11 Fakes
│   └── cli/             # @seroni/cli (`seroni-ts` or unified Go `seroni` CLI with `--lang=ts`!)
│                        #   new (--react|--vue|--svelte|--datastar, --runtime=node|bun), dev, test,
│                        #   build (--target=node|bun|bun-aot), migrate, make:*, wayfinder:generate, openapi:generate
├── examples/
│   └── hello/           # Same posts API as Seroni Java, Laravel Go, Laravel Rust
└── bench/
    └── seroni-ts/       # Same 6-route benchmark (Node, Bun, Bun AOT) directly comparable in bench/!
```

---

## 5. Bun AOT (`bun build --compile`) Specific Design Considerations

To ensure `seroni build --target=bun-aot` works **reliably without runtime file-not-found or dynamic-import pitfalls**:

1. **Zero dynamic `import()` of user routes/migrations/jobs:** Just like Seroni Java lists migrations explicitly in `Migrations.ALL` (no classpath scanning!), Seroni TS uses explicit registries (`migrations`, `jobs`, `routes`). Everything is statically reachable by Bun's bundler.
2. **Embedded Static Assets (`seroni-ui` + `public/`):**
   - On Node/Bun dev, `UiAssets` reads from disk/package directory.
   - On Bun AOT, `seroni build --target=bun-aot` generates a tiny virtual asset manifest importing every file in `seroni-ui/` and `public/` with `import asset from "..." with { type: "file" }`, so the compiled binary is **100% self-contained** — copy one file to a minimal `distroless` or Debian container and run.
3. **Pure-JS PQ Crypto in Bun AOT:**
   - `@noble/post-quantum` (audited, zero native `.node` addons) guarantees `ML-DSA-44/65/87`, `Ed25519+ML-DSA-65`, and `ML-KEM-768/1024` work identically inside cross-compiled Linux/macOS Bun AOT binaries without depending on host OpenSSL versions.
4. **Bytecode Caching (`--bytecode`):**
   - Enabled by default on `bun-aot`, cutting cold startup time to ~15–25 ms and keeping idle RSS near ~25–35 MB.
5. **Single-Command Cross-Compilation:**
   - `seroni build --target=bun-aot --os=linux --arch=amd64` wraps `bun build --compile --target=bun-linux-x64-modern` so macOS developers build Linux production binaries with zero Docker required!

---

## 6. Phased Delivery Plan

| Phase | Scope | Exit Gate |
|---|---|---|
| **T1 — Runtime Abstraction & HTTP Core** | Monorepo setup (`pnpm` + `tsconfig` strict), `AsyncLocalStorage` `Current`/services, `Router`, middleware, `Request`/`Response`, `ByteRanges`, `HandleCors`, `TrustProxies`, `TrustHosts`, `SecurityHeaders`, `HealthCheck`, `MaintenanceMode`, `runtime-node` & `runtime-bun` HTTP/WS adapters, `TestClient` | Identical HTTP & SSE test suite passes on **both** Node.js AND Bun + Bun AOT smoke binary |
| **T2 — Database, Models, `@Version` & Typed SQL** | `SqlExecutor` SPI (`postgres.js`/`mysql2`/`node:sqlite` on Node; `Bun.sql`/`bun:sqlite` on Bun), Query & Schema builders, Migrations, Models + relationships + pagination, automated `@Version` optimistic locking (`409` + `ETag`/`If-Match`), Typed SQL (`defineQueries` + `sql:check`), Factories & Seeders | Full database suite passes on SQLite, live PostgreSQL 18, and live MySQL 8.4 on both Node & Bun |
| **T3 — Auth, Sealed Principals, PQ Passport, OIDC, Webhooks & 2FA** | Encryption, Hashing (`Bun.password` vs Node), Sessions, CSRF, Sealed `Principal`s, `ApplicationIdentityService` + DB store, PQ Passport (`ML-DSA`/`Hybrid` + `DatabasePassportStore`), `ExportSigner`, `PqEnvelope`, Enterprise OIDC (`Entra`/`Generic` + `OidcFake`), `WebhookSigner`, `Totp`/`RequireTwoFactor` | Cross-language interop test: tokens, signed exports, & webhooks signed by **Seroni Java** verify in **Seroni TS** and vice versa! |
| **T4 — Async, Cache, Redis, Mail, Storage & Observability** | `Cache` + locks + semaphores (`ioredis` vs `Bun.redis`), `Queue` (chains/batches/SQS/Redis/DB), `Schedule`, `Workflows`, `Events` (`AfterCommit`), `Mail`, `Notify`, `Storage` (`Bun.s3` vs SigV4), `Broadcast` (Reverb/Pusher v7 WS), `Feature`, `OAuth`, `Lang`, `Context`, OTel `Tracer`, `Processes` | Full parity tests pass on Node & Bun (including ephemeral `redis-server`) |
| **T5 — `@seroni/ui` (118 Components + Datastar 1.0.5) & Inertia v3** | Port all 118 kit components + `UiAssets` + `UiViews` + `Patches` + `ViewCsp` + `ClientTheme` + `SeroniDashboard` + Inertia v3 + Wayfinder + OpenAPI 3.1.0 | **100% of all 765 golden HTML fixtures & full XSS sweep pass** on both Node and Bun! |
| **T6 — CLI (`seroni build --target=node\|bun\|bun-aot`) & Cross-Framework Benchmark** | Unified scaffolding (`--react`/`--vue`/`--svelte`/`--datastar`), `seroni build` for Node, Bun, and Bun AOT single binary, plus `bench/apps/seroni-ts` measured head-to-head against Seroni Java, Laravel Go, Laravel Rust, and Laravel PHP | Single-file Bun AOT binary boots & passes all 6 benchmark routes on 4-CPU Linux container |

---

## 7. Finalized Architecture Decisions (13 December 2026)

1. **Monorepo + automated split:** Both languages live in one monorepo (`java/` + `typescript/` + `shared/` + `cli/` + `bench/`), sharing `ui-kit/` (assets + 765 golden fixtures) and `conformance/` (cross-language PQ/theme/i18n vectors), with `splitsh-lite` splitting `java/` → `seroni-java`, `typescript/` → `seroni-ts`, and `cli/` → `seroni-cli` on GitHub push/tag. (`typescript/` is built alongside the existing Java root first; the `git mv` into `java/` happens in one clean commit when the outer repo folder moves to `~/Developer/seroni`.)
2. **One unified Go `seroni` CLI:** Single zero-dependency binary supporting both Java (`seroni new myapp`) and TypeScript (`seroni new myapp --ts [--runtime=bun|node]`), auto-detecting Java vs TypeScript projects for `dev`/`test`/`build`/`migrate`/`make:*`.
3. **Runtime HTTP engines:** **`uWebSockets.js` is the standard default for Node.js** (`@seroni/runtime-node`), with automatic fallback to `node:http` (logged with a structured warning, or opt-in via `HTTP_ENGINE=node`) if a host lacks a prebuilt uWS binary; **`Bun.serve()` is the standard default for Bun and Bun AOT** (`@seroni/runtime-bun`). `@seroni/runtime` switches between them via zero-overhead `package.json` conditional `"exports"`.
