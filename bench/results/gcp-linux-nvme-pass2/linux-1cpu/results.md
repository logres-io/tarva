# Cross-framework benchmark results

Run 2026-12-15 08:41 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1021-gcp, 22 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 1555 ms | 1553 ms | 94 MB | 121 MB | 739 MB | 766 MB | 26 / 29 | 1 | 16 | 158 MB | 744 MB |
| tarva-native-pgo | 0.0 s | 47 MB | 72 ms | 74 ms | 7 MB | 36 MB | 24 MB | 55 MB | 8 / 10 | 1 | 16 | 47 MB | 29 MB |
| tarva-ts-bun-aot | 0.0 s | 107 MB | 77 ms | 80 ms | 5 MB | 37 MB | 38 MB | 79 MB | 4 / 5 | 1 | 16 | 78 MB | 46 MB |
| tarva-ts-node | 0.0 s | 91 MB | 144 ms | 145 ms | 18 MB | 64 MB | 200 MB | 253 MB | 7 / 7 | 1 | 16 | 114 MB | 209 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 1653 ms | 1631 ms | 98 MB | 125 MB | 1100 MB | 1127 MB | 27 / 29 | 1 | 16 | 161 MB | 1109 MB |
| seroni-java-native-pgo | 0.0 s | 45 MB | 71 ms | 81 ms | 8 MB | 37 MB | 23 MB | 52 MB | 9 / 10 | 1 | 16 | 47 MB | 27 MB |
| seroni-go-heap | 0.0 s | 19 MB | 76 ms | 90 ms | 2 MB | 13 MB | 31 MB | 42 MB | 6 / 6 | 1 | 16 | 36 MB | 34 MB |
| seroni-rust | 0.0 s | 0 MB | 67 ms | 68 ms | 1 MB | 8 MB | 4 MB | 12 MB | 2 / 2 | 1 | 16 | 35 MB | 8 MB |
| seroni-ts-bun-aot | 0.0 s | 107 MB | 79 ms | 90 ms | 5 MB | 38 MB | 28 MB | 67 MB | 4 / 5 | 1 | 16 | 78 MB | 36 MB |
| seroni-ts-node | 0.0 s | 91 MB | 155 ms | 178 ms | 20 MB | 66 MB | 192 MB | 246 MB | 7 / 7 | 1 | 16 | 114 MB | 202 MB |
| laravel-rust | 0.0 s | 57 MB | 67 ms | 66 ms | 14 MB | 33 MB | 21 MB | 41 MB | 3 / 3 | 1 | 16 | 45 MB | 27 MB |
| laravel-go | 0.0 s | 50 MB | 68 ms | 61 ms | 3 MB | 23 MB | 41 MB | 65 MB | 6 / 6 | 1 | 16 | 51 MB | 45 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 71,089 | 0 | 826 µs | 1.33 ms | 4.51 ms | 736 MB | 1.0 | 1.0 | — | 0 |
| tarva-native-pgo | 67,179 | 0 | 930 µs | 1.34 ms | 2.08 ms | 11 MB | 1.0 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 86,544 | 0 | 719 µs | 758 µs | 1.05 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 83,644 | 0 | 743 µs | 900 µs | 940 µs | 27 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 69,182 | 0 | 804 µs | 1.50 ms | 4.62 ms | 1100 MB | 1.0 | 0.6 | — | 0 |
| seroni-java-native-pgo | 56,414 | 0 | 1.07 ms | 1.66 ms | 2.95 ms | 14 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 65,780 | 0 | 970 µs | 1.71 ms | 2.28 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 101,880 | 0 | 636 µs | 648 µs | 676 µs | 3 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 72,404 | 0 | 860 µs | 900 µs | 1.19 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 47,130 | 0 | 1.32 ms | 1.49 ms | 1.89 ms | 44 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 82,071 | 0 | 787 µs | 804 µs | 843 µs | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 49,247 | 0 | 1.22 ms | 1.34 ms | 3.16 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 77,049 | 0 | 808 µs | 1.19 ms | 1.53 ms | 739 MB | 1.0 | 1.0 | — | 0 |
| tarva-native-pgo | 65,322 | 0 | 950 µs | 1.38 ms | 2.20 ms | 11 MB | 1.0 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 85,054 | 0 | 734 µs | 774 µs | 1.02 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 80,647 | 0 | 770 µs | 940 µs | 990 µs | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 76,639 | 0 | 771 µs | 1.12 ms | 2.27 ms | 1083 MB | 1.0 | 0.6 | — | 0 |
| seroni-java-native-pgo | 56,292 | 0 | 1.08 ms | 1.65 ms | 2.94 ms | 14 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 58,289 | 0 | 1.10 ms | 1.92 ms | 2.58 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 101,388 | 0 | 637 µs | 649 µs | 703 µs | 3 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 71,822 | 0 | 870 µs | 900 µs | 1.15 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 46,846 | 0 | 1.34 ms | 1.50 ms | 1.55 ms | 44 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 79,339 | 0 | 816 µs | 831 µs | 860 µs | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 43,626 | 0 | 1.38 ms | 1.55 ms | 3.38 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 76,619 | 0 | 815 µs | 1.19 ms | 1.56 ms | 684 MB | 1.0 | 1.1 | — | 0 |
| tarva-native-pgo | 65,703 | 0 | 950 µs | 1.36 ms | 2.14 ms | 11 MB | 1.0 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 82,489 | 0 | 755 µs | 793 µs | 1.09 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 80,734 | 0 | 769 µs | 841 µs | 1.04 ms | 34 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 76,692 | 0 | 773 µs | 1.12 ms | 1.41 ms | 979 MB | 1.0 | 0.6 | — | 0 |
| seroni-java-native-pgo | 55,796 | 0 | 1.09 ms | 1.66 ms | 2.89 ms | 14 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 63,260 | 0 | 1.01 ms | 1.77 ms | 2.38 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 96,495 | 0 | 669 µs | 683 µs | 734 µs | 3 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 71,048 | 0 | 880 µs | 920 µs | 1.16 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 45,642 | 0 | 1.38 ms | 1.54 ms | 1.62 ms | 44 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 74,553 | 0 | 870 µs | 880 µs | 940 µs | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 48,044 | 0 | 1.25 ms | 1.39 ms | 3.22 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 27,103 | 0 | 2.34 ms | 2.54 ms | 4.05 ms | 687 MB | 1.0 | 3.1 | — | 0 |
| tarva-native-pgo | 24,170 | 0 | 2.52 ms | 3.24 ms | 5.47 ms | 15 MB | 1.0 | 3.4 | — | 0 |
| tarva-ts-bun-aot | 28,188 | 0 | 2.21 ms | 2.84 ms | 3.67 ms | 23 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 10,572 | 0 | 5.48 ms | 7.76 ms | 24.38 ms | 173 MB | 1.0 | 0.1 | — | 0 |
| seroni-java-iouring | 25,968 | 0 | 2.46 ms | 2.67 ms | 2.98 ms | 942 MB | 1.0 | 2.9 | — | 0 |
| seroni-java-native-pgo | 20,624 | 0 | 2.95 ms | 3.81 ms | 6.29 ms | 18 MB | 1.0 | 3.3 | — | 0 |
| seroni-go-heap | 22,330 | 0 | 2.75 ms | 3.30 ms | 5.84 ms | 25 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 27,965 | 0 | 2.25 ms | 2.51 ms | 2.70 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 30,553 | 0 | 2.04 ms | 2.37 ms | 2.83 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 9,917 | 0 | 6.05 ms | 7.26 ms | 15.99 ms | 171 MB | 1.0 | 0.1 | — | 0 |
| laravel-rust | 24,134 | 0 | 2.67 ms | 2.87 ms | 3.11 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 18,633 | 0 | 2.94 ms | 6.17 ms | 10.70 ms | 30 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 5,791 | 0 | 10.60 ms | 11.90 ms | 21.00 ms | 675 MB | 1.0 | 7.8 | — | 0 |
| tarva-native-pgo | 4,789 | 0 | 13.07 ms | 15.63 ms | 17.65 ms | 24 MB | 1.0 | 7.9 | — | 0 |
| tarva-ts-bun-aot | 4,520 | 0 | 13.78 ms | 18.52 ms | 24.11 ms | 33 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,333 | 0 | 23.83 ms | 40.75 ms | 61.78 ms | 197 MB | 1.0 | 0.3 | — | 0 |
| seroni-java-iouring | 6,284 | 0 | 9.94 ms | 10.76 ms | 18.82 ms | 885 MB | 1.0 | 6.0 | — | 0 |
| seroni-java-native-pgo | 3,874 | 0 | 16.34 ms | 18.78 ms | 20.93 ms | 23 MB | 1.0 | 7.7 | — | 0 |
| seroni-go-heap | 4,705 | 0 | 13.21 ms | 16.34 ms | 18.55 ms | 31 MB | 1.0 | 0.1 | — | 0 |
| seroni-rust | 6,313 | 0 | 10.15 ms | 10.61 ms | 11.04 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 5,398 | 0 | 11.26 ms | 16.33 ms | 22.89 ms | 28 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,255 | 0 | 25.92 ms | 36.31 ms | 52.78 ms | 188 MB | 1.0 | 0.3 | — | 0 |
| laravel-rust | 5,293 | 0 | 11.90 ms | 13.08 ms | 14.44 ms | 21 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 3,031 | 0 | 19.99 ms | 31.76 ms | 44.52 ms | 41 MB | 1.0 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 7,334 | 0 | 8.28 ms | 10.54 ms | 15.29 ms | 662 MB | 0.9 | 7.2 | — | 0 |
| tarva-native-pgo | 6,546 | 0 | 9.34 ms | 12.08 ms | 14.82 ms | 16 MB | 1.0 | 6.9 | — | 0 |
| tarva-ts-bun-aot | 4,953 | 0 | 12.70 ms | 14.32 ms | 18.07 ms | 38 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 1,960 | 0 | 29.47 ms | 45.11 ms | 66.00 ms | 200 MB | 1.0 | 0.3 | — | 0 |
| seroni-java-iouring | 7,547 | 0 | 8.16 ms | 11.18 ms | 16.48 ms | 873 MB | 0.9 | 7.5 | — | 0 |
| seroni-java-native-pgo | 6,257 | 0 | 9.91 ms | 12.73 ms | 15.70 ms | 22 MB | 1.0 | 7.8 | — | 0 |
| seroni-go-heap | 6,203 | 0 | 9.78 ms | 12.92 ms | 15.38 ms | 29 MB | 1.0 | 0.2 | — | 0 |
| seroni-rust | 6,959 | 0 | 8.81 ms | 10.61 ms | 13.72 ms | 4 MB | 0.9 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 7,211 | 0 | 8.46 ms | 10.67 ms | 14.54 ms | 26 MB | 0.9 | 0.0 | — | 0 |
| seroni-ts-node | 2,376 | 0 | 25.34 ms | 33.53 ms | 53.55 ms | 192 MB | 1.0 | 0.3 | — | 0 |
| laravel-rust | 4,230 | 0 | 14.99 ms | 15.89 ms | 17.59 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 3,984 | 0 | 14.93 ms | 25.49 ms | 38.59 ms | 40 MB | 1.0 | 0.1 | — | 0 |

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
