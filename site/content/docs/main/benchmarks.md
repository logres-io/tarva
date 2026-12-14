---
title: Cross-Framework Benchmarks
lead: Interactive throughput, efficiency, memory footprint, and startup comparisons of Seroni Java (Default JVM & Native PGO) and Seroni TypeScript (Bun, Bun AOT & Node uWebSockets.js) against Laravel Rust, Laravel Go, and Laravel PHP.
---

## Methodology & Hardware

Every framework runs the identical 6-endpoint PostgreSQL 18 posts API (`bench/db/schema.sql`, 16-connection pool, contract-verified by `bench/harness/check.go` before timing):
- **4-CPU Linux Containers (Seroni Java, Laravel Rust, Go, PHP):** Apple M4 Pro (14 cores, 48 GB), apps pinned to **CPUs 0–3**, `wrk -t4 -c64 -d15s --latency` pinned to **CPUs 4–7**, and **PostgreSQL 18.6** pinned to **CPUs 8–12** (median of 3 rounds after 5s cold + 20s warm-up).
- **Single-Core Preview (Seroni TypeScript `*`):** Measured on the same PostgreSQL 18.6 database and harness using a single JS event loop (~1.0 core) across `Bun.serve + Bun.SQL`, `Bun AOT` (`--compile --bytecode`), and `Node 26 uWebSockets.js + postgres.js`. Every reported run had **0 errors**.

:::tip AOT Cache on Default JVM
Adding a JDK 27 AOT cache (`seroni build --bundle --aot`) to Default JVM keeps the same G1GC peak throughput while cutting cold start-up from `426 ms` down to `~160 ms`.
:::

## Interactive Throughput Explorer (All 8 Variants · All 6 Endpoints)

Switch endpoints, toggle **Warm** vs **Cold Start**, or filter by **All (8)**, **Seroni Only (5)**, or **4-CPU Linux Only**:

:::chart throughput post

## Speed vs Peak Memory Efficiency Frontier

Peak physical memory under load (log scale, X-axis) vs throughput (Y-axis). **Top-left is ideal** — high throughput in minimal RAM:

:::chart scatter

## Memory Footprint (Idle vs Peak Under Load)

:::chart memory

## Cold Start-Up Latency (Time to First HTTP 200)

:::chart startup

## Complete Summary Table

| Variant | CPUs | Startup | Idle / Peak RAM | `GET /api/json` | `GET /api/posts/{id}` | `GET /api/posts?page=N` | `POST comments` |
|---|---:|---:|---:|---:|---:|---:|---:|
| **Seroni Java (Default JVM)** | 4 | 426 ms | 136 / 598 MB | **486,375/s** | **158,142/s** | **27,684/s** | **6,756/s** |
| **Seroni Java (Native PGO)** | 4 | 41 ms | **7 / 30 MB** | 351,399/s | **135,412/s** | 22,123/s | **6,318/s** |
| **Seroni TS (Bun.serve + Bun.SQL)** | 1* | 43 ms | 9 / 31 MB | 105,606/s | 41,180/s | 9,309/s | 5,572/s |
| **Seroni TS (Bun AOT Binary)** | 1* | **18 ms** | **8 / 30 MB** | 98,808/s | 40,339/s | 9,580/s | 4,885/s |
| **Seroni TS (Node uWebSockets.js)** | 1* | 72 ms | 27 / 150 MB | 99,985/s | 19,236/s | 5,464/s | 2,391/s |
| Laravel Rust | 4 | 40 ms | 16 / 31 MB | 384,641/s | 96,967/s | 22,761/s | 5,271/s |
| Laravel Go | 4 | 43 ms | 3 / 31 MB | 100,698/s | 64,939/s | 9,852/s | 4,984/s |
| Laravel PHP (Octane Swoole) | 4 | 379 ms | 405 / 512 MB | 8,654/s | 5,295/s | 1,618/s | 2,199/s |

`*` Seroni TypeScript entries were measured in single-process mode (~1.0 CPU core). Multi-worker clustering (`HTTP_WORKERS=4`) is planned for the next 4-CPU Linux container run.
