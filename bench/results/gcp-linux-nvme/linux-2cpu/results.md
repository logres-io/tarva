# Cross-framework benchmark results

Run 2026-12-23 19:43 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 855 ms | 867 ms | 97 MB | 124 MB | 753 MB | 781 MB | 28 / 32 | 1 | 16 | 158 MB | 759 MB |
| tarva-native-pgo | 0.0 s | 47 MB | 70 ms | 73 ms | 7 MB | 35 MB | 29 MB | 60 MB | 9 / 12 | 1 | 16 | 47 MB | 33 MB |
| tarva-ts-bun-aot | 0.0 s | 157 MB | 86 ms | 96 ms | 18 MB | 88 MB | 87 MB | 179 MB | 15 / 13 | 3 | 16 | 106 MB | 100 MB |
| tarva-ts-node | 0.0 s | 91 MB | 222 ms | 217 ms | 56 MB | 203 MB | 379 MB | 531 MB | 21 / 21 | 3 | 16 | 111 MB | 399 MB |
| tarva-ts-perry | 0.0 s | 57 MB | 105 ms | 103 ms | 65 MB | 143 MB | 224 MB | 313 MB | 15 / 15 | 3 | 16 | 52 MB | 228 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 922 ms | 894 ms | 103 MB | 130 MB | 1198 MB | 1225 MB | 29 / 32 | 1 | 16 | 161 MB | 1205 MB |
| seroni-java-native-pgo | 0.0 s | 45 MB | 76 ms | 75 ms | 8 MB | 37 MB | 28 MB | 58 MB | 10 / 12 | 1 | 16 | 47 MB | 32 MB |
| seroni-go-heap | 0.0 s | 19 MB | 74 ms | 83 ms | 3 MB | 13 MB | 32 MB | 44 MB | 7 / 9 | 1 | 16 | 36 MB | 36 MB |
| seroni-rust | 0.0 s | 0 MB | 67 ms | 77 ms | 1 MB | 8 MB | 5 MB | 12 MB | 3 / 3 | 1 | 16 | 34 MB | 8 MB |
| seroni-ts-bun-aot | 0.0 s | 157 MB | 94 ms | 95 ms | 19 MB | 90 MB | 85 MB | 171 MB | 15 / 14 | 3 | 16 | 107 MB | 96 MB |
| seroni-ts-node | 0.0 s | 91 MB | 242 ms | 237 ms | 60 MB | 197 MB | 385 MB | 537 MB | 21 / 21 | 3 | 16 | 111 MB | 403 MB |
| laravel-rust | 0.0 s | 57 MB | 73 ms | 69 ms | 14 MB | 33 MB | 24 MB | 45 MB | 4 / 4 | 1 | 16 | 45 MB | 32 MB |
| laravel-go | 0.0 s | 50 MB | 69 ms | 67 ms | 3 MB | 23 MB | 45 MB | 69 MB | 7 / 9 | 1 | 16 | 51 MB | 50 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 133,683 | 0 | 477 µs | 712 µs | 2.99 ms | 753 MB | 2.0 | 0.9 | — | 0 |
| tarva-native-pgo | 124,039 | 0 | 459 µs | 771 µs | 2.00 ms | 15 MB | 1.9 | 0.8 | — | 0 |
| tarva-ts-bun-aot | 185,251 | 0 | 324 µs | 364 µs | 850 µs | 43 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 158,258 | 0 | 375 µs | 518 µs | 759 µs | 74 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 30,110 | 0 | 1.95 ms | 2.78 ms | 6.54 ms | 90 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 130,210 | 0 | 401 µs | 760 µs | 3.21 ms | 1198 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 105,717 | 0 | 526 µs | 1.00 ms | 3.27 ms | 22 MB | 1.9 | 0.7 | — | 0 |
| seroni-go-heap | 113,994 | 0 | 541 µs | 1.15 ms | 2.21 ms | 21 MB | 1.9 | 0.0 | — | 0 |
| seroni-rust | 157,075 | 0 | 418 µs | 559 µs | 622 µs | 2 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 148,915 | 0 | 450 µs | 499 µs | 950 µs | 41 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 57,819 | 0 | 900 µs | 4.45 ms | 12.01 ms | 356 MB | 1.9 | — | — | 0 |
| laravel-rust | 141,604 | 0 | 455 µs | 618 µs | 684 µs | 18 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 93,994 | 0 | 639 µs | 2.16 ms | 18.79 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 140,977 | 0 | 446 µs | 635 µs | 1.16 ms | 699 MB | 2.0 | 0.9 | — | 0 |
| tarva-native-pgo | 121,932 | 0 | 415 µs | 828 µs | 2.68 ms | 17 MB | 1.9 | 0.7 | — | 0 |
| tarva-ts-bun-aot | 183,128 | 0 | 346 µs | 395 µs | 746 µs | 33 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 157,899 | 0 | 387 µs | 491 µs | 786 µs | 74 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 29,426 | 0 | 1.98 ms | 2.89 ms | 6.59 ms | 90 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 136,255 | 0 | 401 µs | 700 µs | 3.16 ms | 1103 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 104,634 | 0 | 548 µs | 990 µs | 3.12 ms | 23 MB | 1.9 | 0.7 | — | 0 |
| seroni-go-heap | 103,465 | 0 | 596 µs | 1.27 ms | 2.23 ms | 21 MB | 2.0 | 0.0 | — | 0 |
| seroni-rust | 155,490 | 0 | 420 µs | 565 µs | 628 µs | 3 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 147,608 | 0 | 428 µs | 479 µs | 920 µs | 36 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 59,581 | 0 | 990 µs | 4.65 ms | 12.03 ms | 356 MB | 2.0 | — | — | 0 |
| laravel-rust | 138,772 | 0 | 461 µs | 632 µs | 697 µs | 17 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 83,513 | 0 | 727 µs | 2.10 ms | 19.64 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 138,176 | 0 | 465 µs | 642 µs | 2.39 ms | 644 MB | 1.9 | 0.9 | — | 0 |
| tarva-native-pgo | 123,886 | 0 | 391 µs | 817 µs | 2.64 ms | 15 MB | 1.9 | 0.7 | — | 0 |
| tarva-ts-bun-aot | 176,466 | 0 | 349 µs | 399 µs | 761 µs | 35 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 153,943 | 0 | 387 µs | 532 µs | 831 µs | 74 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 27,532 | 0 | 2.13 ms | 3.04 ms | 6.80 ms | 90 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 134,671 | 0 | 400 µs | 712 µs | 3.22 ms | 963 MB | 1.8 | 0.5 | — | 0 |
| seroni-java-native-pgo | 103,240 | 0 | 563 µs | 1.05 ms | 3.38 ms | 22 MB | 1.9 | 0.7 | — | 0 |
| seroni-go-heap | 111,341 | 0 | 553 µs | 1.18 ms | 2.40 ms | 21 MB | 1.9 | 0.0 | — | 0 |
| seroni-rust | 142,074 | 0 | 449 µs | 614 µs | 678 µs | 3 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 144,747 | 0 | 462 µs | 514 µs | 980 µs | 35 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 58,825 | 0 | 860 µs | 4.65 ms | 12.09 ms | 359 MB | 2.0 | — | — | 0 |
| laravel-rust | 131,337 | 0 | 489 µs | 663 µs | 738 µs | 17 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 92,050 | 0 | 659 µs | 2.34 ms | 19.59 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 46,614 | 0 | 1.36 ms | 2.25 ms | 3.25 ms | 620 MB | 2.0 | 2.1 | — | 0 |
| tarva-native-pgo | 41,433 | 0 | 1.48 ms | 2.59 ms | 4.90 ms | 23 MB | 1.9 | 1.9 | — | 0 |
| tarva-ts-bun-aot | 52,227 | 0 | 1.16 ms | 1.44 ms | 2.12 ms | 49 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 18,896 | 0 | 3.14 ms | 3.89 ms | 15.49 ms | 356 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 3,786 | 0 | 16.61 ms | 19.02 ms | 28.29 ms | 124 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 41,913 | 0 | 1.50 ms | 2.58 ms | 3.77 ms | 872 MB | 2.0 | 2.1 | — | 0 |
| seroni-java-native-pgo | 34,083 | 0 | 1.84 ms | 3.19 ms | 5.60 ms | 26 MB | 1.9 | 2.2 | — | 0 |
| seroni-go-heap | 30,738 | 0 | 1.84 ms | 3.08 ms | 5.87 ms | 26 MB | 1.7 | 0.0 | — | 0 |
| seroni-rust | 37,049 | 0 | 1.73 ms | 1.86 ms | 1.96 ms | 4 MB | 2.0 | 0.1 | — | 0 |
| seroni-ts-bun-aot | 25,593 | 0 | 2.39 ms | 2.82 ms | 4.14 ms | 63 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 13,232 | 0 | 4.64 ms | 6.24 ms | 19.48 ms | 369 MB | 2.0 | — | — | 0 |
| laravel-rust | 37,933 | 0 | 1.69 ms | 1.93 ms | 2.12 ms | 20 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 25,847 | 0 | 2.10 ms | 5.17 ms | 9.39 ms | 35 MB | 1.7 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 9,951 | 0 | 6.82 ms | 9.88 ms | 14.70 ms | 632 MB | 2.0 | 6.1 | — | 0 |
| tarva-native-pgo | 7,517 | 0 | 8.56 ms | 13.18 ms | 18.14 ms | 29 MB | 1.9 | 6.1 | — | 0 |
| tarva-ts-bun-aot | 8,219 | 0 | 7.47 ms | 11.04 ms | 14.35 ms | 75 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 3,761 | 0 | 16.45 ms | 27.09 ms | 43.52 ms | 369 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 860 | 0 | 73.08 ms | 80.20 ms | 108.19 ms | 214 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 10,317 | 0 | 6.96 ms | 9.59 ms | 12.30 ms | 830 MB | 2.0 | 5.2 | — | 0 |
| seroni-java-native-pgo | 6,185 | 0 | 10.90 ms | 15.33 ms | 20.05 ms | 27 MB | 1.9 | 5.7 | — | 0 |
| seroni-go-heap | 6,938 | 0 | 8.33 ms | 12.20 ms | 17.43 ms | 32 MB | 1.8 | 0.1 | — | 0 |
| seroni-rust | 8,812 | 0 | 7.25 ms | 7.71 ms | 8.10 ms | 5 MB | 1.9 | 1.0 | — | 0 |
| seroni-ts-bun-aot | 4,925 | 0 | 12.68 ms | 14.64 ms | 17.85 ms | 85 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 3,661 | 0 | 17.17 ms | 20.99 ms | 29.52 ms | 375 MB | 2.0 | — | — | 0 |
| laravel-rust | 7,844 | 0 | 8.15 ms | 8.62 ms | 9.05 ms | 24 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 4,835 | 0 | 12.29 ms | 20.62 ms | 30.25 ms | 45 MB | 1.8 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 11,441 | 0 | 5.71 ms | 8.91 ms | 13.40 ms | 636 MB | 1.8 | 6.5 | — | 0 |
| tarva-native-pgo | 10,672 | 0 | 5.97 ms | 9.09 ms | 12.93 ms | 26 MB | 1.8 | 6.1 | — | 0 |
| tarva-ts-bun-aot | 8,124 | 0 | 7.75 ms | 9.99 ms | 13.23 ms | 87 MB | 1.9 | — | — | 0 |
| tarva-ts-node | 3,402 | 0 | 18.14 ms | 26.02 ms | 49.37 ms | 379 MB | 2.0 | — | — | 0 |
| tarva-ts-perry | 807 | 0 | 78.09 ms | 82.02 ms | 128.93 ms | 224 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 11,083 | 0 | 5.98 ms | 8.18 ms | 11.75 ms | 835 MB | 1.8 | 7.3 | — | 0 |
| seroni-java-native-pgo | 9,570 | 0 | 6.63 ms | 10.03 ms | 13.98 ms | 28 MB | 1.8 | 7.1 | — | 0 |
| seroni-go-heap | 7,688 | 0 | 8.33 ms | 11.00 ms | 14.63 ms | 30 MB | 1.4 | 0.3 | — | 0 |
| seroni-rust | 10,290 | 0 | 6.01 ms | 6.62 ms | 10.17 ms | 4 MB | 1.9 | 0.5 | — | 0 |
| seroni-ts-bun-aot | 6,004 | 0 | 10.82 ms | 13.29 ms | 16.60 ms | 83 MB | 1.8 | — | — | 0 |
| seroni-ts-node | 3,892 | 0 | 16.33 ms | 20.89 ms | 37.74 ms | 385 MB | 2.0 | — | — | 0 |
| laravel-rust | 6,537 | 0 | 9.63 ms | 10.62 ms | 12.84 ms | 21 MB | 1.9 | 0.2 | — | 0 |
| laravel-go | 5,534 | 0 | 10.72 ms | 19.00 ms | 28.73 ms | 41 MB | 1.6 | 0.2 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-default-jvm | Tarva 0.2.0, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 (min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=2 | Tarva Java on default Temurin 27 JVM (G1GC, no tuning flags, default min(cores,4) Vert.x event loops). |
| tarva-native-pgo | Tarva 0.2.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5.2.3 | `/app/tarva-bench -Xmx64m serve` |  | Tarva Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m. |
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| tarva-ts-perry | Tarva TS 0.2.0, Perry 0.5.1665 (LLVM), node:http, HTTP_WORKERS=auto, postgres.js 3.4 | `/app/tarva-ts-bench` |  | Experimental: Tarva TypeScript compiled to a native binary by Perry, on node:http + postgres.js (16-connection pool). |
| seroni-java-iouring | io.logres:seroni-* 0.15.0, Temurin 27.0.1, Vert.x 5 (io_uring, min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=2 | Seroni Java on Vert.x 5 io_uring + VirtualConnectionPool with full production middleware. |
| seroni-java-native-pgo | io.logres:seroni-* 0.15.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5 | `/app/seroni-java-bench -Xmx64m` |  | Seroni Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m, full production middleware. |
| seroni-go-heap | seroni.logres.io/go v0.15.0 (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (GOGC=400, GOMEMLIMIT=256MiB) and full production middleware. |
| seroni-rust | seroni-http/db 0.7.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full production middleware. |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.5.0 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock laravel new --rust app (mimalloc, Tokio). |
| laravel-go | go.laravel.com v0.3.0 (GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Stock laravel new --go app with matching Go heap tuning (GOGC=400, GOMEMLIMIT=256MiB). |
