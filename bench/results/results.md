# Cross-framework benchmark results

Run 2026-12-12 15:38 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Swap when the run began: total = 68608.00M  used = 67775.31M  free = 832.69M  (encrypted). Load: `wrk -t4 -c64 -d15s --latency` after a 5s cold run (reported as "First 5s") and a 20s warm-up; every figure is the median of 3 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory.

## Footprint

| App | Build | Package | Start-up | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 33.6 s | 68 MB | 269 ms | 64 MB | 87 MB | 143 MB | 90 MB | 24 / 39 | 1 |
| larajava-vertx-sql | 32.2 s | 67 MB | 260 ms | 63 MB | 96 MB | 129 MB | 93 MB | 26 / 38 | 1 |
| larajava-default-jvm | 4.7 s | 15 MB | 518 ms | 125 MB | 131 MB | 212 MB | 129 MB | 39 / 58 | 1 |
| larajava-native | 65.9 s | 66 MB | 196 ms | 9 MB | 35 MB | 29 MB | 59 MB | 8 / 25 | 1 |
| laravel-go | 9.8 s | 49 MB | 90 ms | 10 MB | 20 MB | 34 MB | 53 MB | 9 / 26 | 1 |
| laravel-rust | 57.2 s | 48 MB | 81 ms | 10 MB | 14 MB | 41 MB | 43 MB | 16 / 16 | 1 |
| laravel-php | 2.8 s | 29 MB | 1133 ms | 857 MB | 802 MB | 983 MB | 809 MB | 51 / 51 | 33 |

## `GET /api/text`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 110,577 | 104,931 | 548 µs | 870 µs | 1.26 ms | 78 MB | 1.5 | 0.8 | 3.9 | 0 |
| larajava-vertx-sql | 133,297 | 112,512 | 485 µs | 683 µs | 1.10 ms | 77 MB | 1.5 | 0.8 | 3.8 | 0 |
| larajava-default-jvm | 127,019 | 108,886 | 514 µs | 707 µs | 1.15 ms | 167 MB | 1.5 | 0.8 | 3.9 | 0 |
| larajava-native | 88,666 | 92,485 | 605 µs | 1.07 ms | 1.79 ms | 14 MB | 1.5 | 1.2 | 4.8 | 0 |
| laravel-go | 108,723 | 106,952 | 538 µs | 860 µs | 1.40 ms | 25 MB | 6.0 | 2.2 | 7.0 | 0 |
| laravel-rust | 131,045 | 125,477 | 473 µs | 536 µs | 638 µs | 19 MB | 2.8 | 0.7 | 3.7 | 0 |
| laravel-php | 18,067 | 17,486 | 2.05 ms | 21.38 ms | 59.44 ms | 899 MB | — | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 119,203 | 135,804 | 519 µs | 790 µs | 1.16 ms | 84 MB | 1.6 | 0.7 | 3.8 | 0 |
| larajava-vertx-sql | 123,918 | 121,180 | 537 µs | 733 µs | 1.15 ms | 81 MB | 1.6 | 0.7 | 3.8 | 0 |
| larajava-default-jvm | 122,971 | 116,398 | 540 µs | 707 µs | 1.17 ms | 140 MB | 1.6 | 0.8 | 3.9 | 0 |
| larajava-native | 93,907 | 85,187 | 582 µs | 1.01 ms | 1.70 ms | 14 MB | 1.6 | 1.1 | 4.6 | 0 |
| laravel-go | 107,636 | 107,265 | 538 µs | 910 µs | 1.44 ms | 25 MB | 6.2 | 2.3 | 7.0 | 0 |
| laravel-rust | 129,724 | 129,255 | 477 µs | 550 µs | 644 µs | 19 MB | 2.8 | 0.7 | 3.7 | 0 |
| laravel-php | 18,060 | 18,425 | 2.12 ms | 20.74 ms | 58.98 ms | 899 MB | — | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 115,387 | 116,501 | 550 µs | 779 µs | 1.22 ms | 84 MB | 1.5 | 0.8 | 3.9 | 0 |
| larajava-vertx-sql | 121,862 | 112,675 | 540 µs | 745 µs | 1.16 ms | 83 MB | 1.5 | 0.8 | 3.8 | 0 |
| larajava-default-jvm | 113,666 | 119,142 | 545 µs | 760 µs | 1.16 ms | 145 MB | 1.5 | 0.8 | 3.9 | 0 |
| larajava-native | 90,805 | 94,195 | 599 µs | 1.06 ms | 1.82 ms | 14 MB | 1.5 | 1.1 | 4.7 | 0 |
| laravel-go | 107,712 | 106,989 | 543 µs | 860 µs | 1.41 ms | 25 MB | 6.0 | 2.3 | 7.0 | 0 |
| laravel-rust | 129,192 | 130,225 | 481 µs | 548 µs | 637 µs | 20 MB | 2.9 | 0.7 | 3.6 | 0 |
| laravel-php | 17,407 | 17,583 | 2.20 ms | 20.77 ms | 66.35 ms | 899 MB | — | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 40,827 | 36,101 | 1.52 ms | 2.27 ms | 3.56 ms | 100 MB | 3.5 | 4.5 | 15.6 | 0 |
| larajava-vertx-sql | 45,536 | 44,382 | 1.35 ms | 1.67 ms | 2.15 ms | 89 MB | 2.6 | 2.3 | 11.1 | 0 |
| larajava-default-jvm | 41,216 | 39,528 | 1.51 ms | 2.21 ms | 3.41 ms | 150 MB | 3.5 | 4.6 | 15.9 | 0 |
| larajava-native | 37,267 | 37,669 | 1.59 ms | 2.54 ms | 5.55 ms | 24 MB | 3.4 | 4.9 | 16.3 | 0 |
| laravel-go | 36,752 | 38,402 | 1.51 ms | 3.50 ms | 6.85 ms | 30 MB | 3.9 | 4.9 | 14.1 | 0 |
| laravel-rust | 44,509 | 44,212 | 1.40 ms | 1.64 ms | 2.01 ms | 29 MB | 3.0 | 1.8 | 7.9 | 0 |
| laravel-php | 6,570 | 6,534 | 9.10 ms | 12.38 ms | 83.43 ms | 953 MB | — | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 9,800 | 9,463 | 5.95 ms | 11.90 ms | 19.72 ms | 137 MB | 3.0 | 16.3 | 50.8 | 0 |
| larajava-vertx-sql | 8,233 | 7,850 | 7.40 ms | 9.38 ms | 16.96 ms | 123 MB | 1.8 | 9.7 | 38.7 | 0 |
| larajava-default-jvm | 9,949 | 9,256 | 5.86 ms | 11.69 ms | 19.97 ms | 208 MB | 2.9 | 16.4 | 51.4 | 0 |
| larajava-native | 8,319 | 8,134 | 7.05 ms | 13.89 ms | 25.43 ms | 29 MB | 3.0 | 18.0 | 54.5 | 0 |
| laravel-go | 9,052 | 9,082 | 6.67 ms | 10.59 ms | 15.37 ms | 34 MB | 4.0 | 19.2 | 42.7 | 0 |
| laravel-rust | 11,080 | 11,330 | 5.65 ms | 6.36 ms | 8.00 ms | 41 MB | 2.3 | 5.4 | 20.7 | 0 |
| laravel-php | 1,891 | 1,856 | 32.46 ms | 38.95 ms | 77.53 ms | 965 MB | — | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 5s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| larajava | 4,868 | 3,214 | 11.11 ms | 30.75 ms | 96.53 ms | 143 MB | 1.3 | 19.0 | 61.2 | 0 |
| larajava-vertx-sql | 4,113 | 5,359 | 13.45 ms | 24.03 ms | 98.16 ms | 129 MB | 0.9 | 13.5 | 55.6 | 0 |
| larajava-default-jvm | 3,925 | 3,197 | 13.53 ms | 41.88 ms | 153.25 ms | 201 MB | 1.0 | 18.6 | 61.0 | 0 |
| larajava-native | 4,134 | 3,492 | 13.10 ms | 37.93 ms | 117.30 ms | 20 MB | 1.3 | 21.1 | 67.0 | 0 |
| laravel-go | 4,032 | 3,353 | 13.91 ms | 31.21 ms | 120.03 ms | 31 MB | 1.5 | 29.1 | 61.2 | 0 |
| laravel-rust | 4,192 | 3,254 | 12.32 ms | 25.27 ms | 135.67 ms | 39 MB | 1.0 | 10.9 | 32.5 | 0 |
| laravel-php | 2,085 | 2,046 | 28.08 ms | 36.96 ms | 119.17 ms | 983 MB | — | — | — | 0 |

## What was run

| App | Versions | Start command | What the JVM reported | Notes |
|---|---|---|---|---|
| larajava | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5.2.3 | `java -XX:+UseSerialGC -Xmx64m -XX:CICompilerCount=2 -XX:+UseCompactObjectHeaders -XX:AOTCache=out/jdbc/app.aot -XX:AOTMode=on -cp out/jdbc/lib/* app.Main serve` | UseCompactObjectHeaders=true, UseSerialGC=true, MaxHeapSize=64 MB, CICompilerCount=2, AOTCache=on | JDBC/HikariCP on virtual threads, on a JVM sized for a small server instead of this machine: Serial GC, a 64 MB heap cap, two JIT compiler threads (the JVM picks four here, from the core count) and an AOT cache recorded during the build. `MallocSpaceEfficient=1` asks macOS's allocator to give freed memory back. The JDK is not counted in the package size. |
| larajava-vertx-sql | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5.2.3 | `java -XX:+UseSerialGC -Xmx64m -XX:CICompilerCount=2 -XX:+UseCompactObjectHeaders -XX:AOTCache=out/vertx/app.aot -XX:AOTMode=on -cp out/vertx/lib/* app.Main serve` | UseCompactObjectHeaders=true, UseSerialGC=true, MaxHeapSize=64 MB, CICompilerCount=2, AOTCache=on | The same app and JVM settings with the Vert.x SQL client (`VertxDatabase::boot`) instead of JDBC. |
| larajava-default-jvm | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5.2.3 | `java -cp out/default-jvm/lib/* app.Main serve` | UseCompactObjectHeaders=true, UseG1GC=true, MaxHeapSize=12288 MB, CICompilerCount=4 | The same app with no JVM flags and no AOT cache: G1, and the heap limit and thread counts the JDK derives from this machine. |
| larajava-native | Larajava 0.1.0-SNAPSHOT, Oracle GraalVM 25.0.4.1 native-image, Vert.x 5.2.3 | `out/native/larajava-bench -Xmx64m serve` |  | The same app (JDBC) compiled ahead of time by GraalVM `native-image`: default optimisation level, no profile-guided optimisation, Serial GC with a 64 MB heap cap. Compiled from the same source at Java 25 class-file level, because GraalVM 25 is the newest there is. |
| laravel-go | go.laravel.com v0.3.0, Go 1.27.4 | `./app` |  | Stock `laravel new --go` app. `go build -a` recompiles every package, the standard library included, so the build figure is a full compile. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns, as the framework's docs ask. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `target/release/laravel-rust` |  | Stock `laravel new --rust` app (mimalloc, Tokio with one worker per core, default release profile). The build compiles all 444 dependency crates from already-downloaded source. The session guard was removed from `src/app.rs` because the benchmark's `users` table has no password column; it only affected web routes. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns. |
| laravel-php | laravel/framework v13.46.0, laravel/octane v2.27.0, Swoole 6.3.0, PHP 8.4.28 (NTS, OPcache on, JIT off) | `./bench/php-env php artisan octane:start --server=swoole --host=127.0.0.1 --port=8104 --workers=16` |  | Stock `laravel new --php` app (no starter kit) on Laravel Octane with Swoole: 16 workers, and Octane's defaults otherwise (one task worker per core, each worker recycled after 500 requests). Every command runs through `bench/php-env`, which points `PHP_INI_SCAN_DIR` at `bench/conf.d` so that only OPcache and Swoole are loaded and Xdebug is not; JIT is PHP's default (off). `composer install --no-dev` and `artisan optimize` are the build. `PGGSSENCMODE=disable` is a macOS workaround: libpq's GSS probe crashes in forked Swoole workers. |
