# Cross-framework benchmark results

Run 2026-12-14 06:01 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Swap when the run began: total = 3072.00M  used = 2194.69M  free = 877.31M  (encrypted). Load: `wrk -t4 -c64 -d8s --latency` after a 2s cold run (reported as "First 2s") and a 5s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 0.0 s | 0 MB | 72 ms | 70 ms | 27 MB | 76 MB | 150 MB | 191 MB | 7 / 7 | 1 | 16 | — | — |
| seroni-ts-bun | 0.0 s | 0 MB | 43 ms | 154 ms | 9 MB | 25 MB | 31 MB | 93 MB | 10 / 13 | 1 | 16 | — | — |
| seroni-ts-bun-aot | 0.0 s | 86 MB | 18 ms | 995 ms | 8 MB | 23 MB | 30 MB | 98 MB | 10 / 14 | 1 | 16 | — | — |

## `GET /api/text`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 105,880 | 112,797 | 634 µs | 710 µs | 1.16 ms | 39 MB | 1.0 | 0.0 | 2.0 | 0 |
| seroni-ts-bun | 102,095 | 106,262 | 656 µs | 745 µs | 1.28 ms | 23 MB | 1.0 | 0.0 | 3.1 | 0 |
| seroni-ts-bun-aot | 104,019 | 113,560 | 645 µs | 743 µs | 1.22 ms | 24 MB | 1.0 | 0.0 | 3.1 | 0 |

## `GET /api/json`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 99,985 | 93,750 | 659 µs | 718 µs | 1.21 ms | 39 MB | 1.0 | 0.0 | 2.0 | 0 |
| seroni-ts-bun | 105,606 | 100,488 | 566 µs | 737 µs | 1.16 ms | 22 MB | 1.0 | 0.0 | 3.1 | 0 |
| seroni-ts-bun-aot | 98,808 | 95,171 | 655 µs | 801 µs | 9.83 ms | 23 MB | 1.0 | 0.1 | 3.1 | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 100,286 | 98,857 | 658 µs | 726 µs | 1.30 ms | 47 MB | 1.0 | 0.0 | 2.0 | 0 |
| seroni-ts-bun | 99,716 | 99,016 | 666 µs | 764 µs | 1.25 ms | 21 MB | 1.0 | 0.0 | 3.1 | 0 |
| seroni-ts-bun-aot | 95,369 | 96,713 | 689 µs | 779 µs | 1.35 ms | 23 MB | 1.0 | 0.0 | 3.1 | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 19,236 | 18,927 | 3.22 ms | 3.81 ms | 4.83 ms | 137 MB | 1.1 | 0.3 | 6.8 | 0 |
| seroni-ts-bun | 41,180 | 39,314 | 1.48 ms | 2.03 ms | 2.67 ms | 28 MB | 1.1 | 0.2 | 5.0 | 0 |
| seroni-ts-bun-aot | 40,339 | 39,171 | 1.52 ms | 2.10 ms | 2.77 ms | 28 MB | 1.1 | 0.2 | 5.0 | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 5,464 | 5,091 | 11.53 ms | 13.45 ms | 15.34 ms | 150 MB | 1.2 | 0.6 | 11.4 | 0 |
| seroni-ts-bun | 9,309 | 9,623 | 6.86 ms | 8.56 ms | 10.19 ms | 31 MB | 1.2 | 2.0 | 13.7 | 0 |
| seroni-ts-bun-aot | 9,580 | 9,417 | 6.64 ms | 8.30 ms | 9.92 ms | 30 MB | 1.2 | 1.8 | 13.4 | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 2s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-ts-node | 2,391 | 2,496 | 24.18 ms | 36.19 ms | 111.88 ms | 150 MB | 0.7 | 6.0 | 35.0 | 0 |
| seroni-ts-bun | 5,572 | 4,219 | 11.37 ms | 13.22 ms | 15.75 ms | 31 MB | 0.7 | 3.0 | 20.4 | 0 |
| seroni-ts-bun-aot | 4,885 | 3,148 | 11.84 ms | 19.03 ms | 86.18 ms | 24 MB | 0.6 | 3.0 | 20.3 | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| seroni-ts-node | Seroni TS 0.1.0, Node.js 26.15, uWebSockets.js 20.72, postgres.js 3.4 | `node out/node/main.js` |  | Seroni TypeScript on Node.js 26 using @seroni/runtime-node (uWebSockets.js v20.72.0 + postgres.js, 16-connection pool). |
| seroni-ts-bun | Seroni TS 0.1.0, Bun 1.4.5, Bun.serve, Bun.SQL | `bun out/bun/main.js` |  | Seroni TypeScript on Bun 1.4.5 using @seroni/runtime-bun (native Zig Bun.serve + Bun.SQL, 16-connection pool). |
| seroni-ts-bun-aot | Seroni TS 0.1.0, Bun 1.4.5 AOT (--compile --bytecode), Bun.serve, Bun.SQL | `./out/bun-aot/seroni-ts-bench` |  | Seroni TypeScript compiled into a standalone single executable via `bun build --compile --bytecode` (native Zig Bun.serve + Bun.SQL, 16-connection pool). |
