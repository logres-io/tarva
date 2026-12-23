# Cross-framework benchmark results

Run 2026-12-23 17:01 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 16 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 636 ms | 642 ms | 165 MB | 189 MB | 398 MB | 423 MB | 33 / 38 | 1 | 17 | 157 MB | 405 MB |
| tarva-native-pgo | 0.0 s | 49 MB | 56 ms | 55 ms | 7 MB | 36 MB | 37 MB | 67 MB | 11 / 16 | 1 | 16 | 48 MB | 43 MB |
| tarva-ts-bun-aot | 0.0 s | 141 MB | 70 ms | 67 ms | 39 MB | 141 MB | 180 MB | 325 MB | 32 / 34 | 5 | 16 | 104 MB | 205 MB |
| tarva-ts-node | 0.0 s | 91 MB | 176 ms | 174 ms | 94 MB | 332 MB | 742 MB | 987 MB | 35 / 35 | 5 | 16 | 111 MB | 763 MB |
| tarva-ts-perry | 0.0 s | 51 MB | 81 ms | 83 ms | 96 MB | 220 MB | 284 MB | 425 MB | 27 / 27 | 5 | 16 | 51 MB | 295 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 664 ms | 662 ms | 169 MB | 193 MB | 418 MB | 442 MB | 33 / 38 | 1 | 16 | 159 MB | 431 MB |
| seroni-java-native-pgo | 0.0 s | 47 MB | 60 ms | 64 ms | 8 MB | 37 MB | 35 MB | 65 MB | 12 / 16 | 1 | 16 | 47 MB | 40 MB |
| seroni-go-heap | 0.0 s | 18 MB | 58 ms | 59 ms | 3 MB | 13 MB | 35 MB | 46 MB | 9 / 11 | 1 | 16 | 36 MB | 39 MB |
| seroni-rust | 0.0 s | 0 MB | 49 ms | 48 ms | 1 MB | 6 MB | 6 MB | 12 MB | 5 / 5 | 1 | 16 | 34 MB | 10 MB |
| seroni-ts-bun-aot | 0.0 s | 141 MB | 75 ms | 82 ms | 45 MB | 147 MB | 178 MB | 316 MB | 32 / 34 | 5 | 16 | 105 MB | 193 MB |
| seroni-ts-node | 0.0 s | 91 MB | 185 ms | 191 ms | 102 MB | 324 MB | 744 MB | 990 MB | 35 / 35 | 5 | 16 | 111 MB | 766 MB |
| laravel-rust | 0.0 s | 55 MB | 52 ms | 57 ms | 16 MB | 33 MB | 29 MB | 47 MB | 6 / 6 | 1 | 16 | 46 MB | 38 MB |
| laravel-go | 0.0 s | 47 MB | 56 ms | 57 ms | 3 MB | 23 MB | 49 MB | 74 MB | 8 / 11 | 1 | 16 | 49 MB | 61 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 246,225 | 0 | 210 µs | 452 µs | 1.28 ms | 344 MB | 4.0 | 0.7 | — | 0 |
| tarva-native-pgo | 216,566 | 0 | 220 µs | 562 µs | 2.19 ms | 27 MB | 3.7 | 0.9 | — | 0 |
| tarva-ts-bun-aot | 235,540 | 0 | 247 µs | 386 µs | 880 µs | 90 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 177,142 | 0 | 368 µs | 456 µs | 786 µs | 114 MB | 4.0 | — | — | 0 |
| tarva-ts-perry | 58,618 | 0 | 1.03 ms | 1.07 ms | 3.69 ms | 141 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 250,951 | 0 | 238 µs | 363 µs | 1.05 ms | 356 MB | 3.9 | 0.6 | — | 0 |
| seroni-java-native-pgo | 181,117 | 0 | 244 µs | 765 µs | 2.20 ms | 32 MB | 3.7 | 0.7 | — | 0 |
| seroni-go-heap | 195,252 | 0 | 306 µs | 696 µs | 1.27 ms | 21 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 262,143 | 0 | 240 µs | 344 µs | 427 µs | 3 MB | 3.8 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 167,955 | 0 | 354 µs | 490 µs | 1.04 ms | 104 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 82,006 | 0 | 698 µs | 1.40 ms | 8.14 ms | 676 MB | 4.0 | — | — | 0 |
| laravel-rust | 198,903 | 0 | 319 µs | 448 µs | 556 µs | 20 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 150,179 | 0 | 372 µs | 1.84 ms | 12.89 ms | 24 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 242,472 | 0 | 217 µs | 449 µs | 824 µs | 336 MB | 4.0 | 0.7 | — | 0 |
| tarva-native-pgo | 214,211 | 0 | 218 µs | 592 µs | 2.03 ms | 30 MB | 3.8 | 0.8 | — | 0 |
| tarva-ts-bun-aot | 230,234 | 0 | 254 µs | 348 µs | 855 µs | 77 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 169,783 | 0 | 342 µs | 510 µs | 774 µs | 115 MB | 4.0 | — | — | 0 |
| tarva-ts-perry | 57,064 | 0 | 1.05 ms | 1.09 ms | 3.93 ms | 142 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 247,892 | 0 | 241 µs | 384 µs | 950 µs | 361 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 176,743 | 0 | 242 µs | 812 µs | 2.26 ms | 32 MB | 3.7 | 0.6 | — | 0 |
| seroni-go-heap | 174,016 | 0 | 345 µs | 794 µs | 1.47 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 259,286 | 0 | 242 µs | 348 µs | 430 µs | 3 MB | 3.8 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 165,290 | 0 | 378 µs | 456 µs | 1.05 ms | 77 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 81,410 | 0 | 651 µs | 1.31 ms | 8.19 ms | 678 MB | 4.0 | — | — | 0 |
| laravel-rust | 195,433 | 0 | 324 µs | 455 µs | 566 µs | 20 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 137,999 | 0 | 415 µs | 2.00 ms | 13.10 ms | 23 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 249,859 | 0 | 202 µs | 437 µs | 803 µs | 337 MB | 4.0 | 0.7 | — | 0 |
| tarva-native-pgo | 215,176 | 0 | 220 µs | 576 µs | 2.10 ms | 27 MB | 3.7 | 0.9 | — | 0 |
| tarva-ts-bun-aot | 190,387 | 0 | 302 µs | 452 µs | 930 µs | 80 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 166,942 | 0 | 348 µs | 522 µs | 801 µs | 115 MB | 4.0 | — | — | 0 |
| tarva-ts-perry | 54,303 | 0 | 1.11 ms | 1.15 ms | 3.77 ms | 141 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 248,680 | 0 | 244 µs | 366 µs | 849 µs | 364 MB | 3.9 | 0.6 | — | 0 |
| seroni-java-native-pgo | 177,958 | 0 | 244 µs | 786 µs | 2.23 ms | 33 MB | 3.7 | 0.7 | — | 0 |
| seroni-go-heap | 192,960 | 0 | 310 µs | 707 µs | 1.30 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 241,607 | 0 | 262 µs | 372 µs | 460 µs | 3 MB | 3.8 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 161,365 | 0 | 409 µs | 556 µs | 1.11 ms | 80 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 80,327 | 0 | 710 µs | 1.40 ms | 8.15 ms | 678 MB | 4.0 | — | — | 0 |
| laravel-rust | 182,829 | 0 | 348 µs | 487 µs | 602 µs | 19 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 148,841 | 0 | 376 µs | 1.70 ms | 12.43 ms | 23 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 88,123 | 0 | 672 µs | 1.29 ms | 2.02 ms | 379 MB | 3.9 | 2.0 | — | 0 |
| tarva-native-pgo | 81,592 | 0 | 732 µs | 1.35 ms | 3.15 ms | 34 MB | 3.6 | 1.8 | — | 0 |
| tarva-ts-bun-aot | 83,890 | 0 | 692 µs | 1.05 ms | 1.82 ms | 105 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 35,292 | 0 | 1.61 ms | 2.38 ms | 6.46 ms | 701 MB | 3.7 | — | — | 0 |
| tarva-ts-perry | 8,961 | 0 | 6.92 ms | 7.99 ms | 10.01 ms | 177 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 78,144 | 0 | 677 µs | 1.76 ms | 3.24 ms | 402 MB | 4.0 | 2.2 | — | 0 |
| seroni-java-native-pgo | 64,800 | 0 | 875 µs | 2.02 ms | 3.99 ms | 34 MB | 3.6 | 1.8 | — | 0 |
| seroni-go-heap | 68,340 | 0 | 875 µs | 1.14 ms | 2.03 ms | 28 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 74,989 | 0 | 844 µs | 910 µs | 1.01 ms | 6 MB | 3.8 | 0.3 | — | 0 |
| seroni-ts-bun-aot | 40,929 | 0 | 1.50 ms | 2.24 ms | 3.63 ms | 125 MB | 3.3 | — | — | 0 |
| seroni-ts-node | 28,217 | 0 | 2.27 ms | 3.03 ms | 12.20 ms | 697 MB | 3.9 | — | — | 0 |
| laravel-rust | 58,725 | 0 | 1.08 ms | 1.23 ms | 1.35 ms | 23 MB | 3.9 | 0.1 | — | 0 |
| laravel-go | 57,692 | 0 | 955 µs | 2.19 ms | 3.97 ms | 35 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 15,973 | 0 | 3.65 ms | 6.24 ms | 8.72 ms | 387 MB | 3.5 | 9.5 | — | 0 |
| tarva-native-pgo | 12,536 | 0 | 4.88 ms | 8.23 ms | 11.39 ms | 37 MB | 3.0 | 8.5 | — | 0 |
| tarva-ts-bun-aot | 12,515 | 0 | 4.92 ms | 7.12 ms | 9.28 ms | 161 MB | 2.6 | — | — | 0 |
| tarva-ts-node | 8,335 | 0 | 7.29 ms | 10.96 ms | 19.27 ms | 718 MB | 3.4 | — | — | 0 |
| tarva-ts-perry | 2,055 | 0 | 30.63 ms | 33.57 ms | 52.20 ms | 266 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 16,051 | 0 | 4.30 ms | 4.83 ms | 5.55 ms | 415 MB | 3.4 | 8.7 | — | 0 |
| seroni-java-native-pgo | 11,316 | 0 | 5.92 ms | 8.14 ms | 9.03 ms | 35 MB | 3.1 | 6.6 | — | 0 |
| seroni-go-heap | 14,981 | 0 | 4.12 ms | 5.04 ms | 5.88 ms | 35 MB | 3.1 | 1.3 | — | 0 |
| seroni-rust | 14,988 | 0 | 4.23 ms | 4.58 ms | 5.15 ms | 6 MB | 2.9 | 3.6 | — | 0 |
| seroni-ts-bun-aot | 8,061 | 0 | 7.62 ms | 11.39 ms | 13.47 ms | 178 MB | 2.6 | — | — | 0 |
| seroni-ts-node | 7,547 | 0 | 8.83 ms | 10.51 ms | 13.99 ms | 715 MB | 3.2 | — | — | 0 |
| laravel-rust | 15,122 | 0 | 4.20 ms | 4.49 ms | 5.16 ms | 29 MB | 3.6 | 1.0 | — | 0 |
| laravel-go | 12,235 | 0 | 4.89 ms | 8.04 ms | 11.52 ms | 49 MB | 3.7 | 0.3 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 15,333 | 0 | 3.96 ms | 6.75 ms | 19.21 ms | 398 MB | 3.1 | 11.5 | — | 0 |
| tarva-native-pgo | 14,513 | 0 | 4.01 ms | 6.94 ms | 9.63 ms | 34 MB | 2.9 | 12.5 | — | 0 |
| tarva-ts-bun-aot | 13,042 | 0 | 4.71 ms | 6.39 ms | 16.20 ms | 180 MB | 2.8 | — | — | 0 |
| tarva-ts-node | 6,220 | 0 | 9.91 ms | 13.29 ms | 21.30 ms | 742 MB | 3.2 | — | — | 0 |
| tarva-ts-perry | 1,915 | 0 | 33.01 ms | 34.95 ms | 48.84 ms | 284 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 15,276 | 0 | 4.38 ms | 4.92 ms | 18.10 ms | 415 MB | 3.2 | 11.9 | — | 0 |
| seroni-java-native-pgo | 14,156 | 0 | 4.45 ms | 5.75 ms | 8.09 ms | 35 MB | 3.0 | 11.7 | — | 0 |
| seroni-go-heap | 14,886 | 0 | 4.22 ms | 4.75 ms | 5.67 ms | 32 MB | 2.6 | 3.6 | — | 0 |
| seroni-rust | 13,384 | 0 | 4.73 ms | 5.08 ms | 6.29 ms | 6 MB | 2.2 | 5.8 | — | 0 |
| seroni-ts-bun-aot | 8,254 | 0 | 7.64 ms | 9.69 ms | 11.73 ms | 155 MB | 2.3 | — | — | 0 |
| seroni-ts-node | 7,124 | 0 | 8.28 ms | 12.66 ms | 20.82 ms | 744 MB | 3.2 | — | — | 0 |
| laravel-rust | 13,708 | 0 | 4.58 ms | 4.92 ms | 17.77 ms | 26 MB | 3.7 | 1.2 | — | 0 |
| laravel-go | 13,631 | 0 | 4.34 ms | 7.49 ms | 17.36 ms | 44 MB | 3.1 | 1.1 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-default-jvm | Tarva 0.2.0, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 (min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=16048 MB, CICompilerCount=3 | Tarva Java on default Temurin 27 JVM (G1GC, no tuning flags, default min(cores,4) Vert.x event loops). |
| tarva-native-pgo | Tarva 0.2.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5.2.3 | `/app/tarva-bench -Xmx64m serve` |  | Tarva Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m. |
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| tarva-ts-perry | Tarva TS 0.2.0, Perry 0.5.1665 (LLVM), node:http, HTTP_WORKERS=auto, postgres.js 3.4 | `/app/tarva-ts-bench` |  | Experimental: Tarva TypeScript compiled to a native binary by Perry, on node:http + postgres.js (16-connection pool). |
| seroni-java-iouring | io.logres:seroni-* 0.15.0, Temurin 27.0.1, Vert.x 5 (io_uring, min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=16048 MB, CICompilerCount=3 | Seroni Java on Vert.x 5 io_uring + VirtualConnectionPool with full production middleware. |
| seroni-java-native-pgo | io.logres:seroni-* 0.15.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5 | `/app/seroni-java-bench -Xmx64m` |  | Seroni Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m, full production middleware. |
| seroni-go-heap | seroni.logres.io/go v0.15.0 (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (GOGC=400, GOMEMLIMIT=256MiB) and full production middleware. |
| seroni-rust | seroni-http/db 0.7.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full production middleware. |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock laravel new --rust app (mimalloc, Tokio). |
| laravel-go | go.laravel.com v0.3.0 (GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Stock laravel new --go app with matching Go heap tuning (GOGC=400, GOMEMLIMIT=256MiB). |
