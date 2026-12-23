# Cross-framework benchmark results

Run 2026-12-23 14:51 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 25600.00M  used = 25216.69M  free = 383.31M  (encrypted). Load: `wrk -t4 -c64 -d6s --latency` after a 2s cold run (reported as "First 2s") and a 4s warm-up; every figure is the median of 3 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 0.0 s | 51 MB | 49 ms | 72 ms | 15 MB | 41 MB | 103 MB | 133 MB | 2 / 2 | 1 | 16 | 148 MB | 109 MB |
| tarva-ts-node-http | 0.0 s | 91 MB | 79 ms | 104 ms | 19 MB | 63 MB | 228 MB | 277 MB | 7 / 7 | 1 | 16 | 332 MB | 232 MB |
| tarva-ts-node | 0.0 s | 91 MB | 76 ms | 75 ms | 19 MB | 68 MB | 211 MB | 261 MB | 7 / 7 | 1 | 16 | 332 MB | 216 MB |
| tarva-ts-bun | 0.0 s | 0 MB | 55 ms | 83 ms | 9 MB | 29 MB | 42 MB | 71 MB | 6 / 8 | 1 | 16 | 243 MB | 69 MB |
| tarva-ts-bun-aot | 0.0 s | 141 MB | 47 ms | 64 ms | 8 MB | 29 MB | 40 MB | 70 MB | 6 / 9 | 1 | 16 | 234 MB | 55 MB |

## `GET /api/text`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 32,261 | 33,894 | 1.74 ms | 2.96 ms | 5.53 ms | 34 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node-http | 83,826 | 84,020 | 721 µs | 860 µs | 1.47 ms | 72 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 189,617 | 192,142 | 317 µs | 391 µs | 654 µs | 31 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun | 221,575 | 227,971 | 264 µs | 361 µs | 803 µs | 20 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun-aot | 229,369 | 228,778 | 258 µs | 336 µs | 690 µs | 25 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 32,917 | 33,294 | 1.76 ms | 2.43 ms | 5.20 ms | 36 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node-http | 84,749 | 84,665 | 728 µs | 819 µs | 1.44 ms | 100 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 182,093 | 183,933 | 336 µs | 398 µs | 663 µs | 31 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun | 218,142 | 221,853 | 273 µs | 338 µs | 622 µs | 23 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun-aot | 221,375 | 223,893 | 268 µs | 329 µs | 612 µs | 22 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 31,749 | 31,688 | 1.83 ms | 2.83 ms | 5.31 ms | 36 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node-http | 84,971 | 84,468 | 724 µs | 827 µs | 1.47 ms | 101 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 179,621 | 183,424 | 339 µs | 404 µs | 667 µs | 31 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun | 208,517 | 207,209 | 285 µs | 361 µs | 672 µs | 22 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun-aot | 209,018 | 215,784 | 286 µs | 355 µs | 717 µs | 22 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 7,287 | 7,276 | 8.39 ms | 9.93 ms | 15.49 ms | 67 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node-http | 24,569 | 23,017 | 2.48 ms | 2.88 ms | 5.29 ms | 212 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 29,035 | 27,644 | 2.06 ms | 2.47 ms | 4.85 ms | 203 MB | 1.1 | 0.0 | — | 0 |
| tarva-ts-bun | 63,679 | 68,023 | 950 µs | 1.28 ms | 1.79 ms | 34 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-bun-aot | 62,885 | 64,621 | 960 µs | 1.29 ms | 1.89 ms | 31 MB | 1.0 | 0.1 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 1,364 | 1,402 | 44.80 ms | 51.78 ms | 67.25 ms | 103 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node-http | 6,359 | 6,261 | 9.56 ms | 12.04 ms | 15.48 ms | 227 MB | 1.1 | 0.1 | — | 0 |
| tarva-ts-node | 6,804 | 6,531 | 8.91 ms | 11.38 ms | 14.58 ms | 209 MB | 1.1 | 0.1 | — | 0 |
| tarva-ts-bun | 11,942 | 12,160 | 5.11 ms | 7.70 ms | 9.79 ms | 42 MB | 1.1 | 0.6 | — | 0 |
| tarva-ts-bun-aot | 12,355 | 12,248 | 4.94 ms | 7.41 ms | 9.32 ms | 40 MB | 1.1 | 0.6 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-perry | 1,389 | 1,484 | 42.11 ms | 52.32 ms | 302.29 ms | 99 MB | 0.9 | 0.1 | — | 0 |
| tarva-ts-node-http | 2,773 | 3,137 | 19.98 ms | 42.77 ms | 194.40 ms | 228 MB | 0.6 | 1.5 | — | 0 |
| tarva-ts-node | 2,761 | 3,234 | 18.64 ms | 41.92 ms | 206.25 ms | 211 MB | 0.6 | 1.6 | — | 0 |
| tarva-ts-bun | 3,334 | 4,075 | 15.71 ms | 135.47 ms | 282.90 ms | 35 MB | 0.3 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 5,005 | 4,372 | 9.24 ms | 82.03 ms | 240.48 ms | 37 MB | 0.5 | 1.4 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-perry | Tarva TS 0.1.0, Perry 0.5.1665 (LLVM), node:http, postgres.js 3.4 | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled to a native Linux binary by Perry, with no JavaScript engine, on debian:trixie-slim. It uses @tarva/runtime-node on Perry's node:http and postgres.js (16-connection pool). |
| tarva-ts-node-http | Tarva TS 0.1.0, Node.js 24, node:http, postgres.js 3.4 | `node /app/main.js` |  | The tarva-ts-node image with HTTP_ENGINE=node: node:http instead of uWebSockets.js, the same HTTP path as tarva-ts-perry. |
| tarva-ts-node | Tarva TS 0.1.0, Node.js 24/26, uWebSockets.js 20.72, postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript in Linux container on Node.js with uWebSockets.js + postgres.js (16-connection pool). |
| tarva-ts-bun | Tarva TS 0.1.0, Bun 1.4, Bun.serve, Bun.SQL | `bun /app/main.js` |  | Tarva TypeScript in Linux container on Bun with native Zig Bun.serve + Bun.SQL (16-connection pool). |
| tarva-ts-bun-aot | Tarva TS 0.1.0, Bun AOT (--compile --bytecode), Bun.serve, Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript cross-compiled with Bun AOT (`bun build --compile --bytecode --target=bun-linux-arm64|x64`) into a standalone Linux binary on debian:bookworm-slim. |
