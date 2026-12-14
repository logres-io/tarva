# Cross-framework benchmark results

Run 2026-12-14 09:37 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 3072.00M  used = 2138.69M  free = 933.31M  (encrypted). Load: `wrk -t4 -c64 -d10s --latency` after a 3s cold run (reported as "First 3s") and a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 0.0 s | 0 MB | 58 ms | 86 ms | 8 MB | 38 MB | 34 MB | 73 MB | 7 / 7 | 1 | 16 | 202 MB | 57 MB |
| seroni-ts-bun-aot | 0.0 s | 105 MB | 59 ms | 80 ms | 8 MB | 38 MB | 32 MB | 71 MB | 7 / 8 | 1 | 16 | 198 MB | 55 MB |
| seroni-ts-node | 0.0 s | 91 MB | 78 ms | 103 ms | 18 MB | 62 MB | 217 MB | 267 MB | 7 / 7 | 1 | 16 | 340 MB | 224 MB |

## `GET /api/text`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 170,024 | 155,263 | 344 µs | 488 µs | 930 µs | 22 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 164,472 | 146,071 | 358 µs | 503 µs | 980 µs | 23 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 176,017 | 175,386 | 340 µs | 448 µs | 733 µs | 30 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 165,373 | 153,893 | 359 µs | 490 µs | 900 µs | 21 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 165,932 | 165,964 | 354 µs | 500 µs | 940 µs | 21 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 164,146 | 168,748 | 369 µs | 480 µs | 731 µs | 30 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 156,377 | 162,311 | 378 µs | 533 µs | 1.03 ms | 21 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 157,432 | 161,990 | 376 µs | 521 µs | 970 µs | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 155,604 | 163,594 | 390 µs | 520 µs | 787 µs | 30 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 54,558 | 51,220 | 1.10 ms | 1.51 ms | 2.20 ms | 27 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 52,563 | 55,560 | 1.12 ms | 1.65 ms | 2.31 ms | 27 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 25,559 | 24,464 | 2.34 ms | 2.88 ms | 6.52 ms | 201 MB | 1.1 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 10,396 | 10,403 | 5.93 ms | 8.83 ms | 11.67 ms | 34 MB | 1.1 | 0.4 | — | 0 |
| seroni-ts-bun-aot | 10,015 | 10,226 | 6.17 ms | 9.17 ms | 12.07 ms | 32 MB | 1.1 | 0.5 | — | 0 |
| seroni-ts-node | 6,224 | 5,950 | 9.57 ms | 13.48 ms | 17.42 ms | 217 MB | 1.2 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-bun | 2,616 | 3,183 | 19.57 ms | 154.54 ms | 281.57 ms | 34 MB | 0.3 | 1.1 | — | 0 |
| seroni-ts-bun-aot | 2,643 | 3,138 | 19.82 ms | 140.30 ms | 276.15 ms | 31 MB | 0.3 | 1.0 | — | 0 |
| seroni-ts-node | 2,560 | 2,787 | 20.11 ms | 132.05 ms | 279.77 ms | 217 MB | 0.6 | 1.4 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| seroni-ts-bun | Seroni TS 0.1.0, Bun 1.4, Bun.serve, Bun.SQL | `bun /app/main.js` |  | Seroni TypeScript in Linux container on Bun with native Zig Bun.serve + Bun.SQL (16-connection pool). |
| seroni-ts-bun-aot | Seroni TS 0.1.0, Bun AOT (--compile --bytecode), Bun.serve, Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript cross-compiled with Bun AOT (`bun build --compile --bytecode --target=bun-linux-arm64|x64`) into a standalone Linux binary on debian:bookworm-slim. |
| seroni-ts-node | Seroni TS 0.1.0, Node.js 24/26, uWebSockets.js 20.72, postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript in Linux container on Node.js with uWebSockets.js + postgres.js (16-connection pool). |
