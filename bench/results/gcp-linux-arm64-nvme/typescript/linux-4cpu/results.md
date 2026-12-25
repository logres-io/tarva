# Cross-framework benchmark results

Run 2026-12-24 15:51 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 141 MB | 73 ms | 67 ms | 38 MB | 144 MB | 179 MB | 324 MB | 32 / 34 | 5 | 16 | 104 MB | 205 MB |
| tarva-ts-node | 0.0 s | 91 MB | 165 ms | 177 ms | 94 MB | 330 MB | 742 MB | 987 MB | 35 / 35 | 5 | 16 | 111 MB | 763 MB |
| seroni-ts-bun-aot | 0.0 s | 142 MB | 73 ms | 78 ms | 44 MB | 149 MB | 172 MB | 317 MB | 32 / 32 | 5 | 16 | 105 MB | 185 MB |
| seroni-ts-node | 0.0 s | 91 MB | 180 ms | 191 ms | 102 MB | 323 MB | 734 MB | 979 MB | 35 / 35 | 5 | 16 | 111 MB | 757 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 205,635 | 0 | 273 µs | 428 µs | 955 µs | 90 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 173,671 | 0 | 354 µs | 491 µs | 756 µs | 112 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 172,078 | 0 | 354 µs | 433 µs | 915 µs | 91 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 104,887 | 0 | 622 µs | 813 µs | 1.20 ms | 157 MB | 4.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 202,504 | 0 | 304 µs | 374 µs | 832 µs | 79 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 165,567 | 0 | 379 µs | 537 µs | 791 µs | 113 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 170,085 | 0 | 382 µs | 499 µs | 1.00 ms | 81 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 103,519 | 0 | 618 µs | 772 µs | 1.10 ms | 157 MB | 4.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 178,615 | 0 | 341 µs | 462 µs | 900 µs | 81 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 162,412 | 0 | 438 µs | 554 µs | 847 µs | 113 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 167,921 | 0 | 372 µs | 459 µs | 950 µs | 81 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 103,186 | 0 | 619 µs | 790 µs | 1.18 ms | 158 MB | 4.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 81,046 | 0 | 788 µs | 1.03 ms | 1.74 ms | 106 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 34,892 | 0 | 1.64 ms | 2.37 ms | 7.00 ms | 705 MB | 3.8 | — | — | 0 |
| seroni-ts-bun-aot | 75,206 | 0 | 892 µs | 1.11 ms | 1.89 ms | 104 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 29,397 | 0 | 2.00 ms | 2.96 ms | 7.25 ms | 697 MB | 4.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 12,741 | 0 | 4.85 ms | 7.17 ms | 9.46 ms | 171 MB | 2.7 | — | — | 0 |
| tarva-ts-node | 8,357 | 0 | 7.20 ms | 10.84 ms | 19.29 ms | 719 MB | 3.5 | — | — | 0 |
| seroni-ts-bun-aot | 13,014 | 0 | 4.77 ms | 6.46 ms | 8.71 ms | 172 MB | 3.0 | — | — | 0 |
| seroni-ts-node | 7,584 | 0 | 8.44 ms | 10.43 ms | 13.71 ms | 713 MB | 3.3 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 13,240 | 0 | 4.54 ms | 6.75 ms | 19.69 ms | 179 MB | 2.9 | — | — | 0 |
| tarva-ts-node | 6,172 | 0 | 10.37 ms | 13.64 ms | 24.72 ms | 742 MB | 3.3 | — | — | 0 |
| seroni-ts-bun-aot | 14,516 | 0 | 4.45 ms | 5.42 ms | 18.43 ms | 138 MB | 2.5 | — | — | 0 |
| seroni-ts-node | 6,777 | 0 | 9.27 ms | 11.73 ms | 17.96 ms | 734 MB | 3.1 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
