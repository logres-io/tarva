# Cross-framework benchmark results

Run 2026-12-23 17:50 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 714 ms | 690 ms | 152 MB | 176 MB | 357 MB | 382 MB | 28 / 32 | 1 | 16 | 157 MB | 365 MB |
| tarva-native-pgo | 0.0 s | 49 MB | 55 ms | 57 ms | 7 MB | 36 MB | 29 MB | 58 MB | 9 / 12 | 1 | 16 | 48 MB | 33 MB |
| tarva-ts-bun-aot | 0.0 s | 141 MB | 68 ms | 70 ms | 22 MB | 88 MB | 96 MB | 179 MB | 14 / 14 | 3 | 16 | 104 MB | 105 MB |
| tarva-ts-node | 0.0 s | 91 MB | 171 ms | 180 ms | 57 MB | 197 MB | 388 MB | 532 MB | 21 / 21 | 3 | 16 | 111 MB | 401 MB |
| tarva-ts-perry | 0.0 s | 51 MB | 85 ms | 77 ms | 64 MB | 139 MB | 206 MB | 289 MB | 15 / 15 | 3 | 16 | 51 MB | 211 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 731 ms | 714 ms | 155 MB | 179 MB | 408 MB | 432 MB | 29 / 32 | 1 | 16 | 159 MB | 414 MB |
| seroni-java-native-pgo | 0.0 s | 47 MB | 54 ms | 61 ms | 8 MB | 37 MB | 28 MB | 58 MB | 10 / 12 | 1 | 16 | 47 MB | 31 MB |
| seroni-go-heap | 0.0 s | 18 MB | 58 ms | 54 ms | 3 MB | 13 MB | 33 MB | 44 MB | 7 / 8 | 1 | 16 | 36 MB | 37 MB |
| seroni-rust | 0.0 s | 0 MB | 48 ms | 53 ms | 1 MB | 6 MB | 5 MB | 11 MB | 3 / 3 | 1 | 16 | 34 MB | 8 MB |
| seroni-ts-bun-aot | 0.0 s | 141 MB | 77 ms | 76 ms | 25 MB | 87 MB | 90 MB | 168 MB | 15 / 14 | 3 | 16 | 105 MB | 100 MB |
| seroni-ts-node | 0.0 s | 91 MB | 209 ms | 197 ms | 60 MB | 192 MB | 383 MB | 527 MB | 21 / 21 | 3 | 16 | 111 MB | 395 MB |
| laravel-rust | 0.0 s | 55 MB | 53 ms | 53 ms | 16 MB | 33 MB | 23 MB | 41 MB | 4 / 4 | 1 | 16 | 46 MB | 32 MB |
| laravel-go | 0.0 s | 47 MB | 50 ms | 50 ms | 3 MB | 22 MB | 47 MB | 70 MB | 7 / 8 | 1 | 16 | 49 MB | 51 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 111,436 | 0 | 561 µs | 733 µs | 2.91 ms | 298 MB | 2.0 | 1.1 | — | 0 |
| tarva-native-pgo | 109,909 | 0 | 569 µs | 767 µs | 1.49 ms | 15 MB | 1.9 | 1.3 | — | 0 |
| tarva-ts-bun-aot | 113,311 | 0 | 551 µs | 616 µs | 1.05 ms | 49 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 84,165 | 0 | 755 µs | 833 µs | 960 µs | 75 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 31,129 | 0 | 1.93 ms | 2.59 ms | 5.58 ms | 89 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 137,111 | 0 | 403 µs | 675 µs | 2.07 ms | 368 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 92,588 | 0 | 683 µs | 1.04 ms | 2.46 ms | 19 MB | 1.9 | 1.0 | — | 0 |
| seroni-go-heap | 97,477 | 0 | 636 µs | 1.33 ms | 2.28 ms | 21 MB | 2.0 | 0.0 | — | 0 |
| seroni-rust | 138,918 | 0 | 473 µs | 630 µs | 704 µs | 2 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 80,807 | 0 | 818 µs | 910 µs | 1.43 ms | 50 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 40,666 | 0 | 1.66 ms | 2.14 ms | 9.36 ms | 352 MB | 2.0 | — | — | 0 |
| laravel-rust | 103,113 | 0 | 632 µs | 840 µs | 940 µs | 18 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 74,601 | 0 | 823 µs | 6.96 ms | 27.19 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 114,709 | 0 | 581 µs | 716 µs | 1.09 ms | 292 MB | 2.0 | 1.1 | — | 0 |
| tarva-native-pgo | 103,945 | 0 | 599 µs | 843 µs | 1.81 ms | 15 MB | 1.9 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 109,286 | 0 | 634 µs | 718 µs | 1.14 ms | 39 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 82,774 | 0 | 774 µs | 822 µs | 1.01 ms | 75 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 30,560 | 0 | 1.97 ms | 2.63 ms | 5.64 ms | 87 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 139,406 | 0 | 410 µs | 683 µs | 1.02 ms | 372 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 89,977 | 0 | 709 µs | 1.09 ms | 2.55 ms | 19 MB | 1.9 | 0.9 | — | 0 |
| seroni-go-heap | 87,236 | 0 | 707 µs | 1.50 ms | 2.83 ms | 21 MB | 1.9 | 0.0 | — | 0 |
| seroni-rust | 138,001 | 0 | 474 µs | 634 µs | 707 µs | 2 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 79,901 | 0 | 778 µs | 826 µs | 1.37 ms | 40 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 40,131 | 0 | 1.64 ms | 2.28 ms | 9.31 ms | 353 MB | 2.0 | — | — | 0 |
| laravel-rust | 100,321 | 0 | 647 µs | 860 µs | 960 µs | 17 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 68,198 | 0 | 910 µs | 6.01 ms | 27.63 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 112,844 | 0 | 589 µs | 718 µs | 1.02 ms | 284 MB | 2.0 | 1.1 | — | 0 |
| tarva-native-pgo | 106,728 | 0 | 587 µs | 798 µs | 1.62 ms | 15 MB | 1.9 | 1.3 | — | 0 |
| tarva-ts-bun-aot | 92,123 | 0 | 789 µs | 880 µs | 1.28 ms | 44 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 81,041 | 0 | 860 µs | 930 µs | 1.13 ms | 76 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 28,789 | 0 | 2.08 ms | 2.88 ms | 5.91 ms | 87 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 141,704 | 0 | 401 µs | 669 µs | 860 µs | 364 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 91,404 | 0 | 693 µs | 1.07 ms | 2.50 ms | 19 MB | 1.9 | 0.9 | — | 0 |
| seroni-go-heap | 97,815 | 0 | 640 µs | 1.32 ms | 2.13 ms | 21 MB | 2.0 | 0.0 | — | 0 |
| seroni-rust | 129,706 | 0 | 502 µs | 676 µs | 751 µs | 2 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 77,326 | 0 | 806 µs | 860 µs | 1.41 ms | 44 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 39,967 | 0 | 1.49 ms | 2.24 ms | 9.21 ms | 353 MB | 2.0 | — | — | 0 |
| laravel-rust | 94,589 | 0 | 686 µs | 920 µs | 1.04 ms | 17 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 73,437 | 0 | 844 µs | 4.85 ms | 25.98 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 47,318 | 0 | 1.34 ms | 2.21 ms | 3.02 ms | 311 MB | 2.0 | 2.1 | — | 0 |
| tarva-native-pgo | 43,472 | 0 | 1.42 ms | 2.41 ms | 4.15 ms | 22 MB | 1.9 | 1.9 | — | 0 |
| tarva-ts-bun-aot | 41,572 | 0 | 1.50 ms | 1.78 ms | 2.45 ms | 58 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 19,920 | 0 | 3.10 ms | 3.47 ms | 10.13 ms | 360 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 5,179 | 0 | 11.95 ms | 13.45 ms | 22.11 ms | 132 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 42,471 | 0 | 1.50 ms | 2.58 ms | 3.71 ms | 392 MB | 2.0 | 2.2 | — | 0 |
| seroni-java-native-pgo | 36,324 | 0 | 1.73 ms | 2.90 ms | 4.73 ms | 26 MB | 1.9 | 2.2 | — | 0 |
| seroni-go-heap | 32,814 | 0 | 1.73 ms | 2.87 ms | 5.80 ms | 26 MB | 1.7 | 0.0 | — | 0 |
| seroni-rust | 40,813 | 0 | 1.57 ms | 1.68 ms | 1.76 ms | 4 MB | 2.0 | 0.1 | — | 0 |
| seroni-ts-bun-aot | 25,938 | 0 | 2.36 ms | 2.54 ms | 3.84 ms | 68 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 15,513 | 0 | 4.72 ms | 5.55 ms | 17.45 ms | 364 MB | 2.0 | — | — | 0 |
| laravel-rust | 31,744 | 0 | 2.02 ms | 2.29 ms | 2.47 ms | 20 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 28,257 | 0 | 1.94 ms | 4.59 ms | 8.38 ms | 33 MB | 1.8 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 11,777 | 0 | 5.83 ms | 7.95 ms | 12.13 ms | 354 MB | 2.0 | 6.5 | — | 0 |
| tarva-native-pgo | 9,507 | 0 | 6.79 ms | 10.02 ms | 13.97 ms | 29 MB | 1.9 | 6.6 | — | 0 |
| tarva-ts-bun-aot | 10,578 | 0 | 5.87 ms | 8.31 ms | 10.79 ms | 88 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 5,524 | 0 | 10.47 ms | 17.88 ms | 25.57 ms | 377 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 1,151 | 0 | 54.65 ms | 59.20 ms | 81.85 ms | 204 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 12,141 | 0 | 5.87 ms | 7.62 ms | 9.52 ms | 396 MB | 2.0 | 5.4 | — | 0 |
| seroni-java-native-pgo | 7,529 | 0 | 9.09 ms | 12.11 ms | 15.05 ms | 27 MB | 1.9 | 5.8 | — | 0 |
| seroni-go-heap | 9,148 | 0 | 6.13 ms | 9.75 ms | 13.57 ms | 33 MB | 1.7 | 0.1 | — | 0 |
| seroni-rust | 10,866 | 0 | 5.88 ms | 6.23 ms | 6.53 ms | 4 MB | 1.9 | 1.3 | — | 0 |
| seroni-ts-bun-aot | 6,679 | 0 | 9.45 ms | 11.25 ms | 13.66 ms | 90 MB | 1.9 | — | — | 0 |
| seroni-ts-node | 5,112 | 0 | 11.97 ms | 14.64 ms | 21.12 ms | 370 MB | 2.0 | — | — | 0 |
| laravel-rust | 8,975 | 0 | 7.07 ms | 7.44 ms | 11.44 ms | 23 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 6,403 | 0 | 9.31 ms | 15.72 ms | 23.12 ms | 47 MB | 1.9 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 14,142 | 0 | 4.91 ms | 5.73 ms | 8.97 ms | 357 MB | 2.0 | 7.6 | — | 0 |
| tarva-native-pgo | 13,707 | 0 | 4.71 ms | 6.23 ms | 8.98 ms | 26 MB | 1.8 | 8.0 | — | 0 |
| tarva-ts-bun-aot | 10,254 | 0 | 6.04 ms | 7.32 ms | 9.91 ms | 96 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 4,285 | 0 | 14.74 ms | 19.92 ms | 36.80 ms | 388 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 1,149 | 0 | 54.95 ms | 57.32 ms | 93.13 ms | 206 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 13,762 | 0 | 5.07 ms | 5.84 ms | 6.77 ms | 408 MB | 2.0 | 7.9 | — | 0 |
| seroni-java-native-pgo | 12,999 | 0 | 5.04 ms | 6.44 ms | 8.82 ms | 28 MB | 1.9 | 8.3 | — | 0 |
| seroni-go-heap | 9,226 | 0 | 6.83 ms | 8.92 ms | 11.47 ms | 30 MB | 1.2 | 0.3 | — | 0 |
| seroni-rust | 12,828 | 0 | 4.93 ms | 5.30 ms | 6.50 ms | 5 MB | 1.7 | 1.6 | — | 0 |
| seroni-ts-bun-aot | 7,364 | 0 | 9.07 ms | 11.19 ms | 14.92 ms | 89 MB | 1.8 | — | — | 0 |
| seroni-ts-node | 5,003 | 0 | 12.94 ms | 15.12 ms | 26.83 ms | 383 MB | 2.0 | — | — | 0 |
| laravel-rust | 8,050 | 0 | 7.93 ms | 8.34 ms | 8.71 ms | 22 MB | 2.0 | 0.2 | — | 0 |
| laravel-go | 7,615 | 0 | 7.64 ms | 14.15 ms | 21.96 ms | 42 MB | 1.6 | 0.1 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-default-jvm | Tarva 0.2.0, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 (min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=16048 MB, CICompilerCount=2 | Tarva Java on default Temurin 27 JVM (G1GC, no tuning flags, default min(cores,4) Vert.x event loops). |
| tarva-native-pgo | Tarva 0.2.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5.2.3 | `/app/tarva-bench -Xmx64m serve` |  | Tarva Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m. |
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| tarva-ts-perry | Tarva TS 0.2.0, Perry 0.5.1665 (LLVM), node:http, HTTP_WORKERS=auto, postgres.js 3.4 | `/app/tarva-ts-bench` |  | Experimental: Tarva TypeScript compiled to a native binary by Perry, on node:http + postgres.js (16-connection pool). |
| seroni-java-iouring | io.logres:seroni-* 0.15.0, Temurin 27.0.1, Vert.x 5 (io_uring, min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=16048 MB, CICompilerCount=2 | Seroni Java on Vert.x 5 io_uring + VirtualConnectionPool with full production middleware. |
| seroni-java-native-pgo | io.logres:seroni-* 0.15.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5 | `/app/seroni-java-bench -Xmx64m` |  | Seroni Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m, full production middleware. |
| seroni-go-heap | seroni.logres.io/go v0.15.0 (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (GOGC=400, GOMEMLIMIT=256MiB) and full production middleware. |
| seroni-rust | seroni-http/db 0.7.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full production middleware. |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock laravel new --rust app (mimalloc, Tokio). |
| laravel-go | go.laravel.com v0.3.0 (GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Stock laravel new --go app with matching Go heap tuning (GOGC=400, GOMEMLIMIT=256MiB). |
