# Cross-framework benchmark results

Run 2026-12-13 02:18 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 5120.00M  used = 3678.25M  free = 1441.75M  (encrypted). Load: `wrk -t4 -c64 -d15s --latency` after a 5s cold run (reported as "First 5s") and a 20s warm-up; every figure is the median of 3 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 33.2 s | 65 MB | 171 ms | 174 ms | 64 MB | 93 MB | 131 MB | 156 MB | 23 / 28 | 1 | 16 | 484 MB | 189 MB |
| larajava-vertx-sql | 29.2 s | 64 MB | 155 ms | 195 ms | 64 MB | 92 MB | 116 MB | 140 MB | 25 / 28 | 1 | 16 | 484 MB | 167 MB |
| larajava-default-jvm | 2.3 s | 14 MB | 426 ms | 474 ms | 136 MB | 160 MB | 598 MB | 613 MB | 30 / 36 | 1 | 16 | 434 MB | 751 MB |
| larajava-native | 65.4 s | 66 MB | 40 ms | 61 ms | 7 MB | 45 MB | 30 MB | 72 MB | 9 / 14 | 1 | 16 | 159 MB | 43 MB |
| larajava-native-pgo | 156.1 s | 47 MB | 41 ms | 54 ms | 7 MB | 35 MB | 30 MB | 57 MB | 9 / 14 | 1 | 16 | 140 MB | 38 MB |
| laravel-go | 9.0 s | 47 MB | 43 ms | 49 ms | 3 MB | 23 MB | 31 MB | 46 MB | 7 / 12 | 1 | 16 | 140 MB | 59 MB |
| laravel-rust | 48.2 s | 55 MB | 40 ms | 45 ms | 16 MB | 33 MB | 31 MB | 49 MB | 6 / 6 | 1 | 16 | 148 MB | 50 MB |
| laravel-php | 3.6 s | 0 MB | 379 ms | 414 ms | 405 MB | 1097 MB | 512 MB | 1236 MB | 39 / 39 | 23 | 16 | 607 MB | 526 MB |

## `GET /api/text`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 382,561 | 345,153 | 140 µs | 276 µs | 2.48 ms | 99 MB | 2.5 | 0.2 | — | 0 |
| larajava-vertx-sql | 394,127 | 354,391 | 135 µs | 271 µs | 2.52 ms | 98 MB | 2.5 | 0.2 | — | 0 |
| larajava-default-jvm | 477,963 | 446,164 | 116 µs | 201 µs | 455 µs | 512 MB | 2.6 | 0.2 | — | 0 |
| larajava-native | 260,616 | 265,731 | 211 µs | 403 µs | 1.47 ms | 16 MB | 2.6 | 0.6 | — | 0 |
| larajava-native-pgo | 343,100 | 351,732 | 159 µs | 311 µs | 1.95 ms | 16 MB | 2.6 | 0.4 | — | 0 |
| laravel-go | 107,450 | 107,722 | 312 µs | 7.00 ms | 15.32 ms | 15 MB | 1.7 | 0.1 | — | 0 |
| laravel-rust | 390,436 | 395,516 | 149 µs | 258 µs | 443 µs | 20 MB | 3.2 | 0.0 | — | 0 |
| laravel-php | 8,689 | 9,047 | 6.57 ms | 33.38 ms | 157.34 ms | 434 MB | 4.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 394,647 | 391,490 | 135 µs | 266 µs | 2.68 ms | 104 MB | 2.6 | 0.2 | — | 0 |
| larajava-vertx-sql | 405,611 | 412,544 | 131 µs | 262 µs | 2.63 ms | 100 MB | 2.6 | 0.2 | — | 0 |
| larajava-default-jvm | 486,375 | 488,919 | 112 µs | 197 µs | 1.95 ms | 310 MB | 2.6 | 0.1 | — | 0 |
| larajava-native | 263,187 | 271,960 | 204 µs | 414 µs | 4.13 ms | 18 MB | 2.6 | 0.4 | — | 0 |
| larajava-native-pgo | 351,399 | 353,706 | 150 µs | 329 µs | 5.04 ms | 19 MB | 2.6 | 0.3 | — | 0 |
| laravel-go | 100,698 | 102,961 | 333 µs | 7.40 ms | 16.10 ms | 14 MB | 1.7 | 0.1 | — | 0 |
| laravel-rust | 384,641 | 398,888 | 152 µs | 261 µs | 442 µs | 20 MB | 3.2 | 0.0 | — | 0 |
| laravel-php | 8,654 | 8,869 | 6.60 ms | 33.33 ms | 157.54 ms | 435 MB | 4.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 391,303 | 402,863 | 136 µs | 270 µs | 2.66 ms | 105 MB | 2.5 | 0.2 | — | 0 |
| larajava-vertx-sql | 408,397 | 425,125 | 130 µs | 261 µs | 2.67 ms | 102 MB | 2.5 | 0.2 | — | 0 |
| larajava-default-jvm | 483,401 | 484,768 | 113 µs | 199 µs | 1.92 ms | 306 MB | 2.5 | 0.1 | — | 0 |
| larajava-native | 259,100 | 269,202 | 211 µs | 409 µs | 2.04 ms | 16 MB | 2.6 | 0.5 | — | 0 |
| larajava-native-pgo | 348,596 | 350,341 | 154 µs | 309 µs | 3.65 ms | 17 MB | 2.6 | 0.4 | — | 0 |
| laravel-go | 106,423 | 105,874 | 316 µs | 7.07 ms | 15.50 ms | 15 MB | 1.7 | 0.1 | — | 0 |
| laravel-rust | 371,515 | 382,208 | 157 µs | 265 µs | 438 µs | 20 MB | 3.4 | 0.0 | — | 0 |
| laravel-php | 8,564 | 8,734 | 6.68 ms | 34.71 ms | 159.38 ms | 434 MB | 4.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 128,133 | 120,265 | 467 µs | 780 µs | 2.00 ms | 118 MB | 3.3 | 1.5 | — | 0 |
| larajava-vertx-sql | 97,763 | 92,492 | 632 µs | 782 µs | 1.47 ms | 107 MB | 3.2 | 1.8 | — | 0 |
| larajava-default-jvm | 158,142 | 144,201 | 377 µs | 636 µs | 1.13 ms | 424 MB | 3.5 | 1.6 | — | 0 |
| larajava-native | 121,496 | 121,931 | 486 µs | 860 µs | 2.21 ms | 26 MB | 3.3 | 1.5 | — | 0 |
| larajava-native-pgo | 135,412 | 136,993 | 430 µs | 784 µs | 1.98 ms | 26 MB | 3.3 | 1.5 | — | 0 |
| laravel-go | 64,939 | 64,125 | 780 µs | 3.24 ms | 7.00 ms | 24 MB | 2.5 | 0.1 | — | 0 |
| laravel-rust | 96,967 | 98,382 | 646 µs | 783 µs | 1.29 ms | 25 MB | 3.7 | 0.1 | — | 0 |
| laravel-php | 5,295 | 5,369 | 11.34 ms | 18.35 ms | 129.27 ms | 485 MB | 4.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 25,850 | 24,785 | 2.37 ms | 4.04 ms | 6.53 ms | 128 MB | 3.0 | 8.2 | — | 0 |
| larajava-vertx-sql | 21,789 | 21,460 | 2.76 ms | 3.45 ms | 6.76 ms | 113 MB | 2.5 | 5.0 | — | 0 |
| larajava-default-jvm | 27,684 | 25,403 | 2.25 ms | 3.66 ms | 5.26 ms | 598 MB | 2.9 | 8.3 | — | 0 |
| larajava-native | 20,600 | 20,857 | 2.98 ms | 5.22 ms | 8.75 ms | 30 MB | 2.9 | 7.1 | — | 0 |
| larajava-native-pgo | 22,123 | 22,241 | 2.78 ms | 4.79 ms | 8.15 ms | 30 MB | 2.8 | 7.6 | — | 0 |
| laravel-go | 9,852 | 9,778 | 6.09 ms | 11.32 ms | 16.57 ms | 31 MB | 1.9 | 0.8 | — | 0 |
| laravel-rust | 22,761 | 22,975 | 2.57 ms | 3.72 ms | 4.78 ms | 31 MB | 3.1 | 0.4 | — | 0 |
| laravel-php | 1,618 | 1,630 | 38.64 ms | 48.12 ms | 110.13 ms | 496 MB | 3.9 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 4,223 | 4,752 | 12.49 ms | 127.43 ms | 277.60 ms | 131 MB | 0.6 | 13.0 | — | 0 |
| larajava-vertx-sql | 5,983 | 5,524 | 7.93 ms | 26.88 ms | 132.75 ms | 116 MB | 0.8 | 9.7 | — | 0 |
| larajava-default-jvm | 6,756 | 7,115 | 7.94 ms | 20.36 ms | 103.97 ms | 573 MB | 1.0 | 17.0 | — | 0 |
| larajava-native | 3,530 | 4,365 | 14.86 ms | 66.00 ms | 277.43 ms | 20 MB | 0.6 | 12.7 | — | 0 |
| larajava-native-pgo | 6,318 | 8,021 | 8.36 ms | 21.79 ms | 101.30 ms | 24 MB | 1.1 | 16.7 | — | 0 |
| laravel-go | 4,984 | 7,521 | 10.92 ms | 31.21 ms | 109.31 ms | 22 MB | 0.7 | 3.1 | — | 0 |
| laravel-rust | 5,271 | 9,143 | 7.96 ms | 41.37 ms | 277.22 ms | 29 MB | 0.7 | 2.9 | — | 0 |
| laravel-php | 2,199 | 2,215 | 26.30 ms | 39.78 ms | 314.15 ms | 512 MB | 3.3 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| larajava | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED -XX:+UseSerialGC -Xmx64m -Xmn32m -XX:CICompilerCount=2 -XX:+UseCompactObjectHeaders -XX:TrimNativeHeapInterval=1000 -XX:AOTCache=app.aot -XX:AOTMode=on @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseSerialGC=true, MaxHeapSize=64 MB, CICompilerCount=2, AOTCache=on | JDBC on virtual threads (Larajava's own connection pool), on the lean JVM settings: Serial GC, a 64 MB heap cap of which 32 MB is the young generation, two JIT compiler threads, native-heap trimming once a second, `MALLOC_ARENA_MAX=2`, and an AOT cache recorded in the image's own JDK during the build. The image is the stock Temurin JDK image plus the jars and the cache. |
| larajava-vertx-sql | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED -XX:+UseSerialGC -Xmx64m -Xmn32m -XX:CICompilerCount=2 -XX:+UseCompactObjectHeaders -XX:TrimNativeHeapInterval=1000 -XX:AOTCache=app.aot -XX:AOTMode=on @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseSerialGC=true, MaxHeapSize=64 MB, CICompilerCount=2, AOTCache=on | The same app and JVM settings with the Vert.x SQL client (`VertxDatabase::boot`) instead of JDBC. |
| larajava-default-jvm | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=4010 MB, CICompilerCount=3 | The same app with no tuning flags and no AOT cache (native access is enabled, as it is for every Larajava launch): the collector, heap limit and thread counts are what the JDK derives from four CPUs. |
| larajava-native | Larajava 0.1.0-SNAPSHOT, Oracle GraalVM 25 native-image, Vert.x 5.2.3 | `/app/larajava-bench -Xmx64m serve` |  | The same app (JDBC) compiled by Oracle GraalVM `native-image` inside its Linux image: default optimisation level, no profile-guided optimisation, Serial GC with a 64 MB heap cap, at Java 25 class-file level. It runs on `debian:bookworm-slim`. |
| larajava-native-pgo | Larajava 0.1.0-SNAPSHOT, Oracle GraalVM 25 native-image, Vert.x 5.2.3 | `/app/larajava-bench -Xmx64m serve` |  | The native image again, built twice: first instrumented (`--pgo-instrument`) and run under the benchmark's routes on the same four CPUs to record a profile, then for real with that profile (`--pgo`) and `-march=native`, so it runs only on this kind of CPU. Serial GC with a 64 MB heap cap, as the plain native image. |
| laravel-go | go.laravel.com v0.3.0, Go 1.27.4 | `/app/app` |  | Stock `laravel new --go` app, cross-compiled on the Mac for Linux with `go build -a` (every package, the standard library included) and copied onto `debian:bookworm-slim` with its `public` and `storage` directories. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns, as the framework's docs ask. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock `laravel new --rust` app (mimalloc, Tokio with one worker per CPU it can see, default release profile), compiled inside `rust:1.100.1-slim-bookworm` from the crates already on the Mac and copied onto `debian:bookworm-slim`. The session guard was removed from `src/app.rs` because the benchmark's `users` table has no password column; it only affected web routes. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns. |
| laravel-php | laravel/framework v13.46.0, laravel/octane v2.27.0, Swoole (pecl, in serversideup/php:8.4-cli), PHP 8.4 (OPcache on, JIT off) | `php artisan octane:start --server=swoole --host=0.0.0.0 --port=8104 --workers=16 --task-workers=4` |  | Stock `laravel new --php` app (no starter kit) on Laravel Octane with Swoole, in `serversideup/php:8.4-cli` with the Swoole extension added. 16 workers, so that it holds the same 16 database connections as the others (one per worker; Octane's own default is one worker per core), and 4 task workers, which is what Octane starts on a four-core machine (inside a container Swoole counts the host's CPUs instead). Octane's defaults otherwise, including a worker restart every 500 requests. `composer install --no-dev` and `artisan optimize` run when the image is built, with the benchmark's environment written to `.env` so the cached configuration is the one that runs. |
