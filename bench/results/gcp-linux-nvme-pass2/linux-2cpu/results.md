# Cross-framework benchmark results

Run 2026-12-15 08:05 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1021-gcp, 22 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 823 ms | 802 ms | 96 MB | 123 MB | 473 MB | 500 MB | 28 / 32 | 1 | 16 | 158 MB | 479 MB |
| tarva-native-pgo | 0.0 s | 47 MB | 69 ms | 68 ms | 7 MB | 36 MB | 29 MB | 59 MB | 9 / 12 | 1 | 16 | 47 MB | 34 MB |
| tarva-ts-bun-aot | 0.0 s | 107 MB | 90 ms | 84 ms | 16 MB | 108 MB | 75 MB | 186 MB | 16 / 15 | 3 | 16 | 78 MB | 88 MB |
| tarva-ts-node | 0.0 s | 91 MB | 208 ms | 210 ms | 53 MB | 190 MB | 394 MB | 545 MB | 21 / 21 | 3 | 16 | 114 MB | 412 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 902 ms | 952 ms | 104 MB | 131 MB | 688 MB | 715 MB | 29 / 32 | 1 | 16 | 161 MB | 695 MB |
| seroni-java-native-pgo | 0.0 s | 45 MB | 77 ms | 82 ms | 8 MB | 36 MB | 28 MB | 57 MB | 10 / 12 | 1 | 16 | 47 MB | 32 MB |
| seroni-go-heap | 0.0 s | 19 MB | 75 ms | 82 ms | 3 MB | 13 MB | 32 MB | 44 MB | 7 / 8 | 1 | 16 | 36 MB | 37 MB |
| seroni-rust | 0.0 s | 0 MB | 66 ms | 67 ms | 1 MB | 8 MB | 5 MB | 12 MB | 3 / 3 | 1 | 16 | 35 MB | 9 MB |
| seroni-ts-bun-aot | 0.0 s | 107 MB | 87 ms | 92 ms | 15 MB | 105 MB | 57 MB | 163 MB | 15 / 15 | 3 | 16 | 78 MB | 68 MB |
| seroni-ts-node | 0.0 s | 91 MB | 230 ms | 234 ms | 58 MB | 195 MB | 374 MB | 526 MB | 21 / 21 | 3 | 16 | 114 MB | 392 MB |
| laravel-rust | 0.0 s | 57 MB | 69 ms | 66 ms | 14 MB | 33 MB | 23 MB | 44 MB | 4 / 4 | 1 | 16 | 45 MB | 31 MB |
| laravel-go | 0.0 s | 50 MB | 63 ms | 69 ms | 3 MB | 23 MB | 46 MB | 70 MB | 7 / 8 | 1 | 16 | 51 MB | 50 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 133,937 | 0 | 472 µs | 709 µs | 2.78 ms | 473 MB | 2.0 | 0.9 | — | 0 |
| tarva-native-pgo | 117,694 | 0 | 477 µs | 860 µs | 2.62 ms | 15 MB | 1.9 | 0.8 | — | 0 |
| tarva-ts-bun-aot | 174,854 | 0 | 370 µs | 420 µs | 790 µs | 39 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 165,609 | 0 | 364 µs | 477 µs | 723 µs | 64 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 125,720 | 0 | 406 µs | 880 µs | 3.75 ms | 688 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 104,331 | 0 | 574 µs | 980 µs | 3.15 ms | 20 MB | 1.9 | 0.8 | — | 0 |
| seroni-go-heap | 116,253 | 0 | 530 µs | 1.12 ms | 2.23 ms | 21 MB | 1.9 | 0.0 | — | 0 |
| seroni-rust | 172,329 | 0 | 370 µs | 509 µs | 561 µs | 3 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 148,022 | 0 | 411 µs | 449 µs | 850 µs | 36 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 94,783 | 0 | 736 µs | 880 µs | 1.49 ms | 78 MB | 2.0 | — | — | 0 |
| laravel-rust | 140,227 | 0 | 465 µs | 624 µs | 708 µs | 18 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 95,058 | 0 | 634 µs | 1.81 ms | 17.37 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 139,621 | 0 | 440 µs | 640 µs | 1.93 ms | 435 MB | 2.0 | 0.9 | — | 0 |
| tarva-native-pgo | 115,701 | 0 | 476 µs | 870 µs | 2.90 ms | 19 MB | 1.9 | 0.8 | — | 0 |
| tarva-ts-bun-aot | 171,767 | 0 | 356 µs | 403 µs | 753 µs | 35 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 161,564 | 0 | 416 µs | 497 µs | 756 µs | 64 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 135,439 | 0 | 404 µs | 706 µs | 2.95 ms | 580 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 104,806 | 0 | 516 µs | 1.07 ms | 3.37 ms | 21 MB | 1.9 | 0.6 | — | 0 |
| seroni-go-heap | 105,498 | 0 | 585 µs | 1.24 ms | 2.23 ms | 21 MB | 2.0 | 0.0 | — | 0 |
| seroni-rust | 171,489 | 0 | 373 µs | 512 µs | 565 µs | 3 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 146,768 | 0 | 423 µs | 468 µs | 890 µs | 34 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 93,389 | 0 | 850 µs | 910 µs | 1.10 ms | 92 MB | 2.0 | — | — | 0 |
| laravel-rust | 138,644 | 0 | 470 µs | 632 µs | 706 µs | 17 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 83,756 | 0 | 736 µs | 2.02 ms | 19.49 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 140,676 | 0 | 450 µs | 637 µs | 1.18 ms | 427 MB | 2.0 | 0.9 | — | 0 |
| tarva-native-pgo | 117,195 | 0 | 463 µs | 860 µs | 2.72 ms | 16 MB | 1.9 | 0.8 | — | 0 |
| tarva-ts-bun-aot | 167,553 | 0 | 363 µs | 398 µs | 745 µs | 35 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 158,245 | 0 | 404 µs | 478 µs | 822 µs | 67 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 137,935 | 0 | 402 µs | 682 µs | 2.50 ms | 580 MB | 1.9 | 0.5 | — | 0 |
| seroni-java-native-pgo | 104,505 | 0 | 544 µs | 980 µs | 3.03 ms | 24 MB | 1.9 | 0.7 | — | 0 |
| seroni-go-heap | 113,077 | 0 | 545 µs | 1.16 ms | 2.26 ms | 21 MB | 1.9 | 0.0 | — | 0 |
| seroni-rust | 161,947 | 0 | 404 µs | 542 µs | 603 µs | 3 MB | 2.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 143,901 | 0 | 422 µs | 461 µs | 870 µs | 35 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 92,941 | 0 | 656 µs | 782 µs | 1.32 ms | 92 MB | 2.0 | — | — | 0 |
| laravel-rust | 132,488 | 0 | 487 µs | 662 µs | 731 µs | 17 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 92,832 | 0 | 649 µs | 1.75 ms | 17.69 ms | 22 MB | 2.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 46,387 | 0 | 1.36 ms | 2.26 ms | 3.32 ms | 432 MB | 2.0 | 2.0 | — | 0 |
| tarva-native-pgo | 40,763 | 0 | 1.50 ms | 2.64 ms | 5.33 ms | 26 MB | 1.9 | 1.8 | — | 0 |
| tarva-ts-bun-aot | 50,611 | 0 | 1.21 ms | 1.44 ms | 2.10 ms | 45 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 17,967 | 0 | 3.26 ms | 4.86 ms | 22.55 ms | 357 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 41,133 | 0 | 1.55 ms | 2.61 ms | 3.64 ms | 568 MB | 2.0 | 2.1 | — | 0 |
| seroni-java-native-pgo | 34,262 | 0 | 1.82 ms | 3.16 ms | 5.54 ms | 26 MB | 1.9 | 2.2 | — | 0 |
| seroni-go-heap | 31,522 | 0 | 1.80 ms | 2.97 ms | 5.74 ms | 26 MB | 1.7 | 0.0 | — | 0 |
| seroni-rust | 38,270 | 0 | 1.67 ms | 1.79 ms | 1.89 ms | 5 MB | 2.0 | 0.2 | — | 0 |
| seroni-ts-bun-aot | 53,864 | 0 | 1.14 ms | 1.40 ms | 1.89 ms | 40 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 16,002 | 0 | 3.74 ms | 4.74 ms | 13.59 ms | 350 MB | 2.0 | — | — | 0 |
| laravel-rust | 37,939 | 0 | 1.69 ms | 1.93 ms | 2.11 ms | 19 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 26,798 | 0 | 2.02 ms | 5.00 ms | 9.12 ms | 33 MB | 1.7 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 9,895 | 0 | 6.77 ms | 9.79 ms | 14.60 ms | 450 MB | 2.0 | 6.1 | — | 0 |
| tarva-native-pgo | 7,473 | 0 | 8.60 ms | 13.37 ms | 18.44 ms | 29 MB | 1.9 | 5.9 | — | 0 |
| tarva-ts-bun-aot | 7,850 | 0 | 7.77 ms | 11.89 ms | 15.75 ms | 67 MB | 2.0 | — | — | 0 |
| tarva-ts-node | 3,806 | 0 | 14.70 ms | 26.68 ms | 50.08 ms | 384 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 10,381 | 0 | 6.81 ms | 9.17 ms | 11.59 ms | 574 MB | 2.0 | 5.1 | — | 0 |
| seroni-java-native-pgo | 6,170 | 0 | 11.03 ms | 15.48 ms | 20.24 ms | 27 MB | 1.9 | 5.7 | — | 0 |
| seroni-go-heap | 7,222 | 0 | 8.13 ms | 11.48 ms | 16.15 ms | 32 MB | 1.8 | 0.1 | — | 0 |
| seroni-rust | 8,912 | 0 | 7.15 ms | 7.63 ms | 8.03 ms | 5 MB | 1.9 | 1.0 | — | 0 |
| seroni-ts-bun-aot | 9,162 | 0 | 6.48 ms | 10.71 ms | 15.34 ms | 57 MB | 2.0 | — | — | 0 |
| seroni-ts-node | 3,805 | 0 | 15.42 ms | 23.82 ms | 42.10 ms | 363 MB | 2.0 | — | — | 0 |
| laravel-rust | 7,878 | 0 | 8.11 ms | 8.58 ms | 8.98 ms | 23 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 4,987 | 0 | 12.00 ms | 19.88 ms | 28.95 ms | 46 MB | 1.9 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 11,102 | 0 | 5.79 ms | 9.41 ms | 14.01 ms | 454 MB | 1.8 | 6.6 | — | 0 |
| tarva-native-pgo | 10,288 | 0 | 6.17 ms | 9.57 ms | 13.80 ms | 26 MB | 1.8 | 6.2 | — | 0 |
| tarva-ts-bun-aot | 7,801 | 0 | 7.76 ms | 10.50 ms | 14.32 ms | 75 MB | 1.8 | — | — | 0 |
| tarva-ts-node | 3,489 | 0 | 16.55 ms | 24.93 ms | 42.50 ms | 394 MB | 2.0 | — | — | 0 |
| seroni-java-iouring | 11,060 | 0 | 5.93 ms | 8.12 ms | 12.00 ms | 594 MB | 1.8 | 7.3 | — | 0 |
| seroni-java-native-pgo | 9,558 | 0 | 6.72 ms | 10.00 ms | 13.85 ms | 28 MB | 1.8 | 7.1 | — | 0 |
| seroni-go-heap | 7,716 | 0 | 8.29 ms | 11.06 ms | 13.97 ms | 30 MB | 1.4 | 0.4 | — | 0 |
| seroni-rust | 9,982 | 0 | 5.88 ms | 8.60 ms | 11.68 ms | 5 MB | 1.8 | 0.6 | — | 0 |
| seroni-ts-bun-aot | 11,165 | 0 | 5.21 ms | 7.90 ms | 10.92 ms | 54 MB | 1.8 | — | — | 0 |
| seroni-ts-node | 4,210 | 0 | 14.35 ms | 17.78 ms | 32.66 ms | 374 MB | 2.0 | — | — | 0 |
| laravel-rust | 6,478 | 0 | 9.62 ms | 10.97 ms | 14.24 ms | 22 MB | 1.9 | 0.2 | — | 0 |
| laravel-go | 5,941 | 0 | 9.90 ms | 17.53 ms | 26.69 ms | 39 MB | 1.7 | 0.3 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| tarva-default-jvm | Tarva 0.2.0, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 (min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=2 | Tarva Java on default Temurin 27 JVM (G1GC, no tuning flags, default min(cores,4) Vert.x event loops). |
| tarva-native-pgo | Tarva 0.2.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5.2.3 | `/app/tarva-bench -Xmx64m serve` |  | Tarva Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m. |
| tarva-ts-bun-aot | Tarva TS 0.2.0, Bun 1.4.5 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/tarva-ts-bench` |  | Tarva TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) on debian:bookworm-slim. |
| tarva-ts-node | Tarva TS 0.2.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Tarva TypeScript on Node.js 24 with uWebSockets.js + postgres.js (16-connection pool). |
| seroni-java-iouring | io.logres:seroni-* 0.15.0, Temurin 27.0.1, Vert.x 5 (io_uring, min(cores,4) loops) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* tarvabench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=22128 MB, CICompilerCount=2 | Seroni Java on Vert.x 5 io_uring + VirtualConnectionPool with full production middleware. |
| seroni-java-native-pgo | io.logres:seroni-* 0.15.0, Oracle GraalVM 25 native-image (PGO + -march=native), Vert.x 5 | `/app/seroni-java-bench -Xmx64m` |  | Seroni Java compiled with Oracle GraalVM 25 native-image PGO + -march=native, -Xmx64m, full production middleware. |
| seroni-go-heap | seroni.logres.io/go v0.15.0 (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (GOGC=400, GOMEMLIMIT=256MiB) and full production middleware. |
| seroni-rust | seroni-http/db 0.7.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full production middleware. |
| seroni-ts-bun-aot | @seroni/* 0.1.0, Bun 1.4.5 AOT (--compile --bytecode), HTTP_WORKERS=auto (SO_REUSEPORT), Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript compiled with Bun AOT (--compile --bytecode --target=bun-linux-x64) with full production middleware. |
| seroni-ts-node | @seroni/* 0.1.0, Node.js 24, uWebSockets.js 20.72, HTTP_WORKERS=auto (SO_REUSEPORT), postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript on Node.js 24 (uWebSockets.js + postgres.js) with full production middleware. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock laravel new --rust app (mimalloc, Tokio). |
| laravel-go | go.laravel.com v0.3.0 (GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Stock laravel new --go app with matching Go heap tuning (GOGC=400, GOMEMLIMIT=256MiB). |
