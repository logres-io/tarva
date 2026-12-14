---
title: Cross-Framework Benchmarks
lead: Interactive throughput, efficiency, memory footprint, and startup comparisons of Seroni Java (JVM & Native Image) and Seroni TypeScript against Laravel Rust, Laravel Go, and Laravel PHP.
---

## Methodology & Hardware

Every framework runs the identical 6-endpoint PostgreSQL 18 posts API (`bench/db/schema.sql`, 16-connection pool, contract-verified by `bench/harness/check.go` before timing):
- **Host:** Apple M4 Pro (14 cores, 48 GB), Linux containers (OrbStack) with apps pinned to **CPUs 0–3**, `wrk -t4 -c64 -d15s --latency` pinned to **CPUs 4–7**, and **PostgreSQL 18.6** pinned to **CPUs 8–12**.
- **Rounds:** Median of 3 fresh start–measure–stop rounds per variant after a 5-second cold run (*First 5s Cold*) and 20-second warm-up. Every reported run had **0 errors**.

## Interactive Throughput Explorer (All 6 Endpoints)

Switch endpoints below, compare **Warm 15s** vs **First 5s Cold** throughput, or filter down to **Seroni JVM vs Native** to inspect the trade-offs between Default JVM, Lean JVM + AOT, Vert.x SQL, Native Image, and Native Image with PGO:

:::chart throughput post

## Speed vs Peak Memory Efficiency Frontier

The scatter plot below charts peak physical memory under load (log scale, X-axis) against throughput (Y-axis). **Top-left is ideal** — high throughput in minimal RAM:

:::chart scatter

## Memory Footprint (Idle vs Peak Under Load)

Seroni Java Native & Native PGO run in **7 MB idle / 30 MB peak** — matching Go and Rust while delivering higher database throughput. Seroni Lean JVM + JDK 27 AOT runs in **64 MB idle / 116–131 MB peak** (a 4.5× reduction over untuned Default JVM and 4× lower peak than Laravel PHP Octane):

:::chart memory

## Cold Start-Up Latency (Time to First HTTP 200)

:::chart startup

## Complete Linux 4-CPU Summary Table

| Variant | Startup | Idle / Peak RAM | `GET /api/json` | `GET /api/posts/{id}` | `GET /api/posts?page=N` | `POST comments` |
|---|---:|---:|---:|---:|---:|---:|
| **Seroni Java (Default JVM)** | 426 ms | 136 / 598 MB | **486,375/s** | **158,142/s** | **27,684/s** | **6,756/s** |
| **Seroni Java (Native PGO)** | 41 ms | **7 / 30 MB** | 351,399/s | **135,412/s** | 22,123/s | **6,318/s** |
| **Seroni Java (Lean JVM + AOT)** | 171 ms | 64 / 131 MB | 394,647/s | 128,133/s | **25,850/s** | 4,223/s |
| **Seroni Java (Vert.x SQL + AOT)** | 155 ms | 64 / 116 MB | 405,611/s | 97,763/s | 21,789/s | 5,983/s |
| **Seroni Java (Native)** | **40 ms** | **7 / 30 MB** | 263,187/s | 121,496/s | 20,600/s | 3,530/s |
| Laravel Rust | 40 ms | 16 / 31 MB | 384,641/s | 96,967/s | 22,761/s | 5,271/s |
| Laravel Go | 43 ms | 3 / 31 MB | 100,698/s | 64,939/s | 9,852/s | 4,984/s |
| Laravel PHP (Octane Swoole) | 379 ms | 405 / 512 MB | 8,654/s | 5,295/s | 1,618/s | 2,199/s |

## Seroni TypeScript Runtimes (Single-Core Preview)

Measured on the same 6-endpoint PostgreSQL 18 API with 1 event loop (~1.0 core) to compare `@seroni/runtime-bun` (`Bun.serve` + `Bun.SQL`), Bun AOT (`bun build --compile --bytecode`), and `@seroni/runtime-node` (`uWebSockets.js` + `postgres.js`):

:::chart ts

:::tip Running the Benchmarks Yourself
See `bench/README.md` in the repository for the exact commands to reproduce both the 4-CPU Linux container run (`bench/docker/`) and the macOS host run.
:::
