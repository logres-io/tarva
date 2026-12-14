# Seroni

**Cohesive, batteries-included full-stack framework for Java 27 and TypeScript (Node.js `uWebSockets.js`, Bun & Bun AOT)** — unified under a single native Go CLI.

[![Website](https://img.shields.io/badge/Website-seroni.logres.io-2563EB?style=flat-square)](https://seroni.logres.io)
[![Documentation](https://img.shields.io/badge/Docs-v0.1-4F46E5?style=flat-square)](https://seroni.logres.io/docs/0.1/installation/)
[![Benchmarks](https://img.shields.io/badge/Benchmarks-1%2F2%2F4%20CPUs-10B981?style=flat-square)](https://seroni.logres.io/docs/0.1/benchmarks/)
[![CLI Releases](https://img.shields.io/github/v/release/logres-io/seroni?style=flat-square&label=seroni%20cli)](https://github.com/logres-io/seroni/releases/latest)
[![License](https://img.shields.io/badge/License-Apache%202.0-64748B?style=flat-square)](https://seroni.logres.io)

- **Website & Documentation:** [https://seroni.logres.io](https://seroni.logres.io)
- **Interactive 1/2/4-CPU Linux Benchmarks:** [https://seroni.logres.io/docs/0.1/benchmarks/](https://seroni.logres.io/docs/0.1/benchmarks/)
- **CLI Downloads & Releases:** [https://github.com/logres-io/seroni/releases/latest](https://github.com/logres-io/seroni/releases/latest)
- **Ecosystem:** Part of the [Logres](https://logres.io) family (looking for thin & explicit? See [Tarva](https://tarva.logres.io))

---

## Install the Seroni CLI

Install the unified `seroni` CLI (auto-detects and manages both **Java 27** and **TypeScript** projects):

**macOS & Linux:**

```sh
curl -fsSL https://seroni.logres.io/install.sh | sh
```

**Windows (PowerShell):**

```powershell
irm https://seroni.logres.io/install.ps1 | iex
```

**Direct prebuilt downloads** (SHA-256 verified):

| Platform | Architecture | Binary |
|---|---|---|
| **macOS** | Apple Silicon (`arm64`) | [seroni_darwin_arm64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_darwin_arm64.tar.gz) |
| **macOS** | Intel (`amd64`) | [seroni_darwin_amd64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_darwin_amd64.tar.gz) |
| **Linux** | x86_64 (`amd64`) | [seroni_linux_amd64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_linux_amd64.tar.gz) |
| **Linux** | ARM64 (`arm64`) | [seroni_linux_arm64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_linux_arm64.tar.gz) |
| **Windows** | x86_64 (`amd64`) | [seroni_windows_amd64.zip](https://github.com/logres-io/seroni/releases/latest/download/seroni_windows_amd64.zip) |
| **Checksums** | SHA-256 | [checksums.txt](https://github.com/logres-io/seroni/releases/latest/download/checksums.txt) |

---

## Quick Start

```sh
# Java 27 — zero-Node Datastar 1.0.5 + 118-component Seroni UI Kit
seroni new portal --datastar

# Java 27 — Inertia v3 + React / Vue 3 / Svelte 5 + Tailwind
seroni new shop --frontend=react --auth

# TypeScript — Bun / Bun AOT (or --runtime=node for Node uWebSockets.js)
seroni new edge-api --ts --runtime=bun

cd portal
seroni dev                      # watch-mode server (auto-detects Java vs TypeScript)
seroni test                     # JUnit 6 (Java) or bun test / node --test (TypeScript)
seroni build --bundle --aot     # Java: self-contained jlink + JDK 27 AOT bundle
seroni build --target=bun-aot   # TypeScript: standalone Bun AOT binary
```

Read the full getting-started guide at [seroni.logres.io/docs/0.1/installation](https://seroni.logres.io/docs/0.1/installation/).

---

## Measured Linux Container Benchmarks (`1 / 2 / 4 CPUs`)

The exact same 6-endpoint PostgreSQL 18 posts API measured in pinned Linux containers (0 errors across every route; full interactive charts and methodology at [seroni.logres.io/docs/0.1/benchmarks](https://seroni.logres.io/docs/0.1/benchmarks/)):

| Variant | Plain JSON (`1c / 2c / 4c`) | 1-Row PG (`1c / 2c / 4c`) | 15-Row PG (`1c / 2c / 4c`) | Idle / Peak RAM (4c) | Startup (4c) |
| --- | ---: | ---: | ---: | ---: | ---: |
| **Seroni Java (Default JVM)** | 227k / 241k / **354k** | 61.9k / 100.9k / **110.9k** | 13.9k / **23.5k** / 23.0k | 132 / 509 MB | 460 ms |
| **Seroni Java (Native PGO)** | 170k / 177k / **258k** | 51.7k / 84.1k / **115.6k** | 9.8k / 17.5k / **23.8k** | 7 / 24 MB | 51 ms |
| **Seroni TS (Bun)** | 158k / 162k / **165k** | 49.6k / 54.2k / **54.6k** | 9.7k / 10.2k / **10.4k** | 8 / 34 MB | 58 ms |
| **Seroni TS (Bun AOT)** | 154k / 160k / **166k** | **54.8k** / 52.0k / 52.6k | 9.6k / 9.6k / **10.0k** | 8 / 32 MB | 59 ms |
| **Seroni TS (Node `uWS`)** | 153k / 153k / **164k** | 23.2k / 25.2k / **25.6k** | 5.3k / 6.0k / **6.2k** | 18 / 217 MB | 78 ms |
| **Laravel Rust** | 164k / 231k / **256k** | 47.4k / 60.7k / **66.5k** | 12.0k / 16.4k / **19.1k** | 16 / 26 MB | 34 ms |
| **Laravel Go** | 62k / 102k / **122k** | 31.3k / 43.1k / **46.2k** | 6.1k / 8.8k / **10.0k** | 4 / 24 MB | 35 ms |
| **Laravel PHP (Octane)** | 2.1k / 4.0k / **5.8k** | 1.3k / 2.4k / **4.7k** | 0.4k / 0.8k / **1.5k** | 412 / 517 MB | 561 ms |

---

## Highlights

- **Zero DI Reflection Containers:** Java 27 `ScopedValue` + virtual threads and TypeScript `AsyncLocalStorage` bind services cleanly per request with zero classpath scanning or decorator metadata.
- **Data Access & Safety:** SARGable query builder, forward-only migrations, immutable `@Model` / `defineModel` with automated `@Version` optimistic locking (HTTP `409`/`412` + `ETag`), and compile-time checked `@SqlQueries` / `defineQueries` Typed SQL.
- **Post-Quantum & Enterprise Security:** FIPS 204 `ML-DSA` & FIPS 203 `ML-KEM` + hybrid signatures (`ExportSigner`, `WebhookSigner`, `PassportServer`), sealed B2C/B2B/M2M `Principal`s, dual-secret `ApplicationIdentityService`, Enterprise Entra OIDC, and RFC 6238 TOTP 2FA.
- **Dual First-Class UIs:** Full Inertia v3 (React, Vue 3, Svelte 5) **and** zero-Node Datastar 1.0.5 + the bundled 118-component `seroni-ui` kit and live `/_seroni` `SeroniDashboard`.
- **Batteries Included:** Queues, cron scheduler with overlap locks, durable workflows, cache + atomic locks + distributed semaphores, Redis, broadcasting (Pusher/Reverb v7), mail, notifications, S3/local storage, OpenTelemetry tracing, Wayfinder, and OpenAPI 3.1.0.

---

## Repository Layout

| Directory | Contents |
|---|---|
| [`java/`](java/) | Seroni Java 27 multi-module Gradle build (`seroni-bom`, `seroni-core`, `seroni-http-vertx`, `seroni-database`, `seroni-database-vertx`, `seroni-redis`, `seroni-processor`, `seroni-views`, `seroni-ui`, `seroni-console`, `seroni-logging`, `seroni-testing`, `examples/hello`) — 1,391 passing tests |
| [`typescript/`](typescript/) | Seroni TypeScript pnpm workspace (`@seroni/core`, `@seroni/database`, `@seroni/security`, `@seroni/async`, `@seroni/ui`, `@seroni/runtime`, `@seroni/runtime-node`, `@seroni/runtime-bun`, `@seroni/testing`) — Node `uWebSockets.js` + Bun + Bun AOT |
| [`cli/`](cli/) | Unified zero-dependency Go `seroni` CLI (22 passing tests) |
| [`site/`](site/) | Website & versioned documentation site deployed to [seroni.logres.io](https://seroni.logres.io) |
| [`bench/`](bench/) | Reproducible pinned Linux container benchmark harness (`1 / 2 / 4 CPUs`) & raw results |
| [`docs/`](docs/) | Architectural design contracts, [parity matrix](docs/parity.md), [divergences & improvements](docs/divergences-and-improvements.md), and performance notes |

---

## Building from Source

```sh
# Java 27 suite
cd java && mise exec -- ./gradlew test

# TypeScript suite (Node + Bun)
cd typescript && pnpm install && pnpm run typecheck && pnpm run test:node && pnpm run test:bun

# Go CLI
cd cli && go test -count=1 ./... && go build -o seroni ./cmd/seroni

# Website & versioned documentation
cd site && bun run build
```

---

*Seroni is an independent open-source project under Apache 2.0 and is not affiliated with, sponsored by, or endorsed by Laravel Holdings Inc.*
