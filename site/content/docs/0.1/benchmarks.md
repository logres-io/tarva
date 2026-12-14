---
title: Cross-Framework Benchmarks
lead: Apples-to-apples throughput, p99 latency, memory footprint, startup time, and context switches against Laravel Go, Laravel Rust, and Laravel PHP.
---

## The Benchmark App

Every framework runs the exact same 6-endpoint PostgreSQL 18 posts API (`bench/db/schema.sql`, 16-connection pool, verified by `bench/harness/check.go` before measuring):
- `GET /api/text` — plain text
- `GET /api/json` — small JSON object
- `GET /api/echo/{name}/{number}` — constrained route parameters
- `GET /api/posts/{id}` — single-row PostgreSQL read
- `GET /api/posts?page=2` — paginated 15-row PostgreSQL query with eager `user` + `comments_count`
- `POST /api/posts/{id}/comments` — validated write + post timestamp update inside a PostgreSQL transaction

## Seroni Java 27 vs Laravel Rust, Go & PHP (4 Fixed CPUs, Linux Containers)

| Variant | Plain Text | Single-Row PG Read | Paginated 15-Row PG | Idle RAM | Peak RAM |
|---|---:|---:|---:|---:|---:|
| **Seroni Java (Native PGO)** | ~360k req/s | **121,500 req/s** | ~23,000 req/s | **7 MB** | **29 MB** |
| **Seroni Java (Lean JVM + AOT)** | ~333k req/s | **108,500 req/s** | **22,700 req/s** | 63 MB | 113 MB |
| **Seroni Java (Vert.x SQL + AOT)** | ~333k req/s | 106,700 req/s | 20,200 req/s | 63 MB | 115 MB |
| Laravel Rust | ~390k req/s | ~95,000 req/s | ~23,000 req/s | ~8 MB | ~30 MB |
| Laravel Go | ~160k req/s | ~60,000 req/s | ~18,000 req/s | ~12 MB | ~35 MB |
| Laravel PHP (Octane) | ~45k req/s | ~17,000 req/s | ~5,500 req/s | ~45 MB | ~90 MB |

## Seroni TypeScript Runtimes (Single-Core Preview, PostgreSQL 18)

Measured with the same `bench/harness/bench-harness` (1 event loop / ~1.0 core, 0 errors):

| Variant | Startup | Idle Footprint | Peak Footprint | Plain Text | Single-Row PG | Paginated 15-Row PG | Transactional Write |
|---|---:|---:|---:|---:|---:|---:|---:|
| **`seroni-ts-node`** (`uWebSockets.js` + `postgres.js`) | 72 ms | 27 MB | 150 MB | **105,880/s** | 19,236/s | 5,464/s | 2,391/s |
| **`seroni-ts-bun`** (`Bun.serve` + `Bun.SQL`) | 43 ms | 9 MB | 31 MB | 102,095/s | **41,180/s** | 9,309/s | **5,572/s** |
| **`seroni-ts-bun-aot`** (`--compile --bytecode`) | **18 ms** | **8 MB** | **30 MB** | 104,019/s | 40,339/s | **9,580/s** | 4,885/s |

:::tip Running the Benchmarks Yourself
See `bench/README.md` for both the macOS runner and the 4-CPU pinned Linux Docker harness (`bench/docker/`).
:::
