# Cross-framework benchmark results

Run 2026-12-24 06:53 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 141 MB | 73 ms | 78 ms | 22 MB | 88 MB | 98 MB | 182 MB | 14 / 13 | 3 | 16 | 104 MB | 107 MB |
| tarva-ts-node | 0.0 s | 91 MB | 170 ms | 173 ms | 56 MB | 197 MB | 386 MB | 530 MB | 21 / 21 | 3 | 16 | 111 MB | 398 MB |
| seroni-ts-bun-aot | 0.0 s | 142 MB | 73 ms | 79 ms | 25 MB | 87 MB | 80 MB | 163 MB | 15 / 14 | 3 | 16 | 105 MB | 95 MB |
| seroni-ts-node | 0.0 s | 91 MB | 199 ms | 197 ms | 61 MB | 193 MB | 384 MB | 530 MB | 21 / 21 | 3 | 16 | 111 MB | 396 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 94,563 | 0 | 677 µs | 756 µs | 1.16 ms | 47 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 84,100 | 0 | 758 µs | 826 µs | 980 µs | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 76,884 | 0 | 860 µs | 930 µs | 1.39 ms | 54 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 39,117 | 0 | 1.56 ms | 2.21 ms | 9.29 ms | 353 MB | 2.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 93,208 | 0 | 676 µs | 746 µs | 1.14 ms | 42 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 81,998 | 0 | 763 µs | 980 µs | 1.16 ms | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 75,391 | 0 | 960 µs | 1.02 ms | 1.48 ms | 40 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 38,780 | 0 | 1.57 ms | 2.04 ms | 9.11 ms | 354 MB | 2.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 85,278 | 0 | 745 µs | 799 µs | 1.20 ms | 42 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 80,539 | 0 | 800 µs | 970 µs | 1.16 ms | 74 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 74,783 | 0 | 837 µs | 910 µs | 1.40 ms | 44 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 38,563 | 0 | 1.72 ms | 2.07 ms | 9.41 ms | 355 MB | 2.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 40,406 | 0 | 1.54 ms | 1.84 ms | 2.42 ms | 57 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 19,820 | 0 | 3.51 ms | 3.89 ms | 10.48 ms | 356 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 37,247 | 0 | 1.79 ms | 1.96 ms | 2.82 ms | 56 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 14,988 | 0 | 4.48 ms | 5.17 ms | 14.79 ms | 363 MB | 2.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 10,550 | 0 | 5.76 ms | 8.72 ms | 11.27 ms | 82 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 5,427 | 0 | 10.79 ms | 17.20 ms | 32.40 ms | 376 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 9,030 | 0 | 7.08 ms | 8.76 ms | 10.85 ms | 80 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 4,976 | 0 | 13.34 ms | 14.71 ms | 23.47 ms | 373 MB | 2.0 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 10,160 | 0 | 6.12 ms | 7.24 ms | 9.27 ms | 98 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 4,241 | 0 | 13.89 ms | 19.45 ms | 38.32 ms | 386 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 7,377 | 0 | 8.22 ms | 12.14 ms | 15.92 ms | 76 MB | 1.3 | — | — | 0 |
| seroni-ts-node | 4,731 | 0 | 13.69 ms | 15.87 ms | 30.22 ms | 384 MB | 2.0 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
