# Cross-framework benchmark results

Run 2026-12-24 16:26 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 157 MB | 91 ms | 91 ms | 30 MB | 145 MB | 162 MB | 322 MB | 32 / 36 | 5 | 16 | 106 MB | 198 MB |
| tarva-ts-node | 0.0 s | 91 MB | 219 ms | 220 ms | 94 MB | 342 MB | 741 MB | 999 MB | 35 / 35 | 5 | 16 | 111 MB | 773 MB |
| seroni-ts-bun-aot | 0.0 s | 158 MB | 94 ms | 100 ms | 33 MB | 148 MB | 159 MB | 318 MB | 30 / 35 | 5 | 16 | 107 MB | 177 MB |
| seroni-ts-node | 0.0 s | 91 MB | 240 ms | 244 ms | 103 MB | 332 MB | 749 MB | 1007 MB | 35 / 35 | 5 | 16 | 111 MB | 780 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 355,502 | 0 | 158 µs | 271 µs | 912 µs | 79 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 314,983 | 0 | 180 µs | 300 µs | 466 µs | 114 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 312,072 | 0 | 169 µs | 297 µs | 1.12 ms | 88 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 183,082 | 0 | 344 µs | 464 µs | 778 µs | 161 MB | 4.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 349,363 | 0 | 178 µs | 260 µs | 714 µs | 68 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 310,496 | 0 | 184 µs | 300 µs | 448 µs | 114 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 310,836 | 0 | 174 µs | 304 µs | 844 µs | 72 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 182,001 | 0 | 325 µs | 468 µs | 720 µs | 162 MB | 4.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 337,913 | 0 | 179 µs | 266 µs | 768 µs | 69 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 308,103 | 0 | 208 µs | 294 µs | 462 µs | 118 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 306,602 | 0 | 188 µs | 299 µs | 784 µs | 73 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 178,425 | 0 | 327 µs | 472 µs | 794 µs | 162 MB | 4.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 106,593 | 0 | 522 µs | 975 µs | 2.14 ms | 98 MB | 3.9 | — | — | 0 |
| tarva-ts-node | 39,441 | 0 | 1.47 ms | 2.80 ms | 8.40 ms | 701 MB | 3.7 | — | — | 0 |
| seroni-ts-bun-aot | 99,892 | 0 | 570 µs | 920 µs | 2.20 ms | 102 MB | 3.9 | — | — | 0 |
| seroni-ts-node | 33,445 | 0 | 1.58 ms | 3.21 ms | 8.27 ms | 703 MB | 3.9 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 12,506 | 0 | 4.77 ms | 7.88 ms | 11.19 ms | 154 MB | 3.0 | — | — | 0 |
| tarva-ts-node | 7,198 | 0 | 8.18 ms | 13.66 ms | 24.16 ms | 717 MB | 3.6 | — | — | 0 |
| seroni-ts-bun-aot | 12,939 | 0 | 4.76 ms | 6.83 ms | 9.57 ms | 159 MB | 3.2 | — | — | 0 |
| seroni-ts-node | 7,091 | 0 | 8.70 ms | 13.57 ms | 16.68 ms | 721 MB | 3.3 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 11,756 | 0 | 5.24 ms | 8.30 ms | 14.02 ms | 162 MB | 2.6 | — | — | 0 |
| tarva-ts-node | 5,610 | 0 | 10.38 ms | 17.01 ms | 27.39 ms | 741 MB | 3.1 | — | — | 0 |
| seroni-ts-bun-aot | 13,076 | 0 | 4.45 ms | 7.22 ms | 15.80 ms | 120 MB | 2.3 | — | — | 0 |
| seroni-ts-node | 6,588 | 0 | 9.22 ms | 14.39 ms | 19.31 ms | 749 MB | 2.9 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
