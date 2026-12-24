# Cross-framework benchmark results

Run 2026-12-24 07:00 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 141 MB | 55 ms | 67 ms | 8 MB | 30 MB | 49 MB | 80 MB | 4 / 5 | 1 | 16 | 104 MB | 54 MB |
| tarva-ts-node | 0.0 s | 91 MB | 121 ms | 117 ms | 19 MB | 68 MB | 193 MB | 244 MB | 7 / 7 | 1 | 16 | 111 MB | 200 MB |
| seroni-ts-bun-aot | 0.0 s | 142 MB | 63 ms | 64 ms | 8 MB | 31 MB | 43 MB | 75 MB | 4 / 5 | 1 | 16 | 105 MB | 51 MB |
| seroni-ts-node | 0.0 s | 91 MB | 132 ms | 140 ms | 21 MB | 66 MB | 188 MB | 239 MB | 7 / 7 | 1 | 16 | 111 MB | 195 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 46,158 | 0 | 1.35 ms | 1.44 ms | 1.89 ms | 23 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 39,185 | 0 | 1.61 ms | 1.79 ms | 1.85 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 38,274 | 0 | 1.64 ms | 1.70 ms | 2.18 ms | 21 MB | 1.0 | — | — | 0 |
| seroni-ts-node | 19,395 | 0 | 2.96 ms | 4.32 ms | 11.78 ms | 171 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 45,602 | 0 | 1.38 ms | 1.46 ms | 1.87 ms | 17 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 38,765 | 0 | 1.63 ms | 1.81 ms | 1.86 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 38,147 | 0 | 1.64 ms | 1.71 ms | 2.13 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 18,802 | 0 | 3.04 ms | 4.49 ms | 12.60 ms | 171 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 43,149 | 0 | 1.45 ms | 1.52 ms | 1.96 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 38,088 | 0 | 1.66 ms | 1.84 ms | 1.88 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 37,335 | 0 | 1.68 ms | 1.74 ms | 2.23 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 18,960 | 0 | 3.04 ms | 4.04 ms | 11.84 ms | 171 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 20,045 | 0 | 3.11 ms | 3.92 ms | 4.97 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 10,308 | 0 | 5.95 ms | 6.43 ms | 13.13 ms | 174 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 19,010 | 0 | 3.26 ms | 3.59 ms | 4.44 ms | 30 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 7,837 | 0 | 7.58 ms | 9.19 ms | 25.74 ms | 176 MB | 1.0 | 0.1 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 5,117 | 0 | 12.06 ms | 16.75 ms | 21.83 ms | 43 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,931 | 0 | 19.95 ms | 28.39 ms | 42.17 ms | 187 MB | 1.0 | 0.2 | — | 0 |
| seroni-ts-bun-aot | 4,296 | 0 | 14.96 ms | 17.48 ms | 18.79 ms | 43 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,555 | 0 | 23.99 ms | 28.42 ms | 40.55 ms | 182 MB | 1.0 | 0.2 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 5,025 | 0 | 12.39 ms | 13.88 ms | 17.78 ms | 49 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,208 | 0 | 26.48 ms | 39.44 ms | 47.85 ms | 193 MB | 1.0 | 0.3 | — | 0 |
| seroni-ts-bun-aot | 6,071 | 0 | 10.22 ms | 11.62 ms | 14.79 ms | 43 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,460 | 0 | 24.18 ms | 34.00 ms | 53.02 ms | 188 MB | 1.0 | 0.2 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
