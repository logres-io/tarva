# Cross-framework benchmark results

Run 2026-12-24 16:14 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 0.0 s | 141 MB | 57 ms | 54 ms | 8 MB | 29 MB | 48 MB | 78 MB | 4 / 4 | 1 | 16 | 104 MB | 53 MB |
| tarva-ts-node | 0.0 s | 91 MB | 113 ms | 118 ms | 19 MB | 68 MB | 193 MB | 244 MB | 7 / 7 | 1 | 16 | 111 MB | 201 MB |
| seroni-ts-bun-aot | 0.0 s | 142 MB | 62 ms | 68 ms | 10 MB | 32 MB | 43 MB | 76 MB | 4 / 5 | 1 | 16 | 105 MB | 54 MB |
| seroni-ts-node | 0.0 s | 91 MB | 128 ms | 128 ms | 21 MB | 66 MB | 180 MB | 230 MB | 7 / 7 | 1 | 16 | 111 MB | 187 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 46,101 | 0 | 1.36 ms | 1.43 ms | 1.77 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 40,741 | 0 | 1.55 ms | 1.73 ms | 1.77 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 39,702 | 0 | 1.58 ms | 1.64 ms | 1.98 ms | 23 MB | 1.0 | — | — | 0 |
| seroni-ts-node | 24,832 | 0 | 2.54 ms | 2.70 ms | 2.81 ms | 43 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 45,573 | 0 | 1.38 ms | 1.45 ms | 1.76 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 39,783 | 0 | 1.58 ms | 1.76 ms | 1.80 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 39,939 | 0 | 1.57 ms | 1.64 ms | 1.98 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 24,532 | 0 | 2.59 ms | 2.75 ms | 2.83 ms | 43 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 43,140 | 0 | 1.46 ms | 1.52 ms | 1.83 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 39,377 | 0 | 1.60 ms | 1.78 ms | 1.82 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 39,339 | 0 | 1.60 ms | 1.65 ms | 2.00 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 24,791 | 0 | 2.56 ms | 2.72 ms | 2.81 ms | 43 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 20,022 | 0 | 3.13 ms | 3.79 ms | 4.59 ms | 27 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 10,200 | 0 | 6.00 ms | 6.51 ms | 14.00 ms | 175 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 19,039 | 0 | 3.27 ms | 3.45 ms | 4.33 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 8,400 | 0 | 7.33 ms | 8.18 ms | 14.03 ms | 169 MB | 1.0 | 0.1 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 5,219 | 0 | 11.88 ms | 16.27 ms | 21.30 ms | 40 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,966 | 0 | 19.79 ms | 27.85 ms | 39.03 ms | 189 MB | 1.0 | 0.2 | — | 0 |
| seroni-ts-bun-aot | 4,543 | 0 | 13.94 ms | 16.48 ms | 17.87 ms | 43 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,619 | 0 | 23.60 ms | 27.10 ms | 37.99 ms | 177 MB | 1.0 | 0.2 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-ts-bun-aot | 5,072 | 0 | 12.28 ms | 13.64 ms | 17.40 ms | 48 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,250 | 0 | 26.17 ms | 38.10 ms | 53.62 ms | 193 MB | 1.0 | 0.3 | — | 0 |
| seroni-ts-bun-aot | 6,305 | 0 | 9.88 ms | 11.01 ms | 14.09 ms | 40 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,661 | 0 | 23.04 ms | 29.04 ms | 36.20 ms | 180 MB | 1.0 | 0.2 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
