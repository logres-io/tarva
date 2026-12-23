# Cross-framework benchmark results

Run 2026-12-23 18:53 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 749 ms | 750 ms | 105 MB | 133 MB | 941 MB | 969 MB | 32 / 38 | 1 | 16 | 158 MB | 948 MB |
| tarva-native-pgo | 0.0 s | 47 MB | 74 ms | 74 ms | 7 MB | 35 MB | 38 MB | 68 MB | 11 / 16 | 1 | 16 | 47 MB | 43 MB |
| tarva-ts-bun-aot | 0.0 s | 157 MB | 90 ms | 89 ms | 29 MB | 145 MB | 166 MB | 327 MB | 32 / 39 | 5 | 16 | 106 MB | 196 MB |
| tarva-ts-node | 0.0 s | 91 MB | 228 ms | 220 ms | 94 MB | 342 MB | 744 MB | 1001 MB | 35 / 35 | 5 | 16 | 111 MB | 775 MB |
| tarva-ts-perry | 0.0 s | 57 MB | 107 ms | 108 ms | 97 MB | 227 MB | 268 MB | 420 MB | 27 / 27 | 5 | 16 | 52 MB | 286 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 767 ms | 766 ms | 105 MB | 132 MB | 1078 MB | 1105 MB | 33 / 38 | 1 | 16 | 161 MB | 1128 MB |
| seroni-java-native-pgo | 0.0 s | 45 MB | 74 ms | 83 ms | 8 MB | 37 MB | 36 MB | 65 MB | 12 / 16 | 1 | 16 | 47 MB | 40 MB |
| seroni-go-heap | 0.0 s | 19 MB | 74 ms | 81 ms | 3 MB | 14 MB | 34 MB | 46 MB | 9 / 11 | 1 | 16 | 36 MB | 40 MB |
| seroni-rust | 0.0 s | 0 MB | 69 ms | 72 ms | 1 MB | 8 MB | 6 MB | 13 MB | 5 / 5 | 1 | 16 | 34 MB | 10 MB |
| seroni-ts-bun-aot | 0.0 s | 157 MB | 91 ms | 93 ms | 33 MB | 152 MB | 159 MB | 313 MB | 32 / 36 | 5 | 16 | 107 MB | 180 MB |
| seroni-ts-node | 0.0 s | 91 MB | 232 ms | 237 ms | 101 MB | 331 MB | 778 MB | 1037 MB | 35 / 35 | 5 | 16 | 111 MB | 811 MB |
| laravel-rust | 0.0 s | 57 MB | 66 ms | 69 ms | 16 MB | 35 MB | 27 MB | 48 MB | 6 / 6 | 1 | 16 | 45 MB | 38 MB |
| laravel-go | 0.0 s | 50 MB | 69 ms | 65 ms | 3 MB | 23 MB | 49 MB | 73 MB | 8 / 10 | 1 | 16 | 51 MB | 59 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 261,215 | 0 | 217 µs | 435 µs | 2.35 ms | 941 MB | 4.0 | 0.8 | — | 0 |
| tarva-native-pgo | 230,492 | 0 | 196 µs | 602 µs | 2.64 ms | 29 MB | 3.8 | 0.7 | — | 0 |
| tarva-ts-bun-aot | 358,032 | 0 | 164 µs | 266 µs | 784 µs | 79 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 312,416 | 0 | 176 µs | 304 µs | 734 µs | 114 MB | 3.9 | — | — | 0 |
| tarva-ts-perry | 58,188 | 0 | 990 µs | 1.35 ms | 4.84 ms | 143 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 259,660 | 0 | 221 µs | 382 µs | 2.63 ms | 1078 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 203,058 | 0 | 205 µs | 848 µs | 3.27 ms | 33 MB | 3.7 | 0.5 | — | 0 |
| seroni-go-heap | 225,328 | 0 | 262 µs | 607 µs | 1.14 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 284,198 | 0 | 222 µs | 315 µs | 390 µs | 3 MB | 3.9 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 289,605 | 0 | 200 µs | 322 µs | 835 µs | 90 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 114,867 | 0 | 410 µs | 3.28 ms | 10.58 ms | 713 MB | 3.9 | — | — | 0 |
| laravel-rust | 260,024 | 0 | 243 µs | 344 µs | 425 µs | 20 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 181,379 | 0 | 310 µs | 1.57 ms | 9.96 ms | 24 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 257,570 | 0 | 232 µs | 396 µs | 1.26 ms | 853 MB | 4.0 | 0.9 | — | 0 |
| tarva-native-pgo | 235,381 | 0 | 187 µs | 634 µs | 2.85 ms | 32 MB | 3.7 | 0.5 | — | 0 |
| tarva-ts-bun-aot | 350,896 | 0 | 166 µs | 270 µs | 864 µs | 67 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 309,118 | 0 | 188 µs | 304 µs | 464 µs | 115 MB | 4.0 | — | — | 0 |
| tarva-ts-perry | 57,228 | 0 | 1.01 ms | 1.33 ms | 4.86 ms | 142 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 252,327 | 0 | 228 µs | 403 µs | 2.19 ms | 860 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 200,222 | 0 | 202 µs | 945 µs | 3.25 ms | 33 MB | 3.7 | 0.4 | — | 0 |
| seroni-go-heap | 201,257 | 0 | 294 µs | 688 µs | 1.28 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 282,568 | 0 | 223 µs | 317 µs | 392 µs | 3 MB | 3.9 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 289,002 | 0 | 198 µs | 330 µs | 756 µs | 70 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 112,338 | 0 | 436 µs | 3.31 ms | 10.72 ms | 718 MB | 3.8 | — | — | 0 |
| laravel-rust | 255,104 | 0 | 248 µs | 351 µs | 434 µs | 19 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 160,876 | 0 | 346 µs | 1.83 ms | 10.95 ms | 26 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 264,603 | 0 | 222 µs | 390 µs | 1.53 ms | 721 MB | 4.0 | 0.8 | — | 0 |
| tarva-native-pgo | 232,915 | 0 | 192 µs | 650 µs | 2.93 ms | 30 MB | 3.8 | 0.6 | — | 0 |
| tarva-ts-bun-aot | 335,691 | 0 | 185 µs | 290 µs | 1.16 ms | 67 MB | 3.9 | — | — | 0 |
| tarva-ts-node | 304,636 | 0 | 188 µs | 319 µs | 544 µs | 118 MB | 4.0 | — | — | 0 |
| tarva-ts-perry | 52,718 | 0 | 1.09 ms | 1.61 ms | 5.01 ms | 143 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 255,294 | 0 | 228 µs | 378 µs | 2.19 ms | 743 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 198,905 | 0 | 205 µs | 905 µs | 3.17 ms | 33 MB | 3.7 | 0.5 | — | 0 |
| seroni-go-heap | 218,854 | 0 | 270 µs | 626 µs | 1.17 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 255,633 | 0 | 247 µs | 350 µs | 433 µs | 3 MB | 3.9 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 280,545 | 0 | 180 µs | 339 µs | 843 µs | 70 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 111,552 | 0 | 472 µs | 3.31 ms | 10.62 ms | 719 MB | 3.9 | — | — | 0 |
| laravel-rust | 242,202 | 0 | 262 µs | 370 µs | 456 µs | 19 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 178,078 | 0 | 312 µs | 1.73 ms | 10.47 ms | 23 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 93,145 | 0 | 610 µs | 1.36 ms | 2.53 ms | 665 MB | 3.9 | 1.9 | — | 0 |
| tarva-native-pgo | 80,739 | 0 | 709 µs | 1.54 ms | 3.71 ms | 34 MB | 3.7 | 1.6 | — | 0 |
| tarva-ts-bun-aot | 105,430 | 0 | 550 µs | 1.10 ms | 2.45 ms | 99 MB | 3.9 | — | — | 0 |
| tarva-ts-node | 39,357 | 0 | 1.46 ms | 2.49 ms | 8.21 ms | 706 MB | 3.7 | — | — | 0 |
| tarva-ts-perry | 6,551 | 0 | 9.54 ms | 11.64 ms | 14.65 ms | 174 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 84,069 | 0 | 660 µs | 1.57 ms | 3.10 ms | 759 MB | 3.9 | 1.9 | — | 0 |
| seroni-java-native-pgo | 65,033 | 0 | 865 µs | 2.10 ms | 4.58 ms | 34 MB | 3.6 | 1.6 | — | 0 |
| seroni-go-heap | 66,754 | 0 | 895 µs | 1.17 ms | 2.17 ms | 28 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 67,523 | 0 | 945 µs | 1.01 ms | 1.08 ms | 6 MB | 3.8 | 0.3 | — | 0 |
| seroni-ts-bun-aot | 47,418 | 0 | 1.27 ms | 2.02 ms | 3.28 ms | 116 MB | 3.5 | — | — | 0 |
| seroni-ts-node | 30,086 | 0 | 1.67 ms | 3.54 ms | 12.91 ms | 739 MB | 3.9 | — | — | 0 |
| laravel-rust | 66,250 | 0 | 960 µs | 1.10 ms | 1.23 ms | 22 MB | 3.9 | 0.1 | — | 0 |
| laravel-go | 58,865 | 0 | 935 µs | 2.17 ms | 4.02 ms | 37 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 16,884 | 0 | 3.54 ms | 6.05 ms | 8.38 ms | 686 MB | 3.5 | 7.8 | — | 0 |
| tarva-native-pgo | 12,200 | 0 | 5.14 ms | 8.89 ms | 12.32 ms | 38 MB | 3.1 | 6.7 | — | 0 |
| tarva-ts-bun-aot | 12,460 | 0 | 4.79 ms | 8.07 ms | 11.41 ms | 152 MB | 3.0 | — | — | 0 |
| tarva-ts-node | 7,164 | 0 | 8.22 ms | 14.60 ms | 26.54 ms | 717 MB | 3.6 | — | — | 0 |
| tarva-ts-perry | 1,607 | 0 | 38.96 ms | 45.98 ms | 61.65 ms | 263 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 17,209 | 0 | 4.00 ms | 4.61 ms | 5.38 ms | 762 MB | 3.5 | 7.6 | — | 0 |
| seroni-java-native-pgo | 10,496 | 0 | 6.33 ms | 9.19 ms | 11.06 ms | 36 MB | 3.1 | 6.0 | — | 0 |
| seroni-go-heap | 13,852 | 0 | 4.45 ms | 5.61 ms | 7.11 ms | 34 MB | 3.3 | 0.4 | — | 0 |
| seroni-rust | 14,967 | 0 | 4.23 ms | 4.64 ms | 5.11 ms | 6 MB | 3.5 | 3.2 | — | 0 |
| seroni-ts-bun-aot | 7,788 | 0 | 8.11 ms | 11.13 ms | 13.16 ms | 159 MB | 2.9 | — | — | 0 |
| seroni-ts-node | 6,980 | 0 | 8.62 ms | 13.95 ms | 17.42 ms | 753 MB | 3.4 | — | — | 0 |
| laravel-rust | 14,964 | 0 | 4.22 ms | 4.61 ms | 5.26 ms | 27 MB | 3.8 | 0.5 | — | 0 |
| laravel-go | 10,991 | 0 | 5.43 ms | 8.92 ms | 12.70 ms | 49 MB | 3.9 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 13,975 | 0 | 3.87 ms | 7.51 ms | 16.72 ms | 691 MB | 2.7 | 10.8 | — | 0 |
| tarva-native-pgo | 13,024 | 0 | 4.21 ms | 8.15 ms | 13.51 ms | 35 MB | 2.7 | 10.5 | — | 0 |
| tarva-ts-bun-aot | 11,714 | 0 | 5.16 ms | 7.96 ms | 13.23 ms | 166 MB | 2.6 | — | — | 0 |
| tarva-ts-node | 5,599 | 0 | 10.72 ms | 16.82 ms | 26.79 ms | 744 MB | 3.1 | — | — | 0 |
| tarva-ts-perry | 1,553 | 0 | 37.24 ms | 49.80 ms | 60.96 ms | 261 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 13,726 | 0 | 4.33 ms | 7.26 ms | 12.35 ms | 773 MB | 2.8 | 11.2 | — | 0 |
| seroni-java-native-pgo | 12,529 | 0 | 4.59 ms | 8.31 ms | 11.45 ms | 36 MB | 2.8 | 10.0 | — | 0 |
| seroni-go-heap | 13,111 | 0 | 4.30 ms | 7.00 ms | 9.80 ms | 32 MB | 2.6 | 2.4 | — | 0 |
| seroni-rust | 12,768 | 0 | 4.53 ms | 6.99 ms | 9.86 ms | 6 MB | 2.6 | 3.6 | — | 0 |
| seroni-ts-bun-aot | 7,482 | 0 | 8.51 ms | 11.21 ms | 14.70 ms | 135 MB | 2.3 | — | — | 0 |
| seroni-ts-node | 6,386 | 0 | 9.99 ms | 15.40 ms | 22.80 ms | 778 MB | 3.0 | — | — | 0 |
| laravel-rust | 11,935 | 0 | 4.89 ms | 7.29 ms | 16.46 ms | 25 MB | 3.4 | 1.0 | — | 0 |
| laravel-go | 11,243 | 0 | 5.21 ms | 9.53 ms | 17.26 ms | 42 MB | 3.1 | 0.8 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-default-jvm | Tarva 0.2.0, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 (min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=3 | Tarva Java on default Temurin 27 JVM (G1GC, no tuning flags, default min(cores,4) Vert.x event loops). |
| tarva-native-pgo | Tarva 0.2.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5.2.3 | `/app/tarva-bench -Xmx64m serve` |  | Tarva Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m. |
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| tarva-ts-perry | Tarva TS 0.2.0, Perry 0.5.1665 (LLVM), node:http, HTTP_WORKERS=auto, postgres.js 3.4 | `/app/tarva-ts-bench` |  | Experimental: Tarva TypeScript compiled to a native binary by Perry, on node:http + postgres.js (16-connection pool). |
| seroni-java-iouring | io.logres:seroni-* 0.15.0, Temurin 27.0.1, Vert.x 5 (io_uring, min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=3 | Seroni Java on Vert.x 5 io_uring + VirtualConnectionPool with full production middleware. |
| seroni-java-native-pgo | io.logres:seroni-* 0.15.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5 | `/app/seroni-java-bench -Xmx64m` |  | Seroni Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m, full production middleware. |
| seroni-go-heap | seroni.logres.io/go v0.15.0 (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (GOGC=400, GOMEMLIMIT=256MiB) and full production middleware. |
| seroni-rust | seroni-http/db 0.7.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full production middleware. |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock laravel new --rust app (mimalloc, Tokio). |
| laravel-go | go.laravel.com v0.3.0 (GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Stock laravel new --go app with matching Go heap tuning (GOGC=400, GOMEMLIMIT=256MiB). |
