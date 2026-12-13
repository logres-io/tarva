# Cross-framework benchmark

The contract for `bench/`: the same small posts API built four times — on Larajava, Laravel Go,
Laravel Rust and Laravel PHP — against one PostgreSQL 18 server, driven by one harness on one
machine. It answers the "Still to measure" list in [performance.md](../performance.md): requests
per second cold and warm, latency, memory idle and under load, context switches and system
calls per request, threads, start-up time, build time and package size.

## Layout

| Path | What it holds |
|---|---|
| `bench/db/schema.sql`, `bench/db/seed.sql` | The one schema and the deterministic seed every app uses |
| `bench/apps/larajava` | Larajava app (Gradle subproject `:bench:apps:larajava`), built in four variants by `bench-build.sh` |
| `bench/apps/laravel-go` | Stock `laravel new --go` app plus the benchmark routes |
| `bench/apps/laravel-rust` | Stock `laravel new --rust` app plus the benchmark routes |
| `bench/apps/laravel-php` | Stock `laravel new --php` app (no starter kit) plus the benchmark routes, served by Octane |
| `bench/apps/<app>/bench.json` | How the harness builds, starts and sizes that app |
| `bench/docker` | The pinned run: a manifest per app that names a Linux image, and what builds the images |
| `bench/harness` | The harness: a zero-dependency Go program |
| `bench/results/` | Raw JSON per run and the generated Markdown table, for the run on the Mac |
| `bench/results/linux-4cpu/` | The same for the pinned run |

The three Laravel apps stay as the installer made them. Only what the benchmark needs is added
or changed, so memory, size and start-up are those of a real stock application.

## Database

PostgreSQL 18 (`postgres:18-alpine`) in Docker, container `larajava-bench-pg`, published on
`127.0.0.1:55432`, user `postgres`, trust authentication, no password. One database per app,
each created from the same template so every app starts from identical data:

| App | Database | `DATABASE_URL` |
|---|---|---|
| Larajava | `bench_larajava` | `postgres://postgres@127.0.0.1:55432/bench_larajava` |
| Laravel Go | `bench_go` | `postgres://postgres@127.0.0.1:55432/bench_go` |
| Laravel Rust | `bench_rust` | `postgres://postgres@127.0.0.1:55432/bench_rust` |
| Laravel PHP | `bench_php` | `postgres://postgres@127.0.0.1:55432/bench_php` |

Tables `users` (100 rows), `posts` (1,000 rows, ids 1–900 published) and `comments` (5,000
rows), as in `examples/hello`. The schema is loaded from `schema.sql`, never from an app's own
migrations. The harness drops and recreates an app's database from the template before each
run. An app may add its framework's own tables (sessions, cache, jobs) to its own database if it
cannot boot without them, but no benchmark route may touch them.

## Endpoints

All six sit in the framework's stateless API route group under `/api`: no session, no cookies,
no CSRF, no rate limiting, no authentication.

| # | Request | Response |
|---|---|---|
| 1 | `GET /api/text` | `200`, `text/plain`, body `Hello World` |
| 2 | `GET /api/json` | `200`, JSON `{"message":"Hello World"}` |
| 3 | `GET /api/echo/{name}/{number}` | `200`, `text/plain`, body `name=<name> number=<number>`. `number` is constrained to digits; anything else is a `404` |
| 4 | `GET /api/posts/{post}` | `200`, the post as the framework serialises a model: `id`, `user_id`, `title`, `body`, `published_at`, `last_commented_at`, `created_at`, `updated_at`. A missing id is a `404` with a JSON `message`. Uses route-model binding where the framework has it |
| 5 | `GET /api/posts?page=N` | `200`, the framework's paginator JSON, 15 per page: posts with `published_at` not null, newest `published_at` first, each with its `user` eager-loaded and a `comments_count`. `total` is 900 and `last_page` is 60 |
| 6 | `POST /api/posts/{post}/comments` with JSON `{"body": "...", "user_id": N}` | Validates `body` (required) and `user_id` (required, exists in `users`). In one transaction inserts the comment and sets the post's `last_commented_at` to now. `201` with the comment as JSON. Invalid input is a `422` in Laravel's shape (`message`, `errors`) |

Each endpoint is written the way that framework's documentation writes it — models, the query
builder's eager loading and counts, typed validation — not hand-tuned SQL. The point is to
measure the framework as its users use it.

## Fair settings

- Production mode: `APP_ENV=production`, `APP_DEBUG=false`, release/optimised build.
- Request logging off; log level `warn` or higher. Nothing is written per request.
- Bound to `127.0.0.1`. Ports: Larajava 8101, Laravel Go 8102, Laravel Rust 8103, Laravel PHP 8104.
- A pool of 16 database connections per app, the same for all. For PHP under Octane each
  worker holds one connection, so it runs 16 workers. In the pinned run the harness counts
  each app's connections in `pg_stat_activity` while it is under load and reports the peak,
  so the pool size is checked and not assumed.
- Sessions, cache and queues are set to in-process or null drivers where the framework lets the
  app choose, so idle work does not touch the database.
- No tracing or metrics exporters.
- Each framework's own defaults otherwise. Runtime tuning flags are listed in `bench.json` and
  repeated in the results, so nothing is hidden.

## `bench.json`

```json
{
  "name": "laravel-go",
  "versions": "go.laravel.com v0.3.0, Go 1.27.4",
  "port": 8102,
  "database": "bench_go",
  "clean": [["rm", "-f", "app"]],
  "build": [["go", "build", "-o", "app", "."]],
  "start": ["./app"],
  "env": {"APP_ENV": "production", "APP_DEBUG": "false"},
  "artifacts": ["app"]
}
```

- `clean` removes build outputs but leaves downloaded dependencies, so `build` measures a clean
  compile with a warm dependency cache.
- `build` and `start` run with the app's directory as the working directory. `start` must run
  the server in the foreground as one process tree and stop on `SIGTERM`.
- `env` is added to the harness's environment for both `build` and `start`.
- `artifacts` are the files and directories that would be deployed; their total size is the
  package size.
- `random_keys` names variables (`APP_KEY`) that get a fresh random key on every run, so no
  application key is stored in the repository.
- `setup` (optional) runs after the database is reset, for an app that needs tables of its own.
- `notes` is free text carried into the results.

Larajava has four manifests for the one app. `bench-build.sh` builds each into its own
`out/<variant>/`, so no variant runs from files another one built or cleaned:

| Manifest | What it is |
|---|---|
| `bench.json` | JDBC on a JVM sized for a small server: Serial GC, `-Xmx64m -Xmn32m`, `-XX:CICompilerCount=2`, compact object headers, and an AOT cache recorded by a training run during the build (`-XX:AOTCache`, with `-XX:AOTMode=on` so the JVM refuses to start without it). `MallocSpaceEfficient=1` in the environment. |
| `bench.vertx.json` | The same with the Vert.x SQL client, and its own AOT cache |
| `bench.default-jvm.json` | No JVM flags and no AOT cache: what the JDK chooses for this machine |
| `bench.native.json` | A GraalVM `native-image` of the JDBC app: default optimisation, no profile-guided optimisation, `-Xmx64m`. Needs `GRAALVM_HOME`. |

The native image is compiled from the same source at Java 25 class-file level
(`-Plarajava.release=25`, into `build/release25`), because GraalVM 25 is the newest GraalVM and
cannot read Java 27 class files. Its reachability metadata
(`bench/apps/larajava/native/reachability-metadata.json`) was recorded by GraalVM's tracing agent
while every route was exercised on both database backends; nothing in it was written by hand.

The AOT training run is part of the timed build and its cache is part of the package size.

## The pinned run: four fixed CPUs

On the Mac nothing can be pinned, so every runtime sizes itself for all the machine's cores
and shares them with `wrk` and PostgreSQL. The pinned run fixes that. Each app runs in a
Linux container held to four CPUs of Docker's VM (`--cpuset-cpus 0-3`), which is also what
every runtime then sees: the JVM, Go and Tokio each size themselves for four.

| Container | CPUs | What it is |
|---|---|---|
| `lb-app` | 0–3 | The app, from the image its manifest names, on the host network, with the manifest's `env` and `start` |
| `lb-load` | 4–7 | `wrk` and the `curl` loop that times start-up, on the host network |
| `larajava-bench-pg` | 8–12 | PostgreSQL, pinned for the run with `docker update` and released afterwards |
| `lb-probe` | 13 | Owns the process namespace the app joins, so the harness can read the app's `/proc` |

A manifest in `bench/docker` is a `bench.json` with an `image`. Its `build` commands build
that image and are timed; `${PG_HOST}` and `${PG_PORT}` in its `env` are replaced with
PostgreSQL's container address. What differs from the run on the Mac:

- **Load is generated inside the VM.** From the Mac, the VM's port forwarding tops out near
  64,000 requests a second, well below what these apps serve.
- **Start-up** is the container's start time (`State.StartedAt`) to the first `200` seen by
  a `curl` loop in `lb-load`, so it includes creating the container's process.
- **Memory** is each process's proportional share of anonymous and shared memory plus what
  is swapped out (`Pss_Anon + Pss_Shmem + SwapPss` from `smaps_rollup`), summed over the
  app's processes: Linux's nearest thing to macOS's footprint. A page that forked workers
  share is counted once, not once per worker, which matters for PHP. The peak is the highest
  of the samples taken twice a second. Resident size and the container's own peak
  (`memory.peak`, which also counts page cache) are recorded beside it.
- **CPU** comes from the container's cgroup (`cpu.stat`), so it is reported for PHP too.
- **Context switches** are summed over every thread's `voluntary_ctxt_switches` and
  `nonvoluntary_ctxt_switches`. Linux does not count system calls per process, so that
  column is empty.
- **Images.** The Larajava images are the stock `eclipse-temurin:27-jdk` image plus the jars
  (and the AOT cache, recorded by that image's own JDK on the same four CPUs); the native
  image is compiled in Oracle GraalVM's Linux image and copied onto `debian:bookworm-slim`.
  `larajava-native-pgo.json` compiles it twice: first with `--pgo-instrument`, then, after
  that binary has served the benchmark's routes on the app's four CPUs and written its
  profile, with `--pgo` and `-march=native`.
- **Every JVM is started with `--enable-native-access=ALL-UNNAMED`**, the unflagged one
  included, because that is how `lj` and the generated launch scripts start an app and
  leaving it out changes what is measured (`docs/performance.md`, rule 5).
  Go is cross-compiled on the Mac and Rust is compiled in `rust:1.100.1-slim-bookworm`, both
  onto `debian:bookworm-slim`. PHP runs in `serversideup/php:8.4-cli` with Swoole added.
  Image size is reported; it is mostly the base image.

## What the harness measures

For each app, in order: reset its database, `clean`, `build` (timed), then three rounds of:
start (timed until `GET /api/text` first answers `200`), idle memory after a five second
settle, a conformance check of all six endpoints, then per endpoint a five second cold run, a
twenty second warm-up and a measured `wrk` run (`-t4 -c64 -d15s --latency`), sampling the
whole process tree twice a second. The server is stopped between rounds. The reported figure
for each number is the median of the three rounds.

- Throughput: requests per second in the measured run, by which point each route has served
  25 seconds of load, and non-2xx responses (which must be zero).
- Cold throughput: requests per second in the first five seconds of load a route ever gets in
  that process. For `GET /api/text` that is the first load the server gets at all.
- Latency: p50, p90, p99.
- Memory: the physical footprint (the dirty and compressed pages the process is charged for;
  what Activity Monitor shows), idle and at its peak under load, summed over the process
  tree. Resident set size is recorded beside it. Footprint is the headline because resident
  size counts file-backed pages that cost nothing to drop, and falls whenever the system
  compresses idle pages, which a Mac under memory pressure does constantly.
- Context switches and system calls per request: the kernel's counters for the process
  (`proc_pidinfo`), before and after the measured run, divided by the requests served.
- Threads: the process's thread count idle and at its peak under load.
- What the JVM is running with: for a JVM, the harness asks it (`jcmd VM.flags`) and records
  whether compact object headers are on, the collector, the heap limit and the number of
  compiler threads, so machine-dependent defaults are in the results and not assumed.
- Start-up: process start to first `200`. Each round launches the app five times (`-launches`);
  start-up is the median of the last four, and the first is reported beside it. The first
  launch also pays for reading the program back from disk after the other apps have run,
  which on a machine short of memory can be several times the app's own start-up.
- Build: wall time of `build` after `clean`. Each app compiles everything from source that its
  toolchain compiles — for Go, Rust and Larajava that includes the framework — with dependencies
  already downloaded.
- CPU: processor time the server used during the measured run, as cores. Not reported for apps
  that run as several processes, because recycled workers take their CPU time and their
  counters with them; context switches and system calls are not reported for them either.
- Size: bytes under `artifacts`.

Endpoints 4 and 5 are driven with random ids and pages from a fixed seed; endpoint 6 posts to
random posts with random valid users.

## Limits to say out loud

- Load generator, apps and database share one Mac. Numbers compare the frameworks with each
  other on this machine; they are not capacity figures.
- PostgreSQL runs in Docker's VM, so every database round trip pays the same VM network cost,
  which narrows the gap between frameworks on endpoints 4–6.
- The three routes without a database stop near 125,000 requests per second for Larajava, Go
  and Rust alike, whatever the load shape. For Larajava that is its one event loop, which is
  using a whole core at that rate; Go and Rust have cores to spare, so for them it is the
  load generator or loopback. These routes show how much CPU each framework spends per
  request, not how far it could go.
- Nothing is pinned: macOS cannot bind a process to cores, so every runtime sizes itself for
  all 14 and shares them with `wrk` and PostgreSQL. A JVM told it has four cores serves the
  JDBC routes faster and with fewer context switches (`docs/performance.md`).
- Laravel Go and Laravel Rust are 0.x betas; the versions measured are recorded with the results.
- The Mac run's memory figures are macOS's. The JVM's peak comes largely from memory the JIT
  compiler frees and the system allocator keeps; the pinned run measures the same under
  glibc.
- On the Mac the native image has no profile-guided optimisation; the pinned run has it both
  ways. Both use GraalVM's Serial GC; G1 on Linux would change its throughput.
- In the pinned run the profile is recorded on the routes that are then measured.
- The harness records how much swap the machine was using when the run began. A machine deep
  in swap adds noise to everything.
