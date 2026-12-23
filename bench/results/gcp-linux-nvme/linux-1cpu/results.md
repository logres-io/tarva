# Cross-framework benchmark results

Run 2026-12-23 20:07 on  ( cores, 0 GB,  ). PostgreSQL 18.7 in Docker. Apps with an image ran in Linux containers (Ubuntu 24.04.5 LTS, Linux 7.0.0-1022-gcp, 22 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Load: `wrk -t4 -c64 -d8s --latency` after a 10s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 0.0 s | 15 MB | 1579 ms | 1538 ms | 102 MB | 129 MB | 595 MB | 622 MB | 26 / 29 | 1 | 16 | 158 MB | 601 MB |
| tarva-native-pgo | 0.0 s | 47 MB | 71 ms | 70 ms | 7 MB | 35 MB | 24 MB | 54 MB | 8 / 10 | 1 | 16 | 47 MB | 29 MB |
| tarva-ts-bun-aot | 0.0 s | 157 MB | 79 ms | 83 ms | 6 MB | 30 MB | 44 MB | 78 MB | 4 / 4 | 1 | 16 | 106 MB | 51 MB |
| tarva-ts-node | 0.0 s | 91 MB | 148 ms | 146 ms | 19 MB | 70 MB | 190 MB | 243 MB | 7 / 7 | 1 | 16 | 111 MB | 200 MB |
| tarva-ts-perry | 0.0 s | 57 MB | 81 ms | 82 ms | 16 MB | 44 MB | 102 MB | 134 MB | 2 / 2 | 1 | 16 | 52 MB | 107 MB |
| seroni-java-iouring | 0.0 s | 18 MB | 1689 ms | 1642 ms | 100 MB | 127 MB | 999 MB | 1026 MB | 27 / 29 | 1 | 16 | 161 MB | 1008 MB |
| seroni-java-native-pgo | 0.0 s | 45 MB | 76 ms | 81 ms | 8 MB | 37 MB | 23 MB | 52 MB | 9 / 10 | 1 | 16 | 47 MB | 26 MB |
| seroni-go-heap | 0.0 s | 19 MB | 75 ms | 80 ms | 2 MB | 13 MB | 30 MB | 42 MB | 5 / 6 | 1 | 16 | 36 MB | 34 MB |
| seroni-rust | 0.0 s | 0 MB | 68 ms | 69 ms | 1 MB | 8 MB | 4 MB | 11 MB | 2 / 2 | 1 | 16 | 34 MB | 7 MB |
| seroni-ts-bun-aot | 0.0 s | 157 MB | 89 ms | 86 ms | 7 MB | 34 MB | 44 MB | 79 MB | 4 / 4 | 1 | 16 | 107 MB | 52 MB |
| seroni-ts-node | 0.0 s | 91 MB | 163 ms | 170 ms | 21 MB | 67 MB | 189 MB | 242 MB | 7 / 7 | 1 | 16 | 111 MB | 199 MB |
| laravel-rust | 0.0 s | 57 MB | 74 ms | 65 ms | 14 MB | 33 MB | 21 MB | 42 MB | 3 / 3 | 1 | 16 | 45 MB | 28 MB |
| laravel-go | 0.0 s | 50 MB | 68 ms | 75 ms | 3 MB | 23 MB | 41 MB | 65 MB | 5 / 6 | 1 | 16 | 51 MB | 45 MB |

## `GET /api/text`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 71,088 | 0 | 824 µs | 1.31 ms | 4.41 ms | 594 MB | 1.0 | 1.0 | — | 0 |
| tarva-native-pgo | 66,346 | 0 | 950 µs | 1.35 ms | 2.21 ms | 11 MB | 1.0 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 91,093 | 0 | 680 µs | 708 µs | 1.23 ms | 17 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 79,851 | 0 | 775 µs | 940 µs | 1.09 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 15,242 | 0 | 3.88 ms | 5.11 ms | 10.18 ms | 34 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 65,450 | 0 | 832 µs | 2.28 ms | 4.88 ms | 999 MB | 1.0 | 0.5 | — | 0 |
| seroni-java-native-pgo | 57,679 | 0 | 1.04 ms | 1.63 ms | 2.90 ms | 13 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 64,552 | 0 | 1.00 ms | 1.74 ms | 2.34 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 94,950 | 0 | 681 µs | 694 µs | 728 µs | 2 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 72,967 | 0 | 850 µs | 880 µs | 1.30 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 30,051 | 0 | 1.68 ms | 6.64 ms | 13.31 ms | 179 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 82,333 | 0 | 788 µs | 802 µs | 831 µs | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 47,220 | 0 | 1.25 ms | 1.65 ms | 3.29 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 76,695 | 0 | 810 µs | 1.19 ms | 1.58 ms | 595 MB | 1.0 | 1.0 | — | 0 |
| tarva-native-pgo | 66,442 | 0 | 930 µs | 1.36 ms | 2.18 ms | 11 MB | 1.0 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 89,434 | 0 | 694 µs | 721 µs | 1.09 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 77,430 | 0 | 803 µs | 970 µs | 1.00 ms | 29 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 15,022 | 0 | 3.94 ms | 5.14 ms | 10.04 ms | 34 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 78,340 | 0 | 745 µs | 1.11 ms | 1.85 ms | 986 MB | 1.0 | 0.6 | — | 0 |
| seroni-java-native-pgo | 57,570 | 0 | 1.06 ms | 1.62 ms | 2.79 ms | 13 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 57,484 | 0 | 1.11 ms | 1.95 ms | 2.65 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 95,683 | 0 | 675 µs | 693 µs | 769 µs | 2 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 72,395 | 0 | 860 µs | 890 µs | 1.26 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 29,587 | 0 | 1.70 ms | 6.78 ms | 13.58 ms | 179 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 80,446 | 0 | 806 µs | 820 µs | 850 µs | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 42,531 | 0 | 1.42 ms | 1.58 ms | 3.48 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 76,908 | 0 | 814 µs | 1.19 ms | 1.59 ms | 566 MB | 1.0 | 1.1 | — | 0 |
| tarva-native-pgo | 66,599 | 0 | 930 µs | 1.34 ms | 2.13 ms | 11 MB | 1.0 | 1.2 | — | 0 |
| tarva-ts-bun-aot | 86,283 | 0 | 719 µs | 748 µs | 1.13 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 76,971 | 0 | 813 µs | 846 µs | 1.06 ms | 36 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 13,987 | 0 | 4.23 ms | 5.55 ms | 10.44 ms | 34 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 77,961 | 0 | 757 µs | 1.10 ms | 1.37 ms | 842 MB | 1.0 | 0.6 | — | 0 |
| seroni-java-native-pgo | 57,794 | 0 | 1.06 ms | 1.61 ms | 2.91 ms | 13 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 63,006 | 0 | 1.02 ms | 1.78 ms | 2.40 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 87,320 | 0 | 740 µs | 754 µs | 860 µs | 2 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 71,230 | 0 | 870 µs | 910 µs | 1.31 ms | 16 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 29,024 | 0 | 1.74 ms | 6.52 ms | 13.15 ms | 179 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 74,830 | 0 | 870 µs | 880 µs | 940 µs | 16 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 45,605 | 0 | 1.33 ms | 1.49 ms | 3.37 ms | 21 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 27,429 | 0 | 2.32 ms | 2.51 ms | 3.66 ms | 558 MB | 1.0 | 3.1 | — | 0 |
| tarva-native-pgo | 24,388 | 0 | 2.50 ms | 3.21 ms | 5.53 ms | 15 MB | 1.0 | 3.4 | — | 0 |
| tarva-ts-bun-aot | 29,289 | 0 | 2.09 ms | 2.68 ms | 3.29 ms | 24 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 11,015 | 0 | 5.40 ms | 6.53 ms | 16.53 ms | 172 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-perry | 2,647 | 0 | 23.81 ms | 26.89 ms | 36.17 ms | 45 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 25,922 | 0 | 2.46 ms | 2.67 ms | 2.99 ms | 786 MB | 1.0 | 2.9 | — | 0 |
| seroni-java-native-pgo | 21,064 | 0 | 2.89 ms | 3.74 ms | 6.19 ms | 19 MB | 1.0 | 3.3 | — | 0 |
| seroni-go-heap | 21,866 | 0 | 2.84 ms | 3.34 ms | 6.07 ms | 25 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 26,834 | 0 | 2.34 ms | 2.64 ms | 2.83 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 14,202 | 0 | 4.36 ms | 5.41 ms | 6.61 ms | 31 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 8,496 | 0 | 6.96 ms | 9.23 ms | 22.59 ms | 183 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 24,384 | 0 | 2.64 ms | 2.83 ms | 3.04 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 17,552 | 0 | 3.13 ms | 6.52 ms | 11.36 ms | 30 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 5,905 | 0 | 10.50 ms | 11.65 ms | 19.78 ms | 544 MB | 1.0 | 7.8 | — | 0 |
| tarva-native-pgo | 4,760 | 0 | 13.15 ms | 15.91 ms | 17.85 ms | 24 MB | 1.0 | 8.0 | — | 0 |
| tarva-ts-bun-aot | 4,761 | 0 | 12.99 ms | 18.03 ms | 24.12 ms | 37 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 2,365 | 0 | 24.55 ms | 36.32 ms | 52.44 ms | 183 MB | 1.0 | 0.2 | — | 0 |
| tarva-ts-perry | 512 | 0 | 122.06 ms | 136.43 ms | 171.28 ms | 102 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 6,245 | 0 | 10.02 ms | 10.89 ms | 17.62 ms | 757 MB | 1.0 | 6.1 | — | 0 |
| seroni-java-native-pgo | 3,904 | 0 | 16.19 ms | 18.49 ms | 20.36 ms | 23 MB | 1.0 | 8.1 | — | 0 |
| seroni-go-heap | 4,617 | 0 | 13.48 ms | 16.73 ms | 18.91 ms | 30 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 6,244 | 0 | 10.24 ms | 10.72 ms | 11.14 ms | 4 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 2,797 | 0 | 22.69 ms | 25.60 ms | 27.94 ms | 42 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,163 | 0 | 28.27 ms | 33.67 ms | 50.88 ms | 186 MB | 1.0 | 0.2 | — | 0 |
| laravel-rust | 5,320 | 0 | 11.85 ms | 13.02 ms | 14.57 ms | 21 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 2,954 | 0 | 20.49 ms | 32.58 ms | 45.69 ms | 41 MB | 1.0 | 0.1 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 0s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| tarva-default-jvm | 7,512 | 0 | 8.23 ms | 9.95 ms | 12.88 ms | 547 MB | 1.0 | 7.2 | — | 0 |
| tarva-native-pgo | 6,617 | 0 | 9.23 ms | 11.91 ms | 14.88 ms | 16 MB | 1.0 | 6.8 | — | 0 |
| tarva-ts-bun-aot | 5,016 | 0 | 12.57 ms | 14.28 ms | 18.03 ms | 44 MB | 1.0 | 0.0 | — | 0 |
| tarva-ts-node | 1,919 | 0 | 29.96 ms | 46.58 ms | 66.92 ms | 190 MB | 1.0 | 0.3 | — | 0 |
| tarva-ts-perry | 526 | 0 | 119.61 ms | 125.97 ms | 172.06 ms | 97 MB | 1.0 | 0.0 | — | 0 |
| seroni-java-iouring | 7,570 | 0 | 8.08 ms | 11.08 ms | 15.90 ms | 740 MB | 1.0 | 7.5 | — | 0 |
| seroni-java-native-pgo | 6,437 | 0 | 9.56 ms | 12.34 ms | 15.14 ms | 21 MB | 1.0 | 7.8 | — | 0 |
| seroni-go-heap | 6,110 | 0 | 9.96 ms | 13.05 ms | 15.32 ms | 28 MB | 1.0 | 0.1 | — | 0 |
| seroni-rust | 6,830 | 0 | 9.00 ms | 10.71 ms | 14.01 ms | 4 MB | 0.9 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 3,559 | 0 | 17.81 ms | 19.51 ms | 23.70 ms | 44 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 2,169 | 0 | 27.49 ms | 38.64 ms | 54.65 ms | 189 MB | 1.0 | 0.2 | — | 0 |
| laravel-rust | 4,342 | 0 | 14.70 ms | 15.64 ms | 16.72 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 3,939 | 0 | 15.15 ms | 25.69 ms | 38.21 ms | 38 MB | 1.0 | 0.1 | — | 0 |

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
