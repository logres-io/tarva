# Cross-framework benchmark results

Run 2026-12-14 17:39 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 2048.00M  used = 748.19M  free = 1299.81M  (encrypted). Load: `wrk -t4 -c64 -d10s --latency` after a 3s cold run (reported as "First 3s") and a 8s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 0.0 s | 18 MB | 839 ms | 886 ms | 135 MB | 159 MB | 516 MB | 540 MB | 27 / 29 | 1 | 16 | 437 MB | 594 MB |
| seroni-go-heap | 0.0 s | 18 MB | 58 ms | 52 ms | 3 MB | 13 MB | 31 MB | 42 MB | 6 / 6 | 1 | 16 | 110 MB | 39 MB |
| seroni-rust | 0.0 s | 0 MB | 46 ms | 53 ms | 1 MB | 7 MB | 4 MB | 10 MB | 2 / 2 | 1 | 16 | 113 MB | 11 MB |

## `GET /api/text`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 221,959 | 59,245 | 253 µs | 397 µs | 570 µs | 516 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 125,313 | 136,347 | 515 µs | 910 µs | 1.42 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 235,440 | 254,844 | 243 µs | 358 µs | 478 µs | 3 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 211,313 | 201,769 | 270 µs | 416 µs | 634 µs | 373 MB | 1.0 | 0.7 | — | 0 |
| seroni-go-heap | 113,884 | 109,282 | 570 µs | 980 µs | 1.53 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 218,994 | 236,013 | 267 µs | 375 µs | 532 µs | 3 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 195,743 | 181,277 | 299 µs | 443 µs | 728 µs | 310 MB | 1.0 | 0.8 | — | 0 |
| seroni-go-heap | 121,020 | 120,339 | 531 µs | 930 µs | 1.47 ms | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 220,712 | 201,443 | 268 µs | 375 µs | 531 µs | 3 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 54,261 | 17,199 | 1.16 ms | 1.38 ms | 1.93 ms | 333 MB | 1.0 | 3.3 | — | 0 |
| seroni-go-heap | 41,960 | 44,363 | 1.43 ms | 1.91 ms | 3.53 ms | 26 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 45,328 | 47,955 | 1.44 ms | 1.63 ms | 2.01 ms | 4 MB | 1.0 | 0.0 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 13,148 | 8,987 | 4.81 ms | 5.52 ms | 6.88 ms | 333 MB | 1.0 | 6.1 | — | 0 |
| seroni-go-heap | 10,708 | 10,835 | 5.67 ms | 7.79 ms | 9.00 ms | 31 MB | 1.0 | 0.0 | — | 0 |
| seroni-rust | 13,490 | 13,630 | 4.75 ms | 5.19 ms | 5.78 ms | 4 MB | 1.0 | 0.0 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 3,885 | 3,875 | 13.10 ms | 151.28 ms | 283.64 ms | 345 MB | 0.3 | 9.5 | — | 0 |
| seroni-go-heap | 3,513 | 4,346 | 14.90 ms | 142.07 ms | 284.32 ms | 27 MB | 0.4 | 3.3 | — | 0 |
| seroni-rust | 3,396 | 4,368 | 14.38 ms | 130.81 ms | 266.03 ms | 4 MB | 0.3 | 1.8 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| seroni-java-iouring | io.logres:seroni-http/data 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5 (io_uring) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=4010 MB, CICompilerCount=2 | Optimized Seroni Java on Vert.x 5 with Netty Linux io_uring transport (`HTTP_IO_TRANSPORT=io_uring`, `seccomp=unconfined`). |
| seroni-go-heap | seroni.logres.io/go (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (`GOGC=400`, `GOMEMLIMIT=256MiB`) to eliminate GC-assist thrashing on 4 CPUs. |
| seroni-rust | seroni-http/db 0.6.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full framework middleware (correlation IDs, metrics, health checks, drain signal). |
