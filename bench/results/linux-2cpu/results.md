# Cross-framework benchmark results

Run 2026-12-14 09:45 on Apple M4 Pro (14 cores, 48 GB, macOS 27.2.1). PostgreSQL 18.6 in Docker. Apps with an image ran in Linux containers (OrbStack, Linux 7.2.12-orbstack-00394-gbecdd6130068, 14 CPUs; apps pinned to CPUs 0-1, wrk (wrk debian/4.1.0-3+b2) to 4-7, PostgreSQL to 8-12). Swap when the run began: total = 3072.00M  used = 2138.69M  free = 933.31M  (encrypted). Load: `wrk -t4 -c64 -d10s --latency` after a 3s cold run (reported as "First 3s") and a 8s warm-up; every figure is the median of 1 rounds.

Memory is the physical footprint: the dirty and compressed pages the process is charged for, summed over its process tree. Resident size is given beside it; it also counts file-backed pages and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the container peak is what its cgroup was charged, page cache and kernel memory included.

Start-up is from launching the process to its first `200`, as the median of each round's launches after the first. The first launch of a round is given beside it: it also pays for reading the program back from disk after the other apps have run.

## Footprint

| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 0.0 s | 14 MB | 516 ms | 742 ms | 129 MB | 153 MB | 463 MB | 487 MB | 27 / 31 | 1 | 16 | 434 MB | 472 MB |
| seroni-native-pgo | 0.0 s | 47 MB | 57 ms | 113 ms | 7 MB | 35 MB | 24 MB | 53 MB | 8 / 11 | 1 | 16 | 140 MB | 31 MB |
| seroni-ts-bun | 0.0 s | 0 MB | 54 ms | 65 ms | 8 MB | 37 MB | 32 MB | 71 MB | 5 / 5 | 1 | 16 | 202 MB | 51 MB |
| seroni-ts-bun-aot | 0.0 s | 105 MB | 49 ms | 59 ms | 8 MB | 38 MB | 32 MB | 70 MB | 5 / 6 | 1 | 16 | 198 MB | 54 MB |
| seroni-ts-node | 0.0 s | 91 MB | 83 ms | 83 ms | 18 MB | 62 MB | 221 MB | 270 MB | 7 / 7 | 1 | 16 | 340 MB | 229 MB |
| laravel-rust | 0.0 s | 55 MB | 46 ms | 60 ms | 16 MB | 33 MB | 25 MB | 43 MB | 4 / 4 | 1 | 16 | 148 MB | 40 MB |
| laravel-go | 0.0 s | 47 MB | 52 ms | 154 ms | 4 MB | 23 MB | 23 MB | 47 MB | 7 / 9 | 1 | 16 | 140 MB | 32 MB |
| laravel-php | 0.0 s | 0 MB | 596 ms | 812 ms | 407 MB | 1102 MB | 516 MB | 1244 MB | 39 / 39 | 23 | 16 | 607 MB | 528 MB |

## `GET /api/text`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 233,095 | 201,140 | 231 µs | 405 µs | 793 µs | 313 MB | 1.3 | 0.3 | — | 0 |
| seroni-native-pgo | 180,430 | 177,220 | 306 µs | 519 µs | 1.94 ms | 11 MB | 1.3 | 0.5 | — | 0 |
| seroni-ts-bun | 169,682 | 170,787 | 344 µs | 482 µs | 900 µs | 21 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 161,290 | 159,589 | 364 µs | 512 µs | 980 µs | 22 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 166,220 | 171,746 | 360 µs | 478 µs | 727 µs | 28 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 268,427 | 264,481 | 224 µs | 373 µs | 481 µs | 18 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 105,502 | 116,220 | 416 µs | 4.17 ms | 11.06 ms | 12 MB | 1.8 | 0.0 | — | 0 |
| laravel-php | 4,003 | 4,164 | 14.69 ms | 51.63 ms | 313.06 ms | 437 MB | 2.0 | — | — | 0 |

## `GET /api/json`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 240,897 | 232,554 | 252 µs | 385 µs | 757 µs | 250 MB | 1.3 | 0.2 | — | 0 |
| seroni-native-pgo | 177,374 | 188,170 | 333 µs | 560 µs | 3.09 ms | 12 MB | 1.3 | 0.4 | — | 0 |
| seroni-ts-bun | 162,027 | 166,566 | 362 µs | 506 µs | 930 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 159,525 | 154,669 | 368 µs | 522 µs | 1.01 ms | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 153,430 | 162,250 | 393 µs | 519 µs | 789 µs | 28 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 230,652 | 244,459 | 265 µs | 420 µs | 517 µs | 18 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 102,252 | 99,095 | 436 µs | 4.20 ms | 11.38 ms | 12 MB | 1.7 | 0.0 | — | 0 |
| laravel-php | 3,968 | 4,023 | 14.71 ms | 55.18 ms | 321.11 ms | 438 MB | 2.0 | — | — | 0 |

## `GET /api/echo/{name}/{number}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 237,730 | 248,857 | 264 µs | 374 µs | 757 µs | 245 MB | 1.2 | 0.2 | — | 0 |
| seroni-native-pgo | 198,104 | 194,222 | 262 µs | 489 µs | 2.26 ms | 13 MB | 1.3 | 0.4 | — | 0 |
| seroni-ts-bun | 156,271 | 157,976 | 376 µs | 518 µs | 970 µs | 20 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 151,662 | 133,307 | 389 µs | 534 µs | 990 µs | 19 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 156,176 | 160,319 | 387 µs | 496 µs | 761 µs | 28 MB | 1.0 | 0.0 | — | 0 |
| laravel-rust | 222,082 | 225,508 | 275 µs | 438 µs | 543 µs | 18 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 111,053 | 115,499 | 392 µs | 4.00 ms | 10.61 ms | 12 MB | 1.7 | 0.0 | — | 0 |
| laravel-php | 3,980 | 4,105 | 14.74 ms | 51.70 ms | 316.88 ms | 438 MB | 2.0 | — | — | 0 |

## `GET /api/posts/{post}`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 100,891 | 67,538 | 605 µs | 910 µs | 1.78 ms | 326 MB | 1.8 | 1.6 | — | 0 |
| seroni-native-pgo | 84,126 | 81,714 | 708 µs | 1.12 ms | 2.40 ms | 21 MB | 1.8 | 1.6 | — | 0 |
| seroni-ts-bun | 54,182 | 52,831 | 1.11 ms | 1.50 ms | 2.20 ms | 26 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-bun-aot | 51,979 | 52,404 | 1.15 ms | 1.60 ms | 2.29 ms | 25 MB | 1.0 | 0.0 | — | 0 |
| seroni-ts-node | 25,158 | 24,259 | 2.33 ms | 2.96 ms | 7.63 ms | 204 MB | 1.1 | 0.0 | — | 0 |
| laravel-rust | 60,660 | 63,804 | 1.05 ms | 1.37 ms | 1.56 ms | 20 MB | 2.0 | 0.0 | — | 0 |
| laravel-go | 43,066 | 42,631 | 1.22 ms | 3.66 ms | 7.66 ms | 17 MB | 1.6 | 0.1 | — | 0 |
| laravel-php | 2,387 | 2,383 | 25.18 ms | 35.83 ms | 318.97 ms | 489 MB | 2.0 | — | — | 0 |

## `GET /api/posts?page=N`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 23,539 | 15,503 | 2.79 ms | 3.75 ms | 5.96 ms | 462 MB | 1.9 | 7.1 | — | 0 |
| seroni-native-pgo | 17,515 | 17,252 | 3.59 ms | 5.49 ms | 8.04 ms | 24 MB | 1.8 | 6.5 | — | 0 |
| seroni-ts-bun | 10,186 | 10,351 | 6.04 ms | 9.06 ms | 11.92 ms | 32 MB | 1.1 | 0.1 | — | 0 |
| seroni-ts-bun-aot | 9,592 | 10,122 | 6.44 ms | 9.54 ms | 12.58 ms | 32 MB | 1.1 | 0.2 | — | 0 |
| seroni-ts-node | 5,995 | 5,865 | 9.62 ms | 15.14 ms | 20.28 ms | 220 MB | 1.1 | 0.1 | — | 0 |
| laravel-rust | 16,437 | 17,079 | 3.86 ms | 4.64 ms | 6.31 ms | 25 MB | 1.9 | 0.1 | — | 0 |
| laravel-go | 8,797 | 9,070 | 6.87 ms | 11.69 ms | 17.80 ms | 23 MB | 1.7 | 0.2 | — | 0 |
| laravel-php | 759 | 780 | 82.43 ms | 103.88 ms | 317.50 ms | 500 MB | 2.0 | — | — | 0 |

## `POST /api/posts/{post}/comments`

| App | Requests/s | First 3s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| seroni-default-jvm | 4,097 | 4,162 | 15.24 ms | 29.27 ms | 116.66 ms | 463 MB | 0.5 | 11.4 | — | 0 |
| seroni-native-pgo | 6,417 | 4,657 | 8.66 ms | 18.20 ms | 156.55 ms | 20 MB | 0.8 | 14.2 | — | 0 |
| seroni-ts-bun | 3,273 | 3,911 | 16.48 ms | 132.07 ms | 281.86 ms | 32 MB | 0.4 | 0.9 | — | 0 |
| seroni-ts-bun-aot | 6,683 | 4,051 | 8.79 ms | 12.35 ms | 192.47 ms | 31 MB | 0.7 | 1.0 | — | 0 |
| seroni-ts-node | 4,669 | 3,138 | 12.93 ms | 17.41 ms | 23.48 ms | 221 MB | 1.0 | 0.6 | — | 0 |
| laravel-rust | 3,503 | 4,349 | 12.95 ms | 98.53 ms | 262.12 ms | 23 MB | 0.6 | 1.7 | — | 0 |
| laravel-go | 6,804 | 6,392 | 8.79 ms | 15.46 ms | 23.28 ms | 18 MB | 1.0 | 1.8 | — | 0 |
| laravel-php | 1,156 | 1,212 | 51.21 ms | 76.20 ms | 186.21 ms | 516 MB | 1.9 | — | — | 0 |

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
