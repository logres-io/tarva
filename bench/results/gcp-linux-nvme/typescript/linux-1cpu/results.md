# Cross-framework benchmark results

Run 2026-12-24 16:49 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 157 MB | 73 ms | 81 ms | 6 MB | 30 MB | 41 MB | 75 MB | 4 / 5 | 1 | 16 | 106 MB | 48 MB |
| tarva-ts-node | 0.0 s | 91 MB | 149 ms | 152 ms | 19 MB | 70 MB | 186 MB | 239 MB | 7 / 7 | 1 | 16 | 111 MB | 196 MB |
| seroni-ts-bun-aot | 0.0 s | 158 MB | 82 ms | 86 ms | 7 MB | 32 MB | 41 MB | 76 MB | 4 / 4 | 1 | 16 | 107 MB | 51 MB |
| seroni-ts-node | 0.0 s | 91 MB | 168 ms | 168 ms | 21 MB | 67 MB | 178 MB | 232 MB | 7 / 7 | 1 | 16 | 111 MB | 188 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 92,485 | 0 | 669 µs | 696 µs | 1.23 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 81,151 | 0 | 765 µs | 930 µs | 960 µs | 29 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 80,958 | 0 | 765 µs | 801 µs | 1.31 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 45,649 | 0 | 1.37 ms | 1.54 ms | 1.61 ms | 42 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 90,491 | 0 | 685 µs | 712 µs | 1.11 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 79,085 | 0 | 785 µs | 950 µs | 980 µs | 29 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 80,481 | 0 | 768 µs | 807 µs | 1.26 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 44,904 | 0 | 1.40 ms | 1.48 ms | 1.73 ms | 55 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 87,665 | 0 | 708 µs | 737 µs | 1.10 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 78,953 | 0 | 791 µs | 825 µs | 1.04 ms | 36 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 78,983 | 0 | 782 µs | 823 µs | 1.26 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 44,004 | 0 | 1.43 ms | 1.48 ms | 1.71 ms | 55 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 28,757 | 0 | 2.15 ms | 2.75 ms | 3.58 ms | 25 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 10,970 | 0 | 5.41 ms | 6.64 ms | 16.04 ms | 169 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 26,602 | 0 | 2.37 ms | 2.75 ms | 3.78 ms | 26 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 9,682 | 0 | 6.41 ms | 7.09 ms | 11.43 ms | 171 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 4,735 | 0 | 13.10 ms | 17.94 ms | 23.55 ms | 39 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,383 | 0 | 24.48 ms | 35.38 ms | 47.62 ms | 182 MB | 1.0 | 0.2 | — | 0 |
| seroni-ts-bun-aot | 4,263 | 0 | 14.89 ms | 17.52 ms | 19.30 ms | 40 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,203 | 0 | 28.00 ms | 32.61 ms | 47.33 ms | 175 MB | 1.0 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 5,001 | 0 | 12.58 ms | 14.29 ms | 18.11 ms | 41 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 1,922 | 0 | 30.12 ms | 46.42 ms | 65.47 ms | 186 MB | 1.0 | 0.3 | — | 0 |
| seroni-ts-bun-aot | 6,500 | 0 | 9.51 ms | 11.32 ms | 14.52 ms | 41 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,300 | 0 | 26.52 ms | 34.11 ms | 43.39 ms | 178 MB | 1.0 | 0.2 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
