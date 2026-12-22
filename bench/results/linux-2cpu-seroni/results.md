# Cross-framework benchmark results

Run 2026-12-14 17:33 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 2048.00M  used = 748.19M  free = 1299.81M  (encrypted). Load: `wrk -t4 -c64 -d10s --latency` after a 3s cold run (reported as "First 3s") and a 8s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 0.0 s | 18 MB | 577 ms | 713 ms | 133 MB | 158 MB | 720 MB | 744 MB | 28 / 31 | 1 | 16 | 437 MB | 881 MB |
| seroni-go-heap | 0.0 s | 18 MB | 46 ms | 84 ms | 3 MB | 13 MB | 34 MB | 45 MB | 7 / 9 | 1 | 16 | 110 MB | 43 MB |
| seroni-rust | 0.0 s | 0 MB | 46 ms | 53 ms | 1 MB | 7 MB | 7 MB | 13 MB | 3 / 3 | 1 | 16 | 113 MB | 15 MB |

## `GET /api/text`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 284,026 | 168,550 | 177 µs | 308 µs | 849 µs | 720 MB | 1.4 | 0.0 | — | 0 |
| seroni-go-heap | 226,778 | 235,870 | 258 µs | 688 µs | 3.43 ms | 21 MB | 1.8 | 0.0 | — | 0 |
| seroni-rust | 418,691 | 414,461 | 144 µs | 221 µs | 361 µs | 4 MB | 1.9 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 294,214 | 304,127 | 175 µs | 305 µs | 546 µs | 469 MB | 1.4 | 0.0 | — | 0 |
| seroni-go-heap | 201,202 | 190,976 | 295 µs | 758 µs | 3.46 ms | 22 MB | 1.8 | 0.0 | — | 0 |
| seroni-rust | 409,511 | 399,667 | 147 µs | 226 µs | 375 µs | 4 MB | 1.9 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 303,914 | 316,855 | 175 µs | 297 µs | 640 µs | 391 MB | 1.4 | 0.0 | — | 0 |
| seroni-go-heap | 220,910 | 219,992 | 265 µs | 702 µs | 3.36 ms | 22 MB | 1.8 | 0.0 | — | 0 |
| seroni-rust | 388,803 | 407,883 | 157 µs | 235 µs | 376 µs | 4 MB | 1.9 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 89,118 | 60,612 | 675 µs | 1.05 ms | 2.45 ms | 419 MB | 1.8 | 1.3 | — | 0 |
| seroni-go-heap | 60,755 | 61,790 | 920 µs | 1.70 ms | 4.48 ms | 27 MB | 1.6 | 0.0 | — | 0 |
| seroni-rust | 74,383 | 79,472 | 812 µs | 1.10 ms | 1.44 ms | 6 MB | 1.9 | 0.1 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 23,255 | 18,921 | 2.88 ms | 3.65 ms | 5.66 ms | 452 MB | 1.9 | 5.5 | — | 0 |
| seroni-go-heap | 14,295 | 14,575 | 4.28 ms | 6.21 ms | 9.86 ms | 34 MB | 1.4 | 0.1 | — | 0 |
| seroni-rust | 18,119 | 16,891 | 3.38 ms | 4.28 ms | 5.28 ms | 7 MB | 1.7 | 1.2 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 3,475 | 3,987 | 15.84 ms | 141.94 ms | 285.90 ms | 459 MB | 0.4 | 10.7 | — | 0 |
| seroni-go-heap | 3,413 | 3,892 | 14.94 ms | 137.50 ms | 274.52 ms | 29 MB | 0.4 | 3.3 | — | 0 |
| seroni-rust | 8,781 | 8,199 | 7.09 ms | 8.71 ms | 11.81 ms | 7 MB | 0.8 | 3.5 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| seroni-java-iouring | io.logres:seroni-http/data 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5 (io_uring) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=4010 MB, CICompilerCount=2 | Optimized Seroni Java on Vert.x 5 with Netty Linux io_uring transport (`HTTP_IO_TRANSPORT=io_uring`, `seccomp=unconfined`). |
| seroni-go-heap | seroni.logres.io/go (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (`GOGC=400`, `GOMEMLIMIT=256MiB`) to eliminate GC-assist thrashing on 4 CPUs. |
| seroni-rust | seroni-http/db 0.6.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full framework middleware (correlation IDs, metrics, health checks, drain signal). |
