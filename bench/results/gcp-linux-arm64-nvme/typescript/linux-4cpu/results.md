# Cross-framework benchmark results

Run 2026-12-24 06:38 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 141 MB | 69 ms | 67 ms | 38 MB | 144 MB | 181 MB | 325 MB | 32 / 34 | 5 | 16 | 104 MB | 211 MB |
| tarva-ts-node | 0.0 s | 91 MB | 173 ms | 181 ms | 94 MB | 330 MB | 739 MB | 984 MB | 35 / 35 | 5 | 16 | 111 MB | 761 MB |
| seroni-ts-bun-aot | 0.0 s | 142 MB | 74 ms | 76 ms | 44 MB | 149 MB | 164 MB | 309 MB | 33 / 33 | 5 | 16 | 105 MB | 181 MB |
| seroni-ts-node | 0.0 s | 91 MB | 184 ms | 182 ms | 103 MB | 324 MB | 753 MB | 999 MB | 35 / 35 | 5 | 16 | 111 MB | 775 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 204,585 | 0 | 302 µs | 375 µs | 848 µs | 92 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 168,348 | 0 | 365 µs | 512 µs | 956 µs | 113 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 155,646 | 0 | 371 µs | 572 µs | 1.12 ms | 94 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 78,082 | 0 | 808 µs | 1.26 ms | 8.09 ms | 681 MB | 4.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 199,693 | 0 | 344 µs | 412 µs | 915 µs | 80 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 164,404 | 0 | 408 µs | 512 µs | 837 µs | 114 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 154,905 | 0 | 414 µs | 481 µs | 1.07 ms | 80 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 77,016 | 0 | 691 µs | 1.35 ms | 8.04 ms | 682 MB | 4.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 178,186 | 0 | 364 µs | 422 µs | 925 µs | 77 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 161,788 | 0 | 391 µs | 510 µs | 831 µs | 114 MB | 4.0 | — | — | 0 |
| seroni-ts-bun-aot | 152,055 | 0 | 431 µs | 508 µs | 1.06 ms | 80 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 75,450 | 0 | 838 µs | 1.35 ms | 8.38 ms | 683 MB | 4.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 81,344 | 0 | 730 µs | 1.05 ms | 1.77 ms | 104 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 34,569 | 0 | 1.90 ms | 2.31 ms | 6.62 ms | 700 MB | 3.8 | — | — | 0 |
| seroni-ts-bun-aot | 72,779 | 0 | 880 µs | 1.03 ms | 1.84 ms | 107 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 27,075 | 0 | 2.28 ms | 3.03 ms | 12.21 ms | 706 MB | 4.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 12,519 | 0 | 4.92 ms | 7.47 ms | 9.94 ms | 172 MB | 2.6 | — | — | 0 |
| tarva-ts-node | 8,317 | 0 | 7.20 ms | 10.89 ms | 19.75 ms | 717 MB | 3.5 | — | — | 0 |
| seroni-ts-bun-aot | 12,830 | 0 | 5.10 ms | 7.25 ms | 9.55 ms | 164 MB | 2.9 | — | — | 0 |
| seroni-ts-node | 7,485 | 0 | 8.90 ms | 10.96 ms | 14.65 ms | 725 MB | 3.3 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 12,748 | 0 | 4.87 ms | 6.49 ms | 15.53 ms | 180 MB | 2.8 | — | — | 0 |
| tarva-ts-node | 6,193 | 0 | 10.55 ms | 14.24 ms | 23.62 ms | 739 MB | 3.3 | — | — | 0 |
| seroni-ts-bun-aot | 14,308 | 0 | 4.26 ms | 5.82 ms | 18.73 ms | 136 MB | 2.5 | — | — | 0 |
| seroni-ts-node | 7,144 | 0 | 8.90 ms | 10.88 ms | 19.59 ms | 753 MB | 3.3 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
