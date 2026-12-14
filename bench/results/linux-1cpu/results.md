# Cross-framework benchmark results

Run 2026-12-14 10:03 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 3072.00M  used = 2138.69M  free = 933.31M  (encrypted). Load: `wrk -t4 -c64 -d10s --latency` after a 3s cold run (reported as "First 3s") and a 8s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 0.0 s | 14 MB | 745 ms | 793 ms | 125 MB | 149 MB | 334 MB | 357 MB | 26 / 29 | 1 | 16 | 434 MB | 350 MB |
| seroni-native-pgo | 0.0 s | 47 MB | 48 ms | 67 ms | 7 MB | 35 MB | 24 MB | 53 MB | 8 / 10 | 1 | 16 | 140 MB | 33 MB |
| seroni-ts-bun | 0.0 s | 0 MB | 56 ms | 66 ms | 8 MB | 37 MB | 32 MB | 69 MB | 4 / 6 | 1 | 16 | 202 MB | 51 MB |
| seroni-ts-bun-aot | 0.0 s | 105 MB | 56 ms | 71 ms | 8 MB | 37 MB | 30 MB | 68 MB | 4 / 6 | 1 | 17 | 198 MB | 51 MB |
| seroni-ts-node | 0.0 s | 91 MB | 84 ms | 100 ms | 18 MB | 62 MB | 202 MB | 252 MB | 7 / 7 | 1 | 16 | 340 MB | 210 MB |
| laravel-rust | 0.0 s | 55 MB | 46 ms | 48 ms | 16 MB | 33 MB | 21 MB | 39 MB | 3 / 3 | 1 | 16 | 148 MB | 32 MB |
| laravel-go | 0.0 s | 47 MB | 41 ms | 58 ms | 3 MB | 23 MB | 19 MB | 41 MB | 5 / 6 | 1 | 16 | 140 MB | 33 MB |
| laravel-php | 0.0 s | 0 MB | 861 ms | 912 ms | 403 MB | 1097 MB | 515 MB | 1242 MB | 39 / 39 | 23 | 16 | 607 MB | 527 MB |

## `GET /api/text`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 219,857 | 130,211 | 263 µs | 430 µs | 2.19 ms | 318 MB | 1.0 | 1.3 | — | 0 |
| seroni-native-pgo | 155,965 | 154,287 | 373 µs | 695 µs | 1.35 ms | 11 MB | 1.0 | 1.6 | — | 0 |
| seroni-ts-bun | 166,954 | 166,384 | 354 µs | 489 µs | 827 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 149,748 | 151,815 | 403 µs | 545 µs | 920 µs | 22 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 158,194 | 163,888 | 388 µs | 501 µs | 775 µs | 27 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 162,825 | 177,024 | 375 µs | 480 µs | 636 µs | 15 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 70,980 | 72,239 | 715 µs | 1.60 ms | 2.02 ms | 10 MB | 1.0 | 0.0 | — | 0 |
| laravel-php | 2,141 | 2,494 | 27.34 ms | 105.20 ms | 586.60 ms | 434 MB | 1.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 226,629 | 236,455 | 260 µs | 408 µs | 674 µs | 257 MB | 1.0 | 1.2 | — | 0 |
| seroni-native-pgo | 170,497 | 158,636 | 329 µs | 661 µs | 1.32 ms | 11 MB | 1.0 | 1.4 | — | 0 |
| seroni-ts-bun | 157,761 | 160,286 | 373 µs | 526 µs | 980 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 153,992 | 150,314 | 388 µs | 543 µs | 990 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 153,071 | 160,546 | 399 µs | 516 µs | 788 µs | 27 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 164,276 | 159,222 | 370 µs | 470 µs | 638 µs | 15 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 61,924 | 62,975 | 833 µs | 1.75 ms | 2.29 ms | 10 MB | 1.0 | 0.0 | — | 0 |
| laravel-php | 2,102 | 2,137 | 27.91 ms | 79.91 ms | 588.10 ms | 434 MB | 1.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 230,522 | 220,130 | 258 µs | 395 µs | 669 µs | 248 MB | 1.0 | 1.2 | — | 0 |
| seroni-native-pgo | 166,939 | 178,547 | 337 µs | 666 µs | 1.26 ms | 11 MB | 1.0 | 1.5 | — | 0 |
| seroni-ts-bun | 147,634 | 158,789 | 405 µs | 558 µs | 930 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 157,144 | 156,737 | 376 µs | 511 µs | 860 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 161,404 | 158,958 | 372 µs | 479 µs | 752 µs | 27 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 150,294 | 150,382 | 412 µs | 502 µs | 654 µs | 15 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 68,550 | 70,874 | 747 µs | 1.64 ms | 2.10 ms | 10 MB | 1.0 | 0.0 | — | 0 |
| laravel-php | 2,059 | 2,244 | 28.38 ms | 107.64 ms | 606.00 ms | 434 MB | 1.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 61,891 | 26,426 | 1.02 ms | 1.19 ms | 1.66 ms | 299 MB | 1.0 | 3.3 | — | 0 |
| seroni-native-pgo | 51,651 | 50,368 | 1.17 ms | 1.57 ms | 2.72 ms | 17 MB | 1.0 | 3.6 | — | 0 |
| seroni-ts-bun | 49,620 | 51,117 | 1.22 ms | 1.62 ms | 2.23 ms | 25 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 54,778 | 49,957 | 1.12 ms | 1.47 ms | 1.99 ms | 26 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 23,246 | 22,189 | 2.43 ms | 4.29 ms | 11.85 ms | 197 MB | 1.0 | 0.1 | — | 0 |
| laravel-rust | 47,432 | 45,239 | 1.34 ms | 1.57 ms | 1.85 ms | 18 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 31,332 | 32,297 | 1.74 ms | 4.14 ms | 6.93 ms | 15 MB | 1.0 | 0.0 | — | 0 |
| laravel-php | 1,251 | 1,242 | 47.84 ms | 62.15 ms | 688.38 ms | 485 MB | 1.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 13,923 | 5,141 | 4.52 ms | 5.20 ms | 6.42 ms | 332 MB | 1.0 | 8.1 | — | 0 |
| seroni-native-pgo | 9,849 | 10,315 | 6.32 ms | 8.03 ms | 10.52 ms | 24 MB | 1.0 | 7.9 | — | 0 |
| seroni-ts-bun | 9,693 | 9,797 | 6.33 ms | 9.59 ms | 12.86 ms | 31 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 9,586 | 9,594 | 6.42 ms | 9.62 ms | 12.75 ms | 30 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 5,304 | 5,019 | 10.07 ms | 19.59 ms | 30.75 ms | 202 MB | 1.0 | 0.3 | — | 0 |
| laravel-rust | 12,022 | 12,033 | 5.29 ms | 5.88 ms | 6.39 ms | 21 MB | 1.0 | 0.0 | — | 0 |
| laravel-go | 6,122 | 6,158 | 10.10 ms | 15.54 ms | 22.31 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| laravel-php | 389 | 378 | 160.20 ms | 176.28 ms | 681.38 ms | 496 MB | 1.0 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 3,440 | 3,600 | 15.45 ms | 123.81 ms | 266.63 ms | 334 MB | 0.3 | 10.4 | — | 0 |
| seroni-native-pgo | 7,238 | 4,012 | 8.53 ms | 11.12 ms | 13.68 ms | 17 MB | 0.7 | 12.6 | — | 0 |
| seroni-ts-bun | 6,960 | 6,077 | 9.01 ms | 11.13 ms | 13.95 ms | 32 MB | 0.8 | 0.8 | — | 0 |
| seroni-ts-bun-aot | 3,431 | 6,453 | 15.36 ms | 140.49 ms | 277.74 ms | 30 MB | 0.4 | 0.8 | — | 0 |
| seroni-ts-node | 3,200 | 3,079 | 17.12 ms | 70.14 ms | 281.20 ms | 201 MB | 0.7 | 1.3 | — | 0 |
| laravel-rust | 7,844 | 6,931 | 7.91 ms | 9.90 ms | 13.77 ms | 19 MB | 0.8 | 0.9 | — | 0 |
| laravel-go | 5,067 | 6,989 | 11.22 ms | 24.64 ms | 92.72 ms | 16 MB | 0.6 | 2.6 | — | 0 |
| laravel-php | 586 | 613 | 104.62 ms | 121.47 ms | 665.05 ms | 515 MB | 1.0 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| seroni-default-jvm | Seroni 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=4010 MB, CICompilerCount=2 | The same app with no tuning flags and no AOT cache (native access is enabled, as it is for every Seroni launch): the collector, heap limit and thread counts are what the JDK derives from four CPUs. |
| seroni-native-pgo | Seroni 0.1.0-SNAPSHOT, Oracle GraalVM 25 native-image, Vert.x 5.2.3 | `/app/seroni-bench -Xmx64m serve` |  | The native image again, built twice: first instrumented (`--pgo-instrument`) and run under the benchmark's routes on the same four CPUs to record a profile, then for real with that profile (`--pgo`) and `-march=native`, so it runs only on this kind of CPU. Serial GC with a 64 MB heap cap, as the plain native image. |
| seroni-ts-bun | Seroni TS 0.1.0, Bun 1.4, Bun.serve, Bun.SQL | `bun /app/main.js` |  | Seroni TypeScript in Linux container on Bun with native Zig Bun.serve + Bun.SQL (16-connection pool). |
| seroni-ts-bun-aot | Seroni TS 0.1.0, Bun AOT (--compile --bytecode), Bun.serve, Bun.SQL | `/app/seroni-ts-bench` |  | Seroni TypeScript cross-compiled with Bun AOT (`bun build --compile --bytecode --target=bun-linux-arm64|x64`) into a standalone Linux binary on debian:bookworm-slim. |
| seroni-ts-node | Seroni TS 0.1.0, Node.js 24/26, uWebSockets.js 20.72, postgres.js 3.4 | `node /app/main.js` |  | Seroni TypeScript in Linux container on Node.js with uWebSockets.js + postgres.js (16-connection pool). |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock `laravel new --rust` app (mimalloc, Tokio with one worker per CPU it can see, default release profile), compiled inside `rust:1.100.1-slim-bookworm` from the crates already on the Mac and copied onto `debian:bookworm-slim`. The session guard was removed from `src/app.rs` because the benchmark's `users` table has no password column; it only affected web routes. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns. |
| laravel-go | go.laravel.com v0.3.0, Go 1.27.4 | `/app/app` |  | Stock `laravel new --go` app, cross-compiled on the Mac for Linux with `go build -a` (every package, the standard library included) and copied onto `debian:bookworm-slim` with its `public` and `storage` directories. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns, as the framework's docs ask. |
| laravel-php | laravel/framework v13.46.0, laravel/octane v2.27.0, Swoole (pecl, in serversideup/php:8.4-cli), PHP 8.4 (OPcache on, JIT off) | `php artisan octane:start --server=swoole --host=0.0.0.0 --port=8104 --workers=16 --task-workers=4` |  | Stock `laravel new --php` app (no starter kit) on Laravel Octane with Swoole, in `serversideup/php:8.4-cli` with the Swoole extension added. 16 workers, so that it holds the same 16 database connections as the others (one per worker; Octane's own default is one worker per core), and 4 task workers, which is what Octane starts on a four-core machine (inside a container Swoole counts the host's CPUs instead). Octane's defaults otherwise, including a worker restart every 500 requests. `composer install --no-dev` and `artisan optimize` run when the image is built, with the benchmark's environment written to `.env` so the cached configuration is the one that runs. |
