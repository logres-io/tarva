# Cross-framework benchmark results

Run 2026-12-24 07:12 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 157 MB | 93 ms | 91 ms | 29 MB | 145 MB | 162 MB | 323 MB | 33 / 37 | 5 | 16 | 106 MB | 195 MB |
| tarva-ts-node | 0.0 s | 91 MB | 224 ms | 217 ms | 93 MB | 342 MB | 746 MB | 1003 MB | 35 / 35 | 5 | 16 | 111 MB | 777 MB |
| seroni-ts-bun-aot | 0.0 s | 158 MB | 93 ms | 102 ms | 34 MB | 148 MB | 161 MB | 320 MB | 30 / 36 | 5 | 16 | 107 MB | 180 MB |
| seroni-ts-node | 0.0 s | 91 MB | 232 ms | 246 ms | 102 MB | 332 MB | 782 MB | 1041 MB | 35 / 35 | 5 | 16 | 111 MB | 815 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 362,549 | 0 | 154 µs | 267 µs | 708 µs | 84 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 317,115 | 0 | 186 µs | 295 µs | 457 µs | 115 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 289,930 | 0 | 206 µs | 320 µs | 1.00 ms | 90 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 115,790 | 0 | 412 µs | 3.35 ms | 10.74 ms | 716 MB | 3.9 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 351,043 | 0 | 161 µs | 278 µs | 1.07 ms | 69 MB | 3.9 | — | — | 0 |
| tarva-ts-node | 309,226 | 0 | 184 µs | 303 µs | 492 µs | 114 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 288,290 | 0 | 202 µs | 313 µs | 882 µs | 70 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 113,024 | 0 | 422 µs | 3.27 ms | 10.65 ms | 722 MB | 3.8 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 343,329 | 0 | 174 µs | 267 µs | 678 µs | 68 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 306,140 | 0 | 184 µs | 300 µs | 482 µs | 117 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 284,041 | 0 | 208 µs | 347 µs | 811 µs | 74 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 112,815 | 0 | 418 µs | 3.30 ms | 10.84 ms | 724 MB | 3.9 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 106,517 | 0 | 518 µs | 1.03 ms | 2.05 ms | 102 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 39,590 | 0 | 1.46 ms | 2.52 ms | 8.37 ms | 711 MB | 3.7 | — | — | 0 |
| seroni-ts-bun-aot | 96,827 | 0 | 632 µs | 975 µs | 2.45 ms | 102 MB | 3.9 | — | — | 0 |
| seroni-ts-node | 30,157 | 0 | 1.73 ms | 4.03 ms | 13.12 ms | 742 MB | 3.9 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 12,557 | 0 | 4.76 ms | 7.97 ms | 11.38 ms | 154 MB | 3.0 | — | — | 0 |
| tarva-ts-node | 7,159 | 0 | 8.23 ms | 14.19 ms | 23.67 ms | 723 MB | 3.6 | — | — | 0 |
| seroni-ts-bun-aot | 12,958 | 0 | 4.74 ms | 6.61 ms | 9.18 ms | 161 MB | 3.2 | — | — | 0 |
| seroni-ts-node | 6,992 | 0 | 8.64 ms | 13.63 ms | 16.97 ms | 758 MB | 3.4 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 11,785 | 0 | 5.11 ms | 7.53 ms | 12.87 ms | 162 MB | 2.7 | — | — | 0 |
| tarva-ts-node | 5,577 | 0 | 10.89 ms | 15.41 ms | 25.62 ms | 746 MB | 3.1 | — | — | 0 |
| seroni-ts-bun-aot | 13,082 | 0 | 4.50 ms | 7.26 ms | 14.01 ms | 121 MB | 2.3 | — | — | 0 |
| seroni-ts-node | 6,327 | 0 | 9.51 ms | 15.04 ms | 21.77 ms | 782 MB | 3.0 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
