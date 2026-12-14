---
title: Release Notes
lead: Highlights from Seroni 0.1 — full Laravel parity across Java 27 and TypeScript (Node.js uWebSockets.js, Bun, and Bun AOT).
---

## Versioning Policy

Seroni follows semantic versioning (`MAJOR.MINOR.PATCH`). Documentation is versioned by minor release (`0.1`, `0.2`, `1.0`) alongside the `main` development snapshot. Use the version selector in the sidebar to switch versions while staying on the same documentation page.

## Seroni 0.1 Highlights

### Java 27 Runtime
- **One virtual thread per request** on Vert.x 5 with `ScopedValue` service binding (zero DI reflection, zero `ThreadLocal`).
- **Compile-time code generation** via `seroni-processor` (`@Model` metadata, `@Input` FormRequests, `@SqlQueries` typed SQL, and GraalVM `reflect-config.json`).
- **Two SQL backends:** Seroni's own virtual-thread JDBC connection pool and non-blocking Vert.x 5 SQL (`seroni-database-vertx`), verified against SQLite, PostgreSQL 18, and MySQL 8.4.
- **Full `seroni-ui` Datastar 1.0.5 Kit:** 118 precompiled JTE components, `kit.css`, Lucide icon sprite, design tokens, i18n, and built-in `SeroniDashboard`.
- **Lean production packaging:** `seroni build --bundle --aot` (54 MB `jlink` runtime + JDK 27 AOT cache) and `seroni build --native --pgo` (7 MB idle GraalVM native image).

### TypeScript Dual-Target Runtime
- **Write once against `@seroni/*`:** zero-overhead conditional `package.json` `"exports"` select the best native engine per runtime.
- **Node.js default:** `uWebSockets.js` `v20.72` (with automatic `node:http` fallback) + `node:sqlite`, `postgres.js`, and `mysql2`.
- **Bun & Bun AOT default:** native Zig `Bun.serve()`, `bun:sqlite`, and `Bun.SQL` — compiling to an 18 ms startup single executable with `seroni build --target=bun-aot`.

### Security Beyond Standard Laravel
- **Post-Quantum Cryptography:** FIPS 204 `ML-DSA-44`/`65`/`87`, `Ed25519+ML-DSA-65` hybrid signatures, FIPS 203 `ML-KEM-768`/`1024` envelopes, and wire-compatible detached signed exports (`seroni-signed-export/v1`).
- **Sealed Principal Model:** strict separation of B2C `Customer`, B2B `Workforce`, and first-class M2M `Application` identities with dual-secret zero-downtime rotation.
- **Seroni Passport & Enterprise OIDC:** post-quantum OAuth 2.0 + PKCE S256 + rotating refresh tokens with reuse detection, plus first-class Microsoft Entra ID single/multi-tenant OIDC.
