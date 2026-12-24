# Cross-framework benchmark results

Run 2026-12-24 16:06 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 141 MB | 75 ms | 66 ms | 22 MB | 88 MB | 97 MB | 181 MB | 15 / 14 | 3 | 16 | 104 MB | 109 MB |
| tarva-ts-node | 0.0 s | 91 MB | 170 ms | 213 ms | 57 MB | 197 MB | 387 MB | 531 MB | 21 / 21 | 3 | 16 | 111 MB | 400 MB |
| seroni-ts-bun-aot | 0.0 s | 142 MB | 75 ms | 76 ms | 25 MB | 87 MB | 87 MB | 170 MB | 15 / 14 | 3 | 16 | 105 MB | 100 MB |
| seroni-ts-node | 0.0 s | 91 MB | 177 ms | 189 ms | 60 MB | 192 MB | 381 MB | 525 MB | 21 / 21 | 3 | 16 | 111 MB | 393 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 95,297 | 0 | 659 µs | 757 µs | 1.17 ms | 47 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 82,878 | 0 | 940 µs | 1.01 ms | 1.23 ms | 69 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 83,017 | 0 | 752 µs | 805 µs | 1.29 ms | 56 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 49,228 | 0 | 1.20 ms | 1.58 ms | 1.73 ms | 88 MB | 2.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 91,949 | 0 | 725 µs | 820 µs | 1.19 ms | 41 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 80,239 | 0 | 790 µs | 850 µs | 1.06 ms | 72 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 81,353 | 0 | 764 µs | 815 µs | 1.38 ms | 43 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 49,075 | 0 | 1.31 ms | 1.43 ms | 1.58 ms | 95 MB | 2.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 84,404 | 0 | 810 µs | 880 µs | 1.26 ms | 43 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 79,279 | 0 | 821 µs | 880 µs | 1.10 ms | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 80,632 | 0 | 824 µs | 890 µs | 1.37 ms | 44 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 48,381 | 0 | 1.31 ms | 1.53 ms | 1.71 ms | 102 MB | 2.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 40,653 | 0 | 1.55 ms | 1.90 ms | 2.50 ms | 58 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 19,460 | 0 | 3.14 ms | 3.43 ms | 9.68 ms | 355 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 38,563 | 0 | 1.79 ms | 1.95 ms | 2.74 ms | 58 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 16,039 | 0 | 3.76 ms | 4.30 ms | 9.95 ms | 359 MB | 2.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 10,546 | 0 | 5.87 ms | 8.45 ms | 10.89 ms | 85 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 5,450 | 0 | 12.57 ms | 16.72 ms | 31.19 ms | 371 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 9,248 | 0 | 6.90 ms | 8.49 ms | 10.63 ms | 83 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 5,070 | 0 | 14.02 ms | 15.48 ms | 22.12 ms | 369 MB | 2.0 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 10,164 | 0 | 6.25 ms | 7.52 ms | 9.41 ms | 97 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 4,210 | 0 | 14.24 ms | 19.68 ms | 37.39 ms | 387 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 12,539 | 0 | 5.30 ms | 6.12 ms | 7.51 ms | 87 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 5,019 | 0 | 12.18 ms | 13.61 ms | 22.11 ms | 381 MB | 2.0 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
