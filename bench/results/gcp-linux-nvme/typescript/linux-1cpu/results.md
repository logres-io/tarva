# Cross-framework benchmark results

Run 2026-12-24 07:35 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 157 MB | 76 ms | 71 ms | 6 MB | 30 MB | 42 MB | 76 MB | 4 / 5 | 1 | 16 | 106 MB | 49 MB |
| tarva-ts-node | 0.0 s | 91 MB | 150 ms | 149 ms | 19 MB | 70 MB | 191 MB | 244 MB | 7 / 7 | 1 | 16 | 111 MB | 201 MB |
| seroni-ts-bun-aot | 0.0 s | 158 MB | 80 ms | 86 ms | 7 MB | 32 MB | 40 MB | 75 MB | 4 / 4 | 1 | 16 | 107 MB | 48 MB |
| seroni-ts-node | 0.0 s | 91 MB | 165 ms | 171 ms | 21 MB | 67 MB | 196 MB | 250 MB | 7 / 7 | 1 | 16 | 111 MB | 206 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 90,195 | 0 | 676 µs | 816 µs | 1.34 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 81,579 | 0 | 760 µs | 930 µs | 960 µs | 29 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 73,366 | 0 | 846 µs | 880 µs | 1.26 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 30,639 | 0 | 1.65 ms | 6.42 ms | 12.81 ms | 183 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 90,253 | 0 | 687 µs | 716 µs | 1.08 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 78,894 | 0 | 786 µs | 950 µs | 990 µs | 29 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 72,393 | 0 | 860 µs | 890 µs | 1.28 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 29,948 | 0 | 1.68 ms | 6.65 ms | 13.18 ms | 183 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 86,838 | 0 | 714 µs | 742 µs | 1.10 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 78,856 | 0 | 791 µs | 829 µs | 1.05 ms | 36 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 71,268 | 0 | 870 µs | 910 µs | 1.30 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 29,626 | 0 | 1.70 ms | 6.57 ms | 13.01 ms | 183 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 29,266 | 0 | 2.10 ms | 2.67 ms | 3.23 ms | 24 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 11,034 | 0 | 5.37 ms | 6.55 ms | 17.38 ms | 173 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 25,103 | 0 | 2.50 ms | 2.88 ms | 3.83 ms | 26 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 8,033 | 0 | 7.17 ms | 11.07 ms | 30.89 ms | 188 MB | 1.0 | 0.1 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 4,755 | 0 | 13.02 ms | 17.97 ms | 23.97 ms | 37 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,363 | 0 | 24.71 ms | 35.32 ms | 54.39 ms | 186 MB | 1.0 | 0.2 | — | 0 |
| seroni-ts-bun-aot | 4,139 | 0 | 15.34 ms | 17.98 ms | 19.66 ms | 40 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,163 | 0 | 28.25 ms | 33.67 ms | 49.07 ms | 192 MB | 1.0 | 0.2 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 5,102 | 0 | 12.31 ms | 14.05 ms | 17.59 ms | 42 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 1,928 | 0 | 30.08 ms | 46.57 ms | 54.50 ms | 191 MB | 1.0 | 0.3 | — | 0 |
| seroni-ts-bun-aot | 6,498 | 0 | 9.51 ms | 11.23 ms | 14.82 ms | 38 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,156 | 0 | 27.59 ms | 38.35 ms | 62.15 ms | 196 MB | 1.0 | 0.2 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
