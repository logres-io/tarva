# Cross-framework benchmark results

Run 2026-12-15 07:19 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1021-gcp, 22 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 2 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 741 ms | 736 ms | 104 MB | 131 MB | 997 MB | 1024 MB | 32 / 38 | 1 | 16 | 158 MB | 1004 MB |
| tarva-native-pgo | 0.0 s | 47 MB | 71 ms | 75 ms | 7 MB | 36 MB | 38 MB | 69 MB | 11 / 16 | 1 | 16 | 47 MB | 43 MB |
| tarva-ts-bun-aot | 0.0 s | 107 MB | 89 ms | 87 ms | 28 MB | 180 MB | 139 MB | 331 MB | 36 / 41 | 5 | 16 | 78 MB | 180 MB |
| tarva-ts-node | 0.0 s | 91 MB | 216 ms | 208 ms | 89 MB | 318 MB | 775 MB | 1033 MB | 35 / 35 | 5 | 16 | 114 MB | 806 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 757 ms | 762 ms | 106 MB | 133 MB | 1034 MB | 1061 MB | 33 / 38 | 1 | 16 | 161 MB | 1074 MB |
| seroni-java-native-pgo | 0.0 s | 45 MB | 74 ms | 82 ms | 8 MB | 36 MB | 36 MB | 65 MB | 12 / 16 | 1 | 16 | 47 MB | 40 MB |
| seroni-go-heap | 0.0 s | 19 MB | 76 ms | 82 ms | 3 MB | 14 MB | 34 MB | 46 MB | 9 / 11 | 1 | 16 | 36 MB | 42 MB |
| seroni-rust | 0.0 s | 0 MB | 68 ms | 74 ms | 1 MB | 8 MB | 6 MB | 13 MB | 5 / 5 | 1 | 16 | 35 MB | 10 MB |
| seroni-ts-bun-aot | 0.0 s | 107 MB | 89 ms | 92 ms | 27 MB | 178 MB | 117 MB | 301 MB | 35 / 40 | 5 | 16 | 78 MB | 135 MB |
| seroni-ts-node | 0.0 s | 91 MB | 220 ms | 225 ms | 98 MB | 327 MB | 742 MB | 1000 MB | 35 / 35 | 5 | 16 | 114 MB | 773 MB |
| laravel-rust | 0.0 s | 57 MB | 68 ms | 66 ms | 16 MB | 35 MB | 26 MB | 47 MB | 6 / 6 | 1 | 16 | 45 MB | 38 MB |
| laravel-go | 0.0 s | 50 MB | 66 ms | 63 ms | 3 MB | 23 MB | 49 MB | 73 MB | 8 / 11 | 1 | 16 | 51 MB | 57 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 256,362 | 0 | 223 µs | 432 µs | 2.48 ms | 997 MB | 4.0 | 0.8 | — | 0 |
| tarva-native-pgo | 218,102 | 0 | 212 µs | 600 µs | 2.60 ms | 30 MB | 3.8 | 0.8 | — | 0 |
| tarva-ts-bun-aot | 335,601 | 0 | 172 µs | 298 µs | 828 µs | 73 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 318,143 | 0 | 184 µs | 299 µs | 695 µs | 108 MB | 3.9 | — | — | 0 |
| seroni-java-iouring | 254,692 | 0 | 222 µs | 410 µs | 2.90 ms | 1034 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 201,509 | 0 | 204 µs | 865 µs | 3.21 ms | 32 MB | 3.7 | 0.5 | — | 0 |
| seroni-go-heap | 224,076 | 0 | 264 µs | 612 µs | 1.18 ms | 21 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 311,880 | 0 | 200 µs | 288 µs | 358 µs | 3 MB | 3.8 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 288,254 | 0 | 199 µs | 302 µs | 673 µs | 72 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 190,381 | 0 | 326 µs | 464 µs | 722 µs | 144 MB | 4.0 | — | — | 0 |
| laravel-rust | 260,093 | 0 | 243 µs | 344 µs | 424 µs | 20 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 181,376 | 0 | 308 µs | 1.68 ms | 10.22 ms | 24 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 255,988 | 0 | 232 µs | 414 µs | 1.64 ms | 925 MB | 3.9 | 0.8 | — | 0 |
| tarva-native-pgo | 225,492 | 0 | 198 µs | 634 µs | 2.75 ms | 32 MB | 3.8 | 0.6 | — | 0 |
| tarva-ts-bun-aot | 332,300 | 0 | 184 µs | 266 µs | 676 µs | 69 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 312,982 | 0 | 193 µs | 296 µs | 492 µs | 108 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 247,391 | 0 | 231 µs | 414 µs | 2.09 ms | 865 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 199,878 | 0 | 201 µs | 965 µs | 3.27 ms | 33 MB | 3.7 | 0.4 | — | 0 |
| seroni-go-heap | 201,443 | 0 | 294 µs | 682 µs | 1.23 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 308,961 | 0 | 202 µs | 291 µs | 365 µs | 3 MB | 3.8 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 284,718 | 0 | 218 µs | 307 µs | 702 µs | 68 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 187,222 | 0 | 318 µs | 474 µs | 756 µs | 144 MB | 4.0 | — | — | 0 |
| laravel-rust | 256,558 | 0 | 246 µs | 350 µs | 432 µs | 19 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 161,152 | 0 | 347 µs | 2.02 ms | 11.40 ms | 23 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 261,940 | 0 | 224 µs | 392 µs | 1.46 ms | 792 MB | 4.0 | 0.8 | — | 0 |
| tarva-native-pgo | 222,492 | 0 | 201 µs | 680 µs | 2.94 ms | 31 MB | 3.8 | 0.6 | — | 0 |
| tarva-ts-bun-aot | 322,991 | 0 | 185 µs | 283 µs | 687 µs | 70 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 309,284 | 0 | 186 µs | 304 µs | 462 µs | 109 MB | 4.0 | — | — | 0 |
| seroni-java-iouring | 250,417 | 0 | 230 µs | 395 µs | 2.27 ms | 756 MB | 3.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 197,607 | 0 | 206 µs | 905 µs | 3.10 ms | 33 MB | 3.7 | 0.5 | — | 0 |
| seroni-go-heap | 217,736 | 0 | 272 µs | 630 µs | 1.18 ms | 22 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 292,200 | 0 | 215 µs | 307 µs | 379 µs | 3 MB | 3.9 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 280,227 | 0 | 209 µs | 316 µs | 672 µs | 69 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 183,199 | 0 | 348 µs | 471 µs | 742 µs | 145 MB | 4.0 | — | — | 0 |
| laravel-rust | 242,718 | 0 | 260 µs | 370 µs | 458 µs | 19 MB | 3.9 | 0.0 | — | 0 |
| laravel-go | 177,408 | 0 | 315 µs | 1.71 ms | 10.21 ms | 23 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 93,660 | 0 | 610 µs | 1.33 ms | 2.44 ms | 707 MB | 3.9 | 1.9 | — | 0 |
| tarva-native-pgo | 78,518 | 0 | 730 µs | 1.56 ms | 3.73 ms | 34 MB | 3.7 | 1.5 | — | 0 |
| tarva-ts-bun-aot | 104,750 | 0 | 542 µs | 935 µs | 1.89 ms | 87 MB | 4.0 | — | — | 0 |
| tarva-ts-node | 37,326 | 0 | 1.55 ms | 2.76 ms | 11.76 ms | 703 MB | 3.8 | — | — | 0 |
| seroni-java-iouring | 82,361 | 0 | 675 µs | 1.60 ms | 3.12 ms | 757 MB | 3.9 | 1.9 | — | 0 |
| seroni-java-native-pgo | 64,491 | 0 | 870 µs | 2.14 ms | 4.58 ms | 34 MB | 3.6 | 1.7 | — | 0 |
| seroni-go-heap | 67,682 | 0 | 880 µs | 1.15 ms | 2.15 ms | 28 MB | 3.9 | 0.0 | — | 0 |
| seroni-rust | 69,384 | 0 | 915 µs | 985 µs | 1.05 ms | 6 MB | 3.8 | 0.4 | — | 0 |
| seroni-ts-bun-aot | 112,674 | 0 | 498 µs | 859 µs | 1.61 ms | 79 MB | 4.0 | — | — | 0 |
| seroni-ts-node | 35,404 | 0 | 1.55 ms | 3.00 ms | 8.20 ms | 681 MB | 3.8 | — | — | 0 |
| laravel-rust | 66,062 | 0 | 965 µs | 1.10 ms | 1.23 ms | 22 MB | 3.9 | 0.1 | — | 0 |
| laravel-go | 59,971 | 0 | 915 µs | 2.13 ms | 3.95 ms | 38 MB | 3.9 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 16,715 | 0 | 3.56 ms | 6.11 ms | 8.68 ms | 702 MB | 3.6 | 7.8 | — | 0 |
| tarva-native-pgo | 12,191 | 0 | 5.13 ms | 8.94 ms | 12.45 ms | 38 MB | 3.1 | 6.6 | — | 0 |
| tarva-ts-bun-aot | 12,276 | 0 | 4.91 ms | 7.89 ms | 11.07 ms | 132 MB | 3.1 | — | — | 0 |
| tarva-ts-node | 7,221 | 0 | 8.04 ms | 14.05 ms | 26.89 ms | 747 MB | 3.5 | — | — | 0 |
| seroni-java-iouring | 16,874 | 0 | 4.06 ms | 4.71 ms | 5.59 ms | 760 MB | 3.5 | 7.7 | — | 0 |
| seroni-java-native-pgo | 10,529 | 0 | 6.33 ms | 9.11 ms | 10.88 ms | 36 MB | 3.1 | 6.1 | — | 0 |
| seroni-go-heap | 14,043 | 0 | 4.39 ms | 5.50 ms | 6.78 ms | 34 MB | 3.3 | 0.4 | — | 0 |
| seroni-rust | 15,125 | 0 | 4.18 ms | 4.59 ms | 5.07 ms | 6 MB | 3.5 | 3.1 | — | 0 |
| seroni-ts-bun-aot | 14,645 | 0 | 4.08 ms | 6.99 ms | 10.23 ms | 117 MB | 3.1 | — | — | 0 |
| seroni-ts-node | 6,994 | 0 | 8.70 ms | 13.13 ms | 20.36 ms | 714 MB | 3.4 | — | — | 0 |
| laravel-rust | 14,963 | 0 | 4.22 ms | 4.61 ms | 5.25 ms | 26 MB | 3.8 | 0.5 | — | 0 |
| laravel-go | 11,041 | 0 | 5.42 ms | 8.92 ms | 12.71 ms | 49 MB | 3.8 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 13,376 | 0 | 4.01 ms | 7.99 ms | 16.09 ms | 708 MB | 2.7 | 11.2 | — | 0 |
| tarva-native-pgo | 12,628 | 0 | 4.28 ms | 8.47 ms | 14.38 ms | 35 MB | 2.7 | 10.6 | — | 0 |
| tarva-ts-bun-aot | 11,564 | 0 | 5.16 ms | 7.97 ms | 13.29 ms | 139 MB | 2.7 | — | — | 0 |
| tarva-ts-node | 5,624 | 0 | 10.86 ms | 15.59 ms | 24.98 ms | 775 MB | 3.0 | — | — | 0 |
| seroni-java-iouring | 13,373 | 0 | 4.40 ms | 7.62 ms | 14.90 ms | 781 MB | 2.8 | 11.3 | — | 0 |
| seroni-java-native-pgo | 12,235 | 0 | 4.69 ms | 8.47 ms | 11.67 ms | 36 MB | 2.8 | 10.3 | — | 0 |
| seroni-go-heap | 12,898 | 0 | 4.34 ms | 7.45 ms | 10.74 ms | 32 MB | 2.5 | 2.6 | — | 0 |
| seroni-rust | 12,515 | 0 | 4.54 ms | 7.56 ms | 10.46 ms | 6 MB | 2.5 | 3.8 | — | 0 |
| seroni-ts-bun-aot | 12,991 | 0 | 4.45 ms | 7.54 ms | 15.40 ms | 99 MB | 2.1 | — | — | 0 |
| seroni-ts-node | 6,496 | 0 | 9.31 ms | 14.05 ms | 20.21 ms | 742 MB | 2.9 | — | — | 0 |
| laravel-rust | 11,598 | 0 | 4.93 ms | 8.04 ms | 13.96 ms | 25 MB | 3.3 | 1.0 | — | 0 |
| laravel-go | 11,115 | 0 | 5.25 ms | 9.64 ms | 16.86 ms | 44 MB | 3.1 | 0.9 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-default-jvm | Tarva 0.2.0, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 (min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=3 | Tarva Java on default Temurin 27 JVM (G1GC, no tuning flags, default min(cores,4) Vert.x event loops). |
| tarva-native-pgo | Tarva 0.2.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5.2.3 | `/app/tarva-bench -Xmx64m serve` |  | Tarva Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m. |
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.4.5 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-java-iouring | io.logres:seroni-* 0.15.0, Temurin 27.0.1, Vert.x 5 (io_uring, min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* tarvabench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=3 | Seroni Java on Vert.x 5 io_uring + VirtualConnectionPool with full production middleware. |
| seroni-java-native-pgo | io.logres:seroni-* 0.15.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5 | `/app/seroni-java-bench -Xmx64m` |  | Seroni Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m, full production middleware. |
| seroni-go-heap | seroni.logres.io/go v0.15.0 (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (GOGC=400, GOMEMLIMIT=256MiB) and full production middleware. |
| seroni-rust | seroni-http/db 0.7.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full production middleware. |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.4.5 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock laravel new --rust app (mimalloc, Tokio). |
| laravel-go | go.laravel.com v0.3.0 (GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Stock laravel new --go app with matching Go heap tuning (GOGC=400, GOMEMLIMIT=256MiB). |
