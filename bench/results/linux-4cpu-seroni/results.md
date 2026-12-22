# Cross-framework benchmark results

Run 2026-12-14 17:21 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 2048.00M  used = 748.19M  free = 1299.81M  (encrypted). Load: `wrk -t4 -c64 -d10s --latency` after a 3s cold run (reported as "First 3s") and a 8s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 0.0 s | 18 MB | 478 ms | 652 ms | 147 MB | 171 MB | 763 MB | 787 MB | 31 / 37 | 1 | 16 | 437 MB | 927 MB |
| seroni-go-heap | 0.0 s | 18 MB | 49 ms | 68 ms | 4 MB | 14 MB | 35 MB | 46 MB | 8 / 12 | 1 | 16 | 110 MB | 59 MB |
| seroni-rust | 0.0 s | 0 MB | 44 ms | 50 ms | 1 MB | 7 MB | 10 MB | 16 MB | 5 / 5 | 1 | 16 | 113 MB | 18 MB |

## `GET /api/text`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 423,986 | 326,288 | 134 µs | 191 µs | 695 µs | 763 MB | 2.8 | 0.1 | — | 0 |
| seroni-go-heap | 345,332 | 354,960 | 156 µs | 731 µs | 4.19 ms | 23 MB | 3.2 | 0.0 | — | 0 |
| seroni-rust | 416,613 | 420,792 | 135 µs | 257 µs | 558 µs | 5 MB | 2.7 | 0.0 | — | 0 |

## `GET /api/json`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 403,755 | 405,568 | 142 µs | 205 µs | 1.15 ms | 527 MB | 2.9 | 0.1 | — | 0 |
| seroni-go-heap | 287,208 | 287,920 | 187 µs | 1.03 ms | 4.51 ms | 23 MB | 3.1 | 0.0 | — | 0 |
| seroni-rust | 398,047 | 429,997 | 143 µs | 268 µs | 631 µs | 6 MB | 2.7 | 0.0 | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 407,531 | 414,040 | 140 µs | 200 µs | 870 µs | 517 MB | 2.8 | 0.1 | — | 0 |
| seroni-go-heap | 327,223 | 324,202 | 164 µs | 850 µs | 4.30 ms | 28 MB | 3.1 | 0.0 | — | 0 |
| seroni-rust | 384,761 | 411,731 | 147 µs | 286 µs | 666 µs | 7 MB | 2.8 | 0.1 | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 139,451 | 106,370 | 415 µs | 817 µs | 1.68 ms | 528 MB | 3.5 | 1.5 | — | 0 |
| seroni-go-heap | 93,831 | 97,727 | 563 µs | 1.53 ms | 5.42 ms | 29 MB | 2.9 | 0.0 | — | 0 |
| seroni-rust | 57,185 | 56,028 | 990 µs | 1.60 ms | 2.09 ms | 9 MB | 2.3 | 0.4 | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 26,523 | 25,265 | 2.52 ms | 3.23 ms | 4.64 ms | 581 MB | 2.9 | 6.7 | — | 0 |
| seroni-go-heap | 17,274 | 17,077 | 3.12 ms | 6.43 ms | 10.84 ms | 35 MB | 1.9 | 0.4 | — | 0 |
| seroni-rust | 11,326 | 11,412 | 5.59 ms | 6.59 ms | 7.46 ms | 10 MB | 2.0 | 2.9 | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-java-iouring | 2,976 | 3,301 | 17.87 ms | 133.23 ms | 277.22 ms | 578 MB | 0.5 | 12.9 | — | 0 |
| seroni-go-heap | 2,990 | 3,419 | 17.02 ms | 128.60 ms | 273.23 ms | 31 MB | 0.4 | 4.8 | — | 0 |
| seroni-rust | 2,705 | 3,401 | 19.42 ms | 149.38 ms | 289.75 ms | 9 MB | 0.4 | 5.9 | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| seroni-java-iouring | io.logres:seroni-http/data 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5 (io_uring) | `java --enable-native-access=ALL-UNNAMED -cp /app/lib/* seronibench.Main` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=4010 MB, CICompilerCount=3 | Optimized Seroni Java on Vert.x 5 with Netty Linux io_uring transport (`HTTP_IO_TRANSPORT=io_uring`, `seccomp=unconfined`). |
| seroni-go-heap | seroni.logres.io/go (httpfw + pgxpool, GOGC=400 GOMEMLIMIT=256MiB), Go 1.27.4 | `/app/app` |  | Seroni Go with tuned Go heap (`GOGC=400`, `GOMEMLIMIT=256MiB`) to eliminate GC-assist thrashing on 4 CPUs. |
| seroni-rust | seroni-http/db 0.6.0, Rust 1.100, hyper + sqlx | `/app/seroni-bench` |  | Seroni Rust on hyper + sqlx with full framework middleware (correlation IDs, metrics, health checks, drain signal). |
