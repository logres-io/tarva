---
title: Cross-Framework Benchmarks
lead: Apples-to-apples bare-metal Linux NVMe container benchmarks across 1, 2, and 4 CPUs on Google Axion ARM64 (default) and Intel Xeon Sapphire Rapids x86_64, comparing Tarva Java (Default JVM & Native PGO) and Tarva TypeScript (Bun AOT & Node uWebSockets.js with multi-core SO_REUSEPORT) against Laravel Rust and Laravel Go.
---

## Methodology & Hardware

Every variant ran inside an isolated **Linux container** against the identical 6-endpoint PostgreSQL 18.7 posts API (`bench/db/schema.sql`, total pool budget `16`, contract-verified before timing) on two dedicated GCP Local NVMe hosts, on 23 December 2026:
- **ARM64 (Default):** Google Cloud `c4a-standard-16-lssd` (**Google Axion ARMv9 Neoverse V2**, 16 physical cores, 64 GB RAM, Local NVMe SSD, Ubuntu 24.04 ARM64).
- **x86_64 (Toggle):** Google Cloud `c3-standard-22-lssd` (**Intel Xeon Platinum 8481C Sapphire Rapids**, 22 vCPUs, 88 GB RAM, Local NVMe SSD, Ubuntu 24.04 x86_64).
- **CPU Pinning:** App container pinned strictly to **4 CPUs (`0–3`)**, **2 CPUs (`0–1`)**, or **1 CPU (`0`)**; `wrk -t4 -c64 -d8s --latency` (after a `10s` warm-up) pinned to **CPUs `4–7`**; **PostgreSQL 18.7** (`synchronous_commit=on`, WAL & data directly on Local NVMe SSD) pinned to **CPUs `8–12`**; `/proc` probe on **CPU `13`**.
- **Runtime Configuration:** Both TypeScript stacks run with `HTTP_WORKERS=auto` (1 inline worker on 1 CPU, 2 or 4 Linux `SO_REUSEPORT` workers with automatic DB pool splitting on 2 and 4 CPUs). Both Go stacks run with `GOGC=400, GOMEMLIMIT=256MiB`. Both Java JVM stacks use default `min(cores, 4)` Vert.x event loops with no JVM tuning flags.
- **Zero Errors:** Every reported measurement had **0 non-2xx responses and 0 socket errors**.

:::note Comparing Against Seroni (Optional Toggle) & Caveats
Click **"+ Compare Seroni"** on any chart below to overlay Logres's **Seroni** application framework (**Seroni Java JVM**, **Seroni Java Native PGO**, **Seroni Go**, **Seroni Rust**, **Seroni TS Bun AOT**, and **Seroni TS Node**) measured on the same harness and hardware. Keep two caveats in mind when comparing numbers directly:
- **Observability defaults differ:** Tarva and Laravel run with zero-overhead default middleware (no per-request correlation IDs, tracing spans, or Prometheus histograms). Seroni runs with its production middleware stack active by default — correlation IDs, W3C `traceparent`, Prometheus HTTP/DB/pool metrics, health/drain guards, and JDBC/pgx statement instrumentation (only access log output lowered to `WARN`).
- **Seroni TypeScript changed between runs:** it is built from newer source than in the 15 December run, and is slower on several routes, by up to 58% on 1-row reads with Bun. On Bun, the cause was a change of PostgreSQL driver on 17 December, from `Bun.SQL` to `postgres.js`. On Node.js, it was a rewrite of the HTTP server on the same day. Seroni has since gone back to `Bun.SQL`; these figures are from before that.
- **Write-route WAL ceiling:** On `POST /api/posts/{id}/comments` with PostgreSQL WAL on Local NVMe SSD (`synchronous_commit=on`), the fastest runtimes converge around **14.5k–15.3k ACID tx/s** on 4-CPU ARM64 Axion (and **13.0k–14.0k ACID tx/s** on x86_64 Xeon).
:::

## Interactive Throughput Explorer (Switch ARM64 · x86_64 and 4 · 2 · 1 CPUs)

Changing the architecture or CPU tier on any chart synchronizes all charts and the summary table below:

:::chart throughput post

## Multi-Core Scaling (1 CPU → 2 CPUs → 4 CPUs)

- **On ARM64 Axion (default):** **Tarva Java JVM** leads every Tarva and Laravel runtime across all workloads (`88.1k req/s` 1-row PG read, `16.0k` paginated, `15.3k` ACID write tx, `246.2k` plain text) while cutting peak RAM **2.4×** compared to x86_64 (`398 MB` vs `941 MB`). **Tarva TS (Bun AOT)** is close behind on HTTP and 1-row reads (`235.5k` text, `83.9k` 1-row read). **Tarva Native PGO** reaches `81.6k` 1-row reads, `14.5k` write tx and `216.6k` text in **`7 MB` idle / `37 MB` peak RAM** and `56 ms` startup.
- **On x86_64 Sapphire Rapids:** With `HTTP_WORKERS=auto` (container-aware `SO_REUSEPORT` workers + automatic DB pool splitting), **Tarva TS (Bun AOT)** scales **3.93×** on HTTP (`91.1k` → `358.0k req/s` text) and **3.60×** on 1-row PG reads (`29.3k` → `105.4k req/s`), leading every Tarva and Laravel runtime on pure HTTP and 1-row reads (`166 MB` peak RAM on 4 CPUs, `6 MB` idle / `44 MB` peak inline on 1 CPU).

:::chart scaling

## Speed vs Peak Memory Efficiency Frontier

Peak physical memory under load (log scale, X-axis) vs throughput (Y-axis). **Top-left is ideal** — high throughput in minimal RAM:

:::chart scatter

## Memory Footprint (Idle vs Peak Under Load)

:::chart memory

## Cold Start-Up Latency (Time to First HTTP 200)

:::chart startup

## Complete Verified Summary Table

:::chart table

:::note Reproducing These Benchmarks
All benchmark harness source (`bench/harness/`), database schema/seed (`bench/db/`), and the data sync script (`site/scripts/sync-bench-data.ts`) live in this repository.
:::
