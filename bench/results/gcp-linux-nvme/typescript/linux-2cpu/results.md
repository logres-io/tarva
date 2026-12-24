# Cross-framework benchmark results

Run 2026-12-24 16:41 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 157 MB | 86 ms | 84 ms | 17 MB | 88 MB | 86 MB | 178 MB | 15 / 13 | 3 | 16 | 106 MB | 98 MB |
| tarva-ts-node | 0.0 s | 91 MB | 221 ms | 222 ms | 56 MB | 203 MB | 386 MB | 537 MB | 21 / 21 | 3 | 16 | 111 MB | 403 MB |
| seroni-ts-bun-aot | 0.0 s | 158 MB | 100 ms | 100 ms | 19 MB | 87 MB | 80 MB | 169 MB | 13 / 15 | 3 | 16 | 107 MB | 91 MB |
| seroni-ts-node | 0.0 s | 91 MB | 244 ms | 247 ms | 59 MB | 196 MB | 377 MB | 529 MB | 21 / 21 | 3 | 16 | 111 MB | 394 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 186,423 | 0 | 340 µs | 386 µs | 761 µs | 42 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 161,904 | 0 | 399 µs | 462 µs | 810 µs | 69 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 161,303 | 0 | 451 µs | 499 µs | 950 µs | 46 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 91,970 | 0 | 718 µs | 850 µs | 1.47 ms | 88 MB | 2.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 182,422 | 0 | 340 µs | 384 µs | 731 µs | 36 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 157,173 | 0 | 404 µs | 495 µs | 828 µs | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 159,301 | 0 | 378 µs | 409 µs | 848 µs | 38 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 90,858 | 0 | 730 µs | 870 µs | 1.49 ms | 88 MB | 2.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 176,283 | 0 | 353 µs | 396 µs | 755 µs | 36 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 154,630 | 0 | 393 µs | 520 µs | 799 µs | 73 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 156,813 | 0 | 396 µs | 444 µs | 860 µs | 43 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 89,030 | 0 | 686 µs | 800 µs | 1.40 ms | 96 MB | 2.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 51,503 | 0 | 1.25 ms | 1.61 ms | 2.39 ms | 49 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 18,729 | 0 | 3.12 ms | 4.19 ms | 14.93 ms | 359 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 48,512 | 0 | 1.27 ms | 1.47 ms | 2.37 ms | 55 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 14,872 | 0 | 4.23 ms | 5.42 ms | 13.23 ms | 358 MB | 2.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 8,248 | 0 | 7.45 ms | 10.89 ms | 13.98 ms | 75 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 3,727 | 0 | 15.64 ms | 26.71 ms | 42.50 ms | 372 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 7,435 | 0 | 8.27 ms | 9.91 ms | 12.85 ms | 80 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 3,766 | 0 | 16.41 ms | 19.92 ms | 24.78 ms | 367 MB | 2.0 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 8,057 | 0 | 7.58 ms | 9.54 ms | 12.79 ms | 86 MB | 1.9 | — | — | 0 |
| tarva-ts-node | 3,376 | 0 | 17.06 ms | 25.23 ms | 49.48 ms | 386 MB | 2.0 | — | — | 0 |
| seroni-ts-bun-aot | 10,729 | 0 | 5.84 ms | 7.52 ms | 10.69 ms | 70 MB | 1.9 | — | — | 0 |
| seroni-ts-node | 4,122 | 0 | 14.98 ms | 18.44 ms | 29.87 ms | 377 MB | 2.0 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
