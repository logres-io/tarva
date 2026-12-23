# Cross-framework benchmark results

Run 2026-12-23 18:15 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 1241 ms | 1256 ms | 149 MB | 173 MB | 340 MB | 364 MB | 26 / 29 | 1 | 16 | 157 MB | 347 MB |
| tarva-native-pgo | 0.0 s | 49 MB | 58 ms | 58 ms | 7 MB | 36 MB | 24 MB | 54 MB | 8 / 10 | 1 | 16 | 48 MB | 28 MB |
| tarva-ts-bun-aot | 0.0 s | 141 MB | 57 ms | 59 ms | 8 MB | 30 MB | 47 MB | 78 MB | 4 / 5 | 1 | 16 | 104 MB | 55 MB |
| tarva-ts-node | 0.0 s | 91 MB | 119 ms | 121 ms | 19 MB | 68 MB | 192 MB | 243 MB | 7 / 7 | 1 | 16 | 111 MB | 199 MB |
| tarva-ts-perry | 0.0 s | 51 MB | 62 ms | 61 ms | 15 MB | 42 MB | 101 MB | 131 MB | 2 / 2 | 1 | 16 | 51 MB | 105 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 1289 ms | 1280 ms | 144 MB | 168 MB | 524 MB | 548 MB | 27 / 29 | 1 | 16 | 159 MB | 530 MB |
| seroni-java-native-pgo | 0.0 s | 47 MB | 59 ms | 61 ms | 8 MB | 37 MB | 22 MB | 52 MB | 9 / 10 | 1 | 16 | 47 MB | 26 MB |
| seroni-go-heap | 0.0 s | 18 MB | 57 ms | 52 ms | 2 MB | 13 MB | 31 MB | 41 MB | 6 / 6 | 1 | 16 | 36 MB | 34 MB |
| seroni-rust | 0.0 s | 0 MB | 51 ms | 49 ms | 1 MB | 6 MB | 4 MB | 10 MB | 2 / 2 | 1 | 16 | 34 MB | 7 MB |
| seroni-ts-bun-aot | 0.0 s | 141 MB | 68 ms | 70 ms | 8 MB | 31 MB | 48 MB | 78 MB | 4 / 5 | 1 | 16 | 105 MB | 58 MB |
| seroni-ts-node | 0.0 s | 91 MB | 135 ms | 138 ms | 21 MB | 66 MB | 189 MB | 240 MB | 7 / 7 | 1 | 16 | 111 MB | 196 MB |
| laravel-rust | 0.0 s | 55 MB | 53 ms | 44 ms | 16 MB | 33 MB | 22 MB | 40 MB | 3 / 3 | 1 | 16 | 46 MB | 28 MB |
| laravel-go | 0.0 s | 47 MB | 56 ms | 53 ms | 3 MB | 22 MB | 41 MB | 63 MB | 6 / 6 | 1 | 16 | 49 MB | 44 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 54,664 | 0 | 1.13 ms | 1.59 ms | 4.67 ms | 305 MB | 1.0 | 1.3 | — | 0 |
| tarva-native-pgo | 58,073 | 0 | 1.06 ms | 1.20 ms | 2.11 ms | 11 MB | 1.0 | 1.9 | — | 0 |
| tarva-ts-bun-aot | 50,129 | 0 | 1.25 ms | 1.34 ms | 1.74 ms | 21 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 41,051 | 0 | 1.54 ms | 1.71 ms | 1.76 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 16,232 | 0 | 3.69 ms | 4.68 ms | 8.35 ms | 32 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 68,490 | 0 | 850 µs | 1.25 ms | 4.35 ms | 524 MB | 1.0 | 0.7 | — | 0 |
| seroni-java-native-pgo | 47,304 | 0 | 1.31 ms | 1.75 ms | 2.82 ms | 11 MB | 1.0 | 1.5 | — | 0 |
| seroni-go-heap | 54,458 | 0 | 1.18 ms | 2.06 ms | 2.55 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 71,781 | 0 | 910 µs | 940 µs | 970 µs | 2 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 39,030 | 0 | 1.60 ms | 1.67 ms | 2.17 ms | 21 MB | 1.0 | — | — | 0 |
| seroni-ts-node | 19,951 | 0 | 2.87 ms | 4.48 ms | 11.93 ms | 173 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 54,155 | 0 | 1.20 ms | 1.24 ms | 1.27 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 38,439 | 0 | 1.61 ms | 1.68 ms | 3.29 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 56,634 | 0 | 1.11 ms | 1.48 ms | 1.87 ms | 294 MB | 1.0 | 1.3 | — | 0 |
| tarva-native-pgo | 55,315 | 0 | 1.12 ms | 1.38 ms | 2.25 ms | 11 MB | 1.0 | 1.8 | — | 0 |
| tarva-ts-bun-aot | 49,313 | 0 | 1.28 ms | 1.37 ms | 1.72 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 39,712 | 0 | 1.59 ms | 1.77 ms | 1.82 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 15,904 | 0 | 3.77 ms | 4.74 ms | 8.47 ms | 33 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 71,788 | 0 | 850 µs | 1.12 ms | 1.85 ms | 490 MB | 1.0 | 0.8 | — | 0 |
| seroni-java-native-pgo | 46,522 | 0 | 1.34 ms | 1.81 ms | 2.83 ms | 11 MB | 1.0 | 1.3 | — | 0 |
| seroni-go-heap | 48,749 | 0 | 1.31 ms | 2.30 ms | 2.93 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 72,220 | 0 | 900 µs | 940 µs | 970 µs | 2 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 39,688 | 0 | 1.58 ms | 1.65 ms | 2.13 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 19,828 | 0 | 2.89 ms | 4.25 ms | 12.02 ms | 173 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 51,989 | 0 | 1.25 ms | 1.30 ms | 1.34 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 35,262 | 0 | 1.75 ms | 1.82 ms | 3.44 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 57,134 | 0 | 1.10 ms | 1.46 ms | 1.85 ms | 290 MB | 1.0 | 1.3 | — | 0 |
| tarva-native-pgo | 56,691 | 0 | 1.09 ms | 1.29 ms | 2.15 ms | 11 MB | 1.0 | 1.8 | — | 0 |
| tarva-ts-bun-aot | 44,683 | 0 | 1.41 ms | 1.47 ms | 1.88 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 39,627 | 0 | 1.59 ms | 1.78 ms | 1.82 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 15,139 | 0 | 3.96 ms | 5.08 ms | 8.75 ms | 33 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 71,908 | 0 | 850 µs | 1.12 ms | 1.48 ms | 450 MB | 1.0 | 0.8 | — | 0 |
| seroni-java-native-pgo | 47,186 | 0 | 1.32 ms | 1.78 ms | 2.86 ms | 11 MB | 1.0 | 1.3 | — | 0 |
| seroni-go-heap | 53,385 | 0 | 1.21 ms | 2.10 ms | 2.65 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 68,669 | 0 | 940 µs | 990 µs | 1.01 ms | 2 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 36,984 | 0 | 1.70 ms | 1.76 ms | 2.21 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 19,567 | 0 | 2.93 ms | 4.25 ms | 12.20 ms | 173 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 51,534 | 0 | 1.26 ms | 1.30 ms | 1.34 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 37,393 | 0 | 1.65 ms | 1.72 ms | 3.35 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 23,939 | 0 | 2.66 ms | 2.83 ms | 4.01 ms | 323 MB | 1.0 | 3.4 | — | 0 |
| tarva-native-pgo | 22,015 | 0 | 2.78 ms | 3.46 ms | 5.21 ms | 13 MB | 1.0 | 3.3 | — | 0 |
| tarva-ts-bun-aot | 20,789 | 0 | 3.00 ms | 3.78 ms | 4.63 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 10,622 | 0 | 5.70 ms | 6.35 ms | 14.34 ms | 174 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 3,117 | 0 | 20.30 ms | 22.80 ms | 31.15 ms | 42 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 24,554 | 0 | 2.56 ms | 2.87 ms | 3.31 ms | 464 MB | 1.0 | 2.7 | — | 0 |
| seroni-java-native-pgo | 18,651 | 0 | 3.26 ms | 4.13 ms | 6.00 ms | 16 MB | 1.0 | 3.5 | — | 0 |
| seroni-go-heap | 21,112 | 0 | 2.86 ms | 3.66 ms | 5.75 ms | 25 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 24,365 | 0 | 2.63 ms | 2.76 ms | 2.88 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 13,268 | 0 | 4.66 ms | 5.91 ms | 6.55 ms | 35 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 8,415 | 0 | 7.17 ms | 7.99 ms | 17.78 ms | 179 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 19,702 | 0 | 3.31 ms | 3.40 ms | 3.46 ms | 17 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 17,383 | 0 | 3.17 ms | 6.54 ms | 11.25 ms | 30 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 6,223 | 0 | 10.23 ms | 11.19 ms | 12.84 ms | 337 MB | 1.0 | 7.7 | — | 0 |
| tarva-native-pgo | 5,224 | 0 | 11.96 ms | 14.41 ms | 16.42 ms | 24 MB | 1.0 | 7.9 | — | 0 |
| tarva-ts-bun-aot | 5,189 | 0 | 11.88 ms | 16.74 ms | 21.98 ms | 42 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,988 | 0 | 19.65 ms | 27.80 ms | 37.67 ms | 187 MB | 1.0 | 0.2 | — | 0 |
| tarva-ts-perry | 615 | 0 | 101.73 ms | 111.98 ms | 137.10 ms | 101 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 6,733 | 0 | 9.36 ms | 10.19 ms | 16.46 ms | 467 MB | 1.0 | 5.9 | — | 0 |
| seroni-java-native-pgo | 4,132 | 0 | 15.37 ms | 17.32 ms | 19.02 ms | 22 MB | 1.0 | 7.9 | — | 0 |
| seroni-go-heap | 5,591 | 0 | 11.06 ms | 14.02 ms | 15.61 ms | 31 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 7,654 | 0 | 8.38 ms | 8.65 ms | 8.85 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 3,426 | 0 | 18.69 ms | 21.48 ms | 22.84 ms | 48 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,621 | 0 | 23.33 ms | 27.56 ms | 40.82 ms | 186 MB | 1.0 | 0.2 | — | 0 |
| laravel-rust | 5,042 | 0 | 12.74 ms | 13.24 ms | 13.83 ms | 22 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 3,585 | 0 | 16.87 ms | 26.95 ms | 38.12 ms | 41 MB | 1.0 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 7,821 | 0 | 8.09 ms | 8.93 ms | 14.44 ms | 340 MB | 1.0 | 7.3 | — | 0 |
| tarva-native-pgo | 7,712 | 0 | 8.12 ms | 9.66 ms | 11.45 ms | 16 MB | 1.0 | 7.1 | — | 0 |
| tarva-ts-bun-aot | 5,226 | 0 | 11.91 ms | 13.39 ms | 17.06 ms | 47 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,318 | 0 | 25.27 ms | 37.95 ms | 44.57 ms | 192 MB | 1.0 | 0.3 | — | 0 |
| tarva-ts-perry | 662 | 0 | 94.97 ms | 98.98 ms | 133.61 ms | 96 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 8,184 | 0 | 7.88 ms | 9.16 ms | 12.96 ms | 480 MB | 1.0 | 7.6 | — | 0 |
| seroni-java-native-pgo | 7,117 | 0 | 8.80 ms | 10.72 ms | 13.07 ms | 21 MB | 1.0 | 8.4 | — | 0 |
| seroni-go-heap | 7,982 | 0 | 7.74 ms | 9.16 ms | 11.52 ms | 27 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 8,244 | 0 | 7.77 ms | 8.05 ms | 8.32 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 4,124 | 0 | 15.14 ms | 16.99 ms | 20.28 ms | 46 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,563 | 0 | 23.20 ms | 32.16 ms | 47.70 ms | 189 MB | 1.0 | 0.2 | — | 0 |
| laravel-rust | 4,628 | 0 | 13.81 ms | 14.48 ms | 15.06 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 4,916 | 0 | 12.12 ms | 20.61 ms | 30.75 ms | 39 MB | 1.0 | 0.1 | — | 0 |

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
