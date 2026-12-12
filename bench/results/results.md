# Cross-framework benchmark results

Run 2026-12-12 12:08 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Load: `wrk -t4 -c64 -d15s --latency` after a 5s warm-up; every figure is the median of 3 rounds.

## Footprint

| App | Build | Package | Start-up | Idle memory | Peak memory under load | Processes |
|---|---:|---:|---:|---:|---:|---:|
| larajava | 4.8 s | 15 MB | 504 ms | 77 MB | 154 MB | 1 |
| larajava-vertx-sql | 5.3 s | 15 MB | 402 ms | 99 MB | 153 MB | 1 |
| larajava-default-jvm | 4.5 s | 15 MB | 428 ms | 117 MB | 204 MB | 1 |
| laravel-go | 10.3 s | 49 MB | 105 ms | 18 MB | 54 MB | 1 |
| laravel-rust | 58.1 s | 48 MB | 145 ms | 14 MB | 42 MB | 1 |
| laravel-php | 2.5 s | 29 MB | 1163 ms | 803 MB | 935 MB | 33 |

## `GET /api/text`

| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| larajava | 121,558 | 513 µs | 773 µs | 1.14 ms | 144 MB | 1.5 | 0 |
| larajava-vertx-sql | 128,848 | 525 µs | 681 µs | 1.12 ms | 148 MB | 1.6 | 0 |
| larajava-default-jvm | 117,886 | 552 µs | 751 µs | 1.22 ms | 203 MB | 1.5 | 0 |
| laravel-go | 107,719 | 541 µs | 870 µs | 1.44 ms | 41 MB | 6.0 | 0 |
| laravel-rust | 128,926 | 479 µs | 557 µs | 644 µs | 24 MB | 2.8 | 0 |
| laravel-php | 18,336 | 2.09 ms | 21.17 ms | 57.08 ms | 935 MB | — | 0 |

## `GET /api/json`

| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| larajava | 122,688 | 517 µs | 769 µs | 1.11 ms | 88 MB | 1.6 | 0 |
| larajava-vertx-sql | 116,472 | 552 µs | 705 µs | 1.12 ms | 109 MB | 1.5 | 0 |
| larajava-default-jvm | 112,034 | 566 µs | 750 µs | 1.21 ms | 156 MB | 1.5 | 0 |
| laravel-go | 108,297 | 535 µs | 910 µs | 1.43 ms | 41 MB | 6.2 | 0 |
| laravel-rust | 130,169 | 471 µs | 547 µs | 656 µs | 25 MB | 2.8 | 0 |
| laravel-php | 17,414 | 2.23 ms | 20.26 ms | 66.25 ms | 767 MB | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| larajava | 117,007 | 533 µs | 846 µs | 1.19 ms | 94 MB | 1.5 | 0 |
| larajava-vertx-sql | 123,381 | 533 µs | 720 µs | 1.12 ms | 83 MB | 1.5 | 0 |
| larajava-default-jvm | 112,619 | 562 µs | 797 µs | 1.20 ms | 129 MB | 1.5 | 0 |
| laravel-go | 108,324 | 537 µs | 870 µs | 1.44 ms | 41 MB | 6.0 | 0 |
| laravel-rust | 131,030 | 473 µs | 538 µs | 634 µs | 25 MB | 2.9 | 0 |
| laravel-php | 17,696 | 2.23 ms | 19.23 ms | 62.02 ms | 796 MB | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| larajava | 40,152 | 1.54 ms | 2.28 ms | 3.78 ms | 141 MB | 3.4 | 0 |
| larajava-vertx-sql | 46,299 | 1.33 ms | 1.65 ms | 2.09 ms | 146 MB | 2.6 | 0 |
| larajava-default-jvm | 41,906 | 1.48 ms | 2.21 ms | 3.49 ms | 184 MB | 3.5 | 0 |
| laravel-go | 37,823 | 1.47 ms | 3.35 ms | 6.18 ms | 47 MB | 3.9 | 0 |
| laravel-rust | 44,991 | 1.38 ms | 1.62 ms | 2.06 ms | 33 MB | 2.9 | 0 |
| laravel-php | 6,451 | 9.13 ms | 12.66 ms | 76.26 ms | 816 MB | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| larajava | 9,728 | 5.99 ms | 11.97 ms | 19.73 ms | 149 MB | 3.0 | 0 |
| larajava-vertx-sql | 9,132 | 6.88 ms | 7.68 ms | 11.42 ms | 153 MB | 2.0 | 0 |
| larajava-default-jvm | 10,066 | 5.83 ms | 11.54 ms | 18.97 ms | 188 MB | 3.0 | 0 |
| laravel-go | 8,982 | 6.72 ms | 10.66 ms | 15.66 ms | 54 MB | 3.9 | 0 |
| laravel-rust | 10,921 | 5.73 ms | 6.41 ms | 8.81 ms | 42 MB | 2.3 | 0 |
| laravel-php | 1,816 | 33.56 ms | 41.69 ms | 95.79 ms | 770 MB | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| larajava | 5,613 | 9.90 ms | 23.08 ms | 54.33 ms | 129 MB | 1.5 | 0 |
| larajava-vertx-sql | 4,190 | 14.08 ms | 21.61 ms | 100.26 ms | 144 MB | 0.9 | 0 |
| larajava-default-jvm | 5,690 | 9.76 ms | 22.98 ms | 76.44 ms | 172 MB | 1.5 | 0 |
| laravel-go | 4,178 | 13.58 ms | 28.93 ms | 102.23 ms | 48 MB | 1.6 | 0 |
| laravel-rust | 5,095 | 11.11 ms | 18.00 ms | 81.56 ms | 39 MB | 1.2 | 0 |
| laravel-php | 2,096 | 27.62 ms | 39.88 ms | 135.10 ms | 831 MB | — | 0 |

## What was run

| App | Versions | Start command | Notes |
|---|---|---|---|
| larajava | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5.2.3 | `java -XX:+UseSerialGC -Xmx256m -cp build/install/larajava-bench/lib/* app.Main serve` | JDBC/HikariCP on virtual threads. Serial GC with a 256 MB heap cap; the JDK is not counted in the package size. |
| larajava-vertx-sql | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5.2.3 | `java -XX:+UseSerialGC -Xmx256m -cp build/install/larajava-bench/lib/* app.Main serve` | The same app with the Vert.x SQL client (`VertxDatabase::boot`) instead of JDBC. |
| larajava-default-jvm | Larajava 0.1.0-SNAPSHOT, Temurin 27.0.1, Vert.x 5.2.3 | `java -cp build/install/larajava-bench/lib/* app.Main serve` | The same app with no JVM flags at all: G1 and the JDK's default heap sizing for this machine. |
| laravel-go | go.laravel.com v0.3.0, Go 1.27.4 | `./app` | Stock `laravel new --go` app. `go build -a` recompiles every package, the standard library included, so the build figure is a full compile. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns, as the framework's docs ask. |
| laravel-rust | laravel-rust 0.3.0, Rust 1.100.1 | `target/release/laravel-rust` | Stock `laravel new --rust` app (mimalloc, Tokio with one worker per core, default release profile). The build compiles all 444 dependency crates from already-downloaded source. The session guard was removed from `src/app.rs` because the benchmark's `users` table has no password column; it only affected web routes. `DB_TIME_PRECISION=0` matches the schema's `timestamp(0)` columns. |
| laravel-php | laravel/framework v13.46.0, laravel/octane v2.27.0, Swoole 6.3.0, PHP 8.4.28 (NTS, OPcache on, JIT off) | `./bench/php-env php artisan octane:start --server=swoole --host=127.0.0.1 --port=8104 --workers=16` | Stock `laravel new --php` app (no starter kit) on Laravel Octane with Swoole: 16 workers, and Octane's defaults otherwise (one task worker per core, each worker recycled after 500 requests). Every command runs through `bench/php-env`, which points `PHP_INI_SCAN_DIR` at `bench/conf.d` so that only OPcache and Swoole are loaded and Xdebug is not; JIT is PHP's default (off). `composer install --no-dev` and `artisan optimize` are the build. `PGGSSENCMODE=disable` is a macOS workaround: libpq's GSS probe crashes in forked Swoole workers. |
