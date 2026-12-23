---
title: Design & Parity
lead: Where Tarva matches Laravel PHP, Laravel Go, and Laravel Rust — and where it deliberately improves on them.
---

## Philosophy

Tarva faithfully mirrors **Laravel Go's directory structure**, **Laravel Rust's compile-time guarantees**, and **Laravel PHP's HTTP/JSON/validation semantics**. Every route, status code, pagination envelope, and `422` validation payload matches Laravel conventions.

## Stack Parity Status

- **Tarva Java 27 (`java/`):** **100% complete** across Core, Database (including declarative `@MorphOne`/`@MorphMany`/`@MorphToMany`/`@HasOneThrough`/`@HasManyThrough`), Security, Async, Reverb WebSockets, Inertia v3, Datastar 1.0.5 + 118-component `tarva-ui` kit, Shared-Store Maintenance Mode (`down`/`up`), and Console CLI.
- **Tarva TypeScript (`typescript/` — Bun & Node.js):** Feature-complete across `@tarva/core`, `@tarva/security`, `@tarva/database`, `@tarva/async`, `@tarva/ui` (full Inertia v3, `Head`, `Vite`), `@tarva/runtime-bun` & `@tarva/runtime-node` (zero-dep Reverb/Pusher v7 WebSockets), `@tarva/console` (18 operational CLI commands + `TestConsole`), and `@tarva/testing` (**348 passing tests** on both Bun and Node.js). Only remaining minor items are the additional ~89 `@tarva/ui` kit components and TypeScript `make:*` code generators.
- **Tarva Blood (`blood/`):** An experimental preview on a pre-alpha language, covering the core of the framework. See [Tarva Blood](/docs/blood).

## Deliberate Improvements Over Laravel

| Area | Laravel Default | Tarva Improvement |
|---|---|---|
| Dependency Injection | Runtime reflection container | `ScopedValue` (Java) / `AsyncLocalStorage` (TS) `ServiceKey<T>` — zero reflection |
| Optimistic Locking | Manual `WHERE version = ?` | Built-in `@Version` / `versionColumn`, automatic HTTP `409 Conflict`, `updateWithRetry`, `ETag`/`If-Match` (`412`) |
| Typed SQL | Raw string queries | `@SqlQueries` (compile-time verified) & `defineQueries` (`:param` + `IN (:ids)` expansion) |
| Non-SARGable Dates | `whereDate()` / `whereYear()` | Intentionally omitted so queries never silently bypass B-tree indexes |
| Form Request Auth | `authorize()` optional | Mandatory `authorize()` enforced by the compiler on every FormRequest |
| Migrations | `up()` + `down()` | Forward-only transactional migrations (safe for zero-downtime deploys) |
| Principals & Auth | Single `users` table | Sealed B2C `Customer`, B2B `Workforce` (Entra OIDC), and M2M `Application` identities |
| Cryptography | Classical RSA/Ed25519 | Native Post-Quantum `ML-DSA`, `Ed25519+ML-DSA-65` hybrid, and `ML-KEM` envelopes |
| UI Stack | Inertia + Blade | First-class Inertia v3 **and** zero-Node Datastar 1.0.5 + 118-component `tarva-ui` kit |

:::note Independent Project Notice
Tarva is an independent open-source framework licensed under Apache 2.0 and is not affiliated with, sponsored by, or endorsed by Laravel Holdings Inc. References to Laravel are solely for factual feature comparison and benchmarking.
:::

:::tip Index-Friendly Queries
Because Tarva omits `whereDate()` and `whereYear()`, always filter date columns with explicit SARGable ranges: `.where("created_at", ">=", start).where("created_at", "<", end)`.
:::
