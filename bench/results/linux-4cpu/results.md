# Cross-framework benchmark results

Run 2026-12-12 22:25 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-3, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 6144.00M  used = 4785.31M  free = 1358.69M  (encrypted). Load: `wrk -t4 -c64 -d15s --latency` after a 5s cold run (reported as "First 5s") and a 20s warm-up; every figure is the median of 3 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 34.2 s | 65 MB | 176 ms | 197 ms | 60 MB | 89 MB | 168 MB | 188 MB | 23 / 28 | 1 | 16 | 485 MB | 220 MB |
| larajava-vertx-sql | 30.2 s | 64 MB | 179 ms | 194 ms | 60 MB | 88 MB | 111 MB | 132 MB | 25 / 28 | 1 | 16 | 484 MB | 159 MB |
| larajava-default-jvm | 2.9 s | 14 MB | 439 ms | 472 ms | 136 MB | 160 MB | 533 MB | 552 MB | 30 / 36 | 1 | 16 | 434 MB | 757 MB |
| larajava-native | 74.0 s | 67 MB | 41 ms | 55 ms | 7 MB | 46 MB | 30 MB | 65 MB | 9 / 14 | 1 | 16 | 160 MB | 62 MB |
| larajava-native-pgo | 160.0 s | 48 MB | 40 ms | 51 ms | 7 MB | 35 MB | 29 MB | 56 MB | 9 / 14 | 1 | 16 | 140 MB | 42 MB |
| laravel-go | 8.7 s | 47 MB | 40 ms | 51 ms | 3 MB | 23 MB | 29 MB | 43 MB | 7 / 12 | 1 | 16 | 140 MB | 60 MB |
| laravel-rust | 51.4 s | 55 MB | 40 ms | 45 ms | 16 MB | 33 MB | 30 MB | 41 MB | 6 / 6 | 1 | 16 | 148 MB | 58 MB |
| laravel-php | 3.9 s | 0 MB | 385 ms | 408 ms | 405 MB | 1098 MB | 514 MB | 1229 MB | 39 / 39 | 23 | 16 | 607 MB | 525 MB |

## `GET /api/text`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 333,444 | 296,098 | 148 µs | 679 µs | 3.58 ms | 74 MB | 2.2 | 0.2 | — | 0 |
| larajava-vertx-sql | 356,370 | 312,263 | 138 µs | 658 µs | 3.60 ms | 72 MB | 2.3 | 0.2 | — | 0 |
| larajava-default-jvm | 483,816 | 437,049 | 114 µs | 198 µs | 570 µs | 521 MB | 2.6 | 0.2 | — | 0 |
| larajava-native | 259,200 | 260,176 | 213 µs | 407 µs | 1.59 ms | 16 MB | 2.6 | 0.6 | — | 0 |
| larajava-native-pgo | 341,419 | 350,016 | 159 µs | 312 µs | 1.92 ms | 16 MB | 2.6 | 0.4 | — | 0 |
| laravel-go | 106,810 | 110,372 | 314 µs | 6.92 ms | 15.29 ms | 15 MB | 1.7 | 0.1 | — | 0 |
| laravel-rust | 392,196 | 400,688 | 148 µs | 257 µs | 446 µs | 20 MB | 3.2 | 0.0 | — | 0 |
| laravel-php | 8,696 | 8,890 | 6.59 ms | 29.81 ms | 155.92 ms | 434 MB | 4.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 334,758 | 338,980 | 147 µs | 543 µs | 3.53 ms | 94 MB | 2.6 | 0.2 | — | 0 |
| larajava-vertx-sql | 352,572 | 348,096 | 139 µs | 623 µs | 3.58 ms | 76 MB | 2.3 | 0.2 | — | 0 |
| larajava-default-jvm | 486,887 | 484,592 | 112 µs | 199 µs | 1.89 ms | 308 MB | 2.6 | 0.1 | — | 0 |
| larajava-native | 264,753 | 268,411 | 206 µs | 410 µs | 4.09 ms | 18 MB | 2.6 | 0.4 | — | 0 |
| larajava-native-pgo | 348,501 | 352,780 | 152 µs | 331 µs | 4.99 ms | 19 MB | 2.6 | 0.3 | — | 0 |
| laravel-go | 100,857 | 103,314 | 334 µs | 7.46 ms | 16.15 ms | 17 MB | 1.7 | 0.1 | — | 0 |
| laravel-rust | 388,853 | 401,166 | 151 µs | 253 µs | 425 µs | 20 MB | 3.4 | 0.0 | — | 0 |
| laravel-php | 8,685 | 8,810 | 6.59 ms | 34.46 ms | 157.63 ms | 434 MB | 4.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 335,391 | 345,699 | 146 µs | 814 µs | 3.66 ms | 113 MB | 2.2 | 0.2 | — | 0 |
| larajava-vertx-sql | 359,724 | 359,444 | 136 µs | 832 µs | 3.66 ms | 78 MB | 2.2 | 0.2 | — | 0 |
| larajava-default-jvm | 489,342 | 484,172 | 112 µs | 198 µs | 1.94 ms | 305 MB | 2.5 | 0.1 | — | 0 |
| larajava-native | 256,931 | 261,052 | 213 µs | 416 µs | 2.66 ms | 16 MB | 2.6 | 0.5 | — | 0 |
| larajava-native-pgo | 341,042 | 342,396 | 155 µs | 326 µs | 4.63 ms | 18 MB | 2.5 | 0.4 | — | 0 |
| laravel-go | 106,300 | 106,088 | 314 µs | 7.03 ms | 15.32 ms | 15 MB | 1.7 | 0.1 | — | 0 |
| laravel-rust | 372,191 | 384,012 | 157 µs | 264 µs | 436 µs | 20 MB | 3.4 | 0.0 | — | 0 |
| laravel-php | 8,556 | 8,645 | 6.69 ms | 31.64 ms | 156.37 ms | 434 MB | 4.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 111,785 | 100,926 | 508 µs | 1.03 ms | 4.00 ms | 140 MB | 3.0 | 1.3 | — | 0 |
| larajava-vertx-sql | 89,827 | 84,592 | 644 µs | 1.00 ms | 3.71 ms | 84 MB | 3.0 | 1.7 | — | 0 |
| larajava-default-jvm | 154,580 | 137,831 | 379 µs | 645 µs | 1.24 ms | 401 MB | 3.5 | 1.4 | — | 0 |
| larajava-native | 116,360 | 111,678 | 501 µs | 910 µs | 2.37 ms | 26 MB | 3.2 | 1.4 | — | 0 |
| larajava-native-pgo | 133,060 | 129,463 | 428 µs | 811 µs | 2.07 ms | 26 MB | 3.3 | 1.5 | — | 0 |
| laravel-go | 65,769 | 64,133 | 769 µs | 3.19 ms | 6.86 ms | 22 MB | 2.5 | 0.1 | — | 0 |
| laravel-rust | 96,879 | 97,625 | 644 µs | 786 µs | 1.31 ms | 24 MB | 3.7 | 0.1 | — | 0 |
| laravel-php | 5,307 | 5,342 | 11.37 ms | 18.43 ms | 129.09 ms | 486 MB | 4.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 23,200 | 22,349 | 2.41 ms | 6.34 ms | 11.76 ms | 165 MB | 3.1 | 10.6 | — | 0 |
| larajava-vertx-sql | 18,629 | 17,874 | 3.23 ms | 4.59 ms | 7.45 ms | 105 MB | 2.4 | 4.6 | — | 0 |
| larajava-default-jvm | 26,500 | 24,186 | 2.12 ms | 5.28 ms | 9.64 ms | 533 MB | 3.2 | 10.2 | — | 0 |
| larajava-native | 18,992 | 19,151 | 3.06 ms | 7.47 ms | 13.66 ms | 30 MB | 3.0 | 9.6 | — | 0 |
| larajava-native-pgo | 20,673 | 20,849 | 2.79 ms | 6.90 ms | 12.67 ms | 29 MB | 2.9 | 9.8 | — | 0 |
| laravel-go | 10,079 | 9,786 | 6.00 ms | 11.13 ms | 16.41 ms | 29 MB | 1.8 | 0.8 | — | 0 |
| laravel-rust | 22,731 | 22,747 | 2.58 ms | 3.78 ms | 4.80 ms | 30 MB | 3.1 | 0.4 | — | 0 |
| laravel-php | 1,622 | 1,633 | 38.54 ms | 48.18 ms | 109.72 ms | 496 MB | 3.9 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 5,319 | 6,273 | 9.57 ms | 66.95 ms | 279.93 ms | 168 MB | 0.8 | 15.3 | — | 0 |
| larajava-vertx-sql | 6,366 | 8,617 | 7.28 ms | 22.35 ms | 112.75 ms | 109 MB | 0.9 | 9.6 | — | 0 |
| larajava-default-jvm | 4,328 | 7,781 | 11.83 ms | 45.02 ms | 190.23 ms | 496 MB | 0.6 | 14.0 | — | 0 |
| larajava-native | 4,533 | 4,751 | 11.41 ms | 76.69 ms | 278.97 ms | 24 MB | 0.9 | 15.3 | — | 0 |
| larajava-native-pgo | 5,399 | 4,980 | 9.54 ms | 54.03 ms | 278.38 ms | 24 MB | 0.9 | 16.2 | — | 0 |
| laravel-go | 5,112 | 7,681 | 10.79 ms | 27.50 ms | 103.16 ms | 22 MB | 0.7 | 3.1 | — | 0 |
| laravel-rust | 5,300 | 7,954 | 7.87 ms | 52.12 ms | 286.74 ms | 28 MB | 0.7 | 3.1 | — | 0 |
| laravel-php | 2,131 | 2,072 | 26.70 ms | 46.84 ms | 309.47 ms | 514 MB | 3.2 | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| larajava | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED -XX:+UseSerialGC -Xmx64m -XX:CICompilerCount=2 -XX:+UseCompactObjectHeaders -XX:TrimNativeHeapInterval=1000 -XX:AOTCache=app.aot -XX:AOTMode=on @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseSerialGC=true, MaxHeapSize=64 MB, CICompilerCount=2, AOTCache=on | JDBC/HikariCP on virtual threads, on the lean JVM settings: Serial GC, a 64 MB heap cap, two JIT compiler threads, native-heap trimming once a second, `MALLOC_ARENA_MAX=2`, and an AOT cache recorded in the image's own JDK during the build. The image is the stock Temurin JDK image plus the jars and the cache. |
| larajava-vertx-sql | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED -XX:+UseSerialGC -Xmx64m -XX:CICompilerCount=2 -XX:+UseCompactObjectHeaders -XX:TrimNativeHeapInterval=1000 -XX:AOTCache=app.aot -XX:AOTMode=on @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseSerialGC=true, MaxHeapSize=64 MB, CICompilerCount=2, AOTCache=on | The same app and JVM settings with the Vert.x SQL client (`VertxDatabase::boot`) instead of JDBC. |
| larajava-default-jvm | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1 (eclipse-temurin:27-jdk), Vert.x 5.2.3 | `java --enable-native-access=ALL-UNNAMED @classpath.args app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=4010 MB, CICompilerCount=3 | The same app with no tuning flags and no AOT cache (native access is enabled, as it is for every Larajava launch): the collector, heap limit and thread counts are what the JDK derives from four CPUs. |
| larajava-native | Larajava 0.1.0-SNAPSHOT, Oracle GraalVM 25 native-image, Vert.x 5.2.3 | `/app/larajava-bench -Xmx64m serve` |  | The same app (JDBC) compiled by Oracle GraalVM `native-image` inside its Linux image: default optimisation level, no profile-guided optimisation, Serial GC with a 64 MB heap cap, at Java 25 class-file level. It runs on `debian:bookworm-slim`. |
| larajava-native-pgo | Larajava 0.1.0-SNAPSHOT, Oracle GraalVM 25 native-image, Vert.x 5.2.3 | `/app/larajava-bench -Xmx64m serve` |  | The native image again, built twice: first instrumented (`--pgo-instrument`) and run under the benchmark's routes on the same four CPUs to record a profile, then for real with that profile (`--pgo`) and `-march=native`, so it runs only on this kind of CPU. Serial GC with a 64 MB heap cap, as the plain native image. |
| laravel-go | go.laravel.com v0.3.0, Go 1.27.4 | `/app/app` |  | Stock `laravel new --go` app, cross-compiled on the Mac for Linux with `go build -a` (every package, the standard library included) and copied onto `debian:bookworm-slim` with its `public` and `storage` directories. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns, as the framework's docs ask. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `/app/laravel-rust` |  | Stock `laravel new --rust` app (mimalloc, Tokio with one worker per CPU it can see, default release profile), compiled inside `rust:1.100.1-slim-bookworm` from the crates already on the Mac and copied onto `debian:bookworm-slim`. The session guard was removed from `src/app.rs` because the benchmark's `users` table has no password column; it only affected web routes. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns. |
| laravel-php | laravel/framework v13.46.0, laravel/octane v2.27.0, Swoole (pecl, in serversideup/php:8.4-cli), PHP 8.4 (OPcache on, JIT off) | `php artisan octane:start --server=swoole --host=0.0.0.0 --port=8104 --workers=16 --task-workers=4` |  | Stock `laravel new --php` app (no starter kit) on Laravel Octane with Swoole, in `serversideup/php:8.4-cli` with the Swoole extension added. 16 workers, so that it holds the same 16 database connections as the others (one per worker; Octane's own default is one worker per core), and 4 task workers, which is what Octane starts on a four-core machine (inside a container Swoole counts the host's CPUs instead). Octane's defaults otherwise, including a worker restart every 500 requests. `composer install --no-dev` and `artisan optimize` run when the image is built, with the benchmark's environment written to `.env` so the cached configuration is the one that runs. |
