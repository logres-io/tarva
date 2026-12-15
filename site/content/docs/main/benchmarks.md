---
title: Cross-Framework Benchmarks
lead: Apples-to-apples Linux container benchmarks across 1 CPU, 2 CPUs, and 4 CPUs comparing Tarva Java (Default JVM & Native PGO) and Tarva TypeScript (Bun, Bun AOT & Node uWebSockets.js) against Laravel Rust, Go, and PHP.
---

## Methodology & Hardware

Every variant ran inside an isolated **Linux container** against the identical 6-endpoint PostgreSQL 18.6 posts API (`bench/db/schema.sql`, 16-connection pool, contract-verified by `bench/harness/check.go` before timing):
- **CPU Pinning:** App container pinned strictly to **4 CPUs (`0–3`)**, **2 CPUs (`0–1`)**, or **1 CPU (`0`)**; `wrk -t4 -c64 --latency` pinned to **CPUs `4–7`**; **PostgreSQL 18.6** pinned to **CPUs `8–12`**; `/proc` probe on **CPU `13`**.
- **Zero Errors:** Every reported measurement had **0 non-2xx responses and 0 socket errors**.

:::note Comparing Against Seroni (Optional Toggle) & Caveats
Click **"+ Compare Seroni"** on any chart below to overlay Logres's **Seroni** application framework (**Seroni Java**, **Seroni Go**, and **Seroni Rust**) measured on the same harness and hardware. Keep three caveats in mind when comparing numbers directly:
- **Observability defaults differ:** Tarva and Laravel run with zero-overhead default middleware (no per-request correlation IDs, tracing spans, or Prometheus histograms). Seroni runs with its production middleware stack active by default — correlation IDs, Prometheus HTTP/DB/pool metrics, health/drain guards, and JDBC/pgx statement instrumentation (only access log output lowered to `WARN`).
- **Write-route WAL ceiling:** On `POST /api/posts/{id}/comments`, all stacks share the same `synchronous_commit=on` PostgreSQL container (`0.3–0.8` app cores used), so write throughput reflects PostgreSQL disk `fsync` latency rather than framework CPU.
- **Runtime configuration:** Seroni Java uses Netty Linux `io_uring` + `VirtualConnectionPool`; Seroni Go runs with `GOGC=400, GOMEMLIMIT=256MiB`; Seroni Rust runs on `hyper` + `sqlx` (`before_acquire` validation after 500 ms idle).
:::

:::tip AOT Cache on Default JVM
Adding a JDK 27 AOT cache (`tarva build --bundle --aot`) to Default JVM preserves G1GC peak throughput while cutting cold start-up from `426 ms` down to `~160 ms`.
:::

## Interactive Throughput Explorer (Switch 4 CPUs · 2 CPUs · 1 CPU)

Changing the CPU tier on any chart synchronizes all charts and the summary table below:

:::chart throughput post

## Multi-Core Scaling (1 CPU → 2 CPUs → 4 CPUs)

Single-process TypeScript (`Bun.serve + Bun.SQL`, `Bun AOT`, and `Node uWebSockets.js`) reaches full throughput at 1–2 cores — **beating Laravel Rust and Go on 1-CPU single-row PostgreSQL reads** (`54.8k` Bun AOT / `49.6k` Bun vs `47.4k` Rust / `31.3k` Go) — while Tarva Java JVM and Native PGO scale cleanly across 2 and 4 cores:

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
All Docker manifests (`bench/docker/`), raw harness JSON outputs (`bench/results/linux-{1cpu,2cpu,4cpu,4cpu-ts}/`), and the data sync script (`site/scripts/sync-bench-data.ts`) live in this repository.
:::
