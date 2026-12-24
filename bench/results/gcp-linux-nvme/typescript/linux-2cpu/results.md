# Cross-framework benchmark results

Run 2026-12-24 07:28 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 157 MB | 91 ms | 88 ms | 18 MB | 92 MB | 85 MB | 178 MB | 14 / 13 | 3 | 16 | 106 MB | 96 MB |
| tarva-ts-node | 0.0 s | 91 MB | 220 ms | 220 ms | 56 MB | 203 MB | 379 MB | 530 MB | 21 / 21 | 3 | 16 | 111 MB | 396 MB |
| seroni-ts-bun-aot | 0.0 s | 158 MB | 91 ms | 98 ms | 19 MB | 87 MB | 81 MB | 171 MB | 14 / 13 | 3 | 16 | 107 MB | 92 MB |
| seroni-ts-node | 0.0 s | 91 MB | 240 ms | 244 ms | 60 MB | 197 MB | 395 MB | 547 MB | 21 / 21 | 3 | 16 | 111 MB | 413 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 186,845 | 0 | 338 µs | 383 µs | 747 µs | 42 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 157,393 | 0 | 407 µs | 532 µs | 816 µs | 67 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 149,094 | 0 | 403 µs | 439 µs | 880 µs | 46 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 60,167 | 0 | 811 µs | 4.43 ms | 11.76 ms | 368 MB | 2.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 183,738 | 0 | 347 µs | 393 µs | 747 µs | 36 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 158,550 | 0 | 426 µs | 476 µs | 771 µs | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 147,475 | 0 | 430 µs | 477 µs | 920 µs | 35 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 59,166 | 0 | 960 µs | 4.49 ms | 11.76 ms | 369 MB | 2.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 175,068 | 0 | 349 µs | 389 µs | 745 µs | 35 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 156,447 | 0 | 406 µs | 498 µs | 834 µs | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 144,362 | 0 | 417 µs | 460 µs | 910 µs | 36 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 57,894 | 0 | 821 µs | 4.52 ms | 12.01 ms | 369 MB | 1.9 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 51,961 | 0 | 1.20 ms | 1.53 ms | 2.24 ms | 48 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 18,918 | 0 | 3.17 ms | 3.95 ms | 15.56 ms | 354 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 47,193 | 0 | 1.36 ms | 1.66 ms | 2.47 ms | 55 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 13,146 | 0 | 4.39 ms | 6.20 ms | 19.93 ms | 380 MB | 2.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 8,311 | 0 | 7.30 ms | 11.36 ms | 15.18 ms | 75 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 3,705 | 0 | 15.34 ms | 25.95 ms | 42.44 ms | 366 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 7,439 | 0 | 8.53 ms | 10.74 ms | 13.65 ms | 81 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 3,698 | 0 | 17.19 ms | 20.79 ms | 30.06 ms | 384 MB | 2.0 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 8,153 | 0 | 7.58 ms | 9.66 ms | 13.03 ms | 85 MB | 1.9 | — | — | 0 |
| tarva-ts-node | 3,398 | 0 | 16.86 ms | 25.46 ms | 45.64 ms | 379 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 10,290 | 0 | 5.70 ms | 8.13 ms | 11.56 ms | 72 MB | 1.8 | — | — | 0 |
| seroni-ts-node | 3,884 | 0 | 16.80 ms | 21.84 ms | 39.85 ms | 395 MB | 2.0 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
