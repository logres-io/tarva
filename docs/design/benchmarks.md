# Cross-framework benchmark

The contract for `bench/`: the same small posts API built four times — on Larajava, Laravel Go,
Laravel Rust and Laravel PHP — against one PostgreSQL 18 server, driven by one harness on one
machine. It answers the "Still to measure" list in [performance.md](../performance.md): requests
per second, latency, resident memory idle and under load, start-up time, build time and package
size.

## Layout

| Path | What it holds |
|---|---|
| `bench/db/schema.sql`, `bench/db/seed.sql` | The one schema and the deterministic seed every app uses |
| `bench/apps/larajava` | Larajava app (Gradle subproject `:bench:apps:larajava`) |
| `bench/apps/laravel-go` | Stock `laravel new --go` app plus the benchmark routes |
| `bench/apps/laravel-rust` | Stock `laravel new --rust` app plus the benchmark routes |
| `bench/apps/laravel-php` | Stock `laravel new --php` app (no starter kit) plus the benchmark routes, served by Octane |
| `bench/apps/<app>/bench.json` | How the harness builds, starts and sizes that app |
| `bench/harness` | The harness: a zero-dependency Go program |
| `bench/results/` | Raw JSON per run and the generated Markdown table |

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
- At most 16 database connections per app. For PHP under Octane each worker holds one
  connection, so it runs 16 workers.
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

Larajava has three manifests for the one app: `bench.json` (JDBC, Serial GC, 256 MB heap cap),
`bench.vertx.json` (the Vert.x SQL client) and `bench.default-jvm.json` (no JVM flags).

## What the harness measures

For each app, in order: reset its database, `clean`, `build` (timed), then three rounds of:
start (timed until `GET /api/text` first answers `200`), idle resident memory after a five
second settle, a conformance check of all six endpoints, then per endpoint a five second
warm-up and a measured `wrk` run (`-t4 -c64 -d15s --latency`), sampling the resident memory of
the whole process tree twice a second. The server is stopped between rounds. The reported
figure for each number is the median of the three rounds.

- Throughput: requests per second, and non-2xx responses (which must be zero).
- Latency: p50, p90, p99.
- Memory: resident set size idle, and the peak under load, summed over the process tree.
- Start-up: process start to first `200`.
- Build: wall time of `build` after `clean`. Each app compiles everything from source that its
  toolchain compiles — for Go, Rust and Larajava that includes the framework — with dependencies
  already downloaded.
- CPU: processor time the server used during the measured run, as cores. Not reported for apps
  that run as several processes, because recycled workers take their CPU time with them.
- Size: bytes under `artifacts`.

Endpoints 4 and 5 are driven with random ids and pages from a fixed seed; endpoint 6 posts to
random posts with random valid users.

## Limits to say out loud

- Load generator, apps and database share one Mac. Numbers compare the frameworks with each
  other on this machine; they are not capacity figures.
- PostgreSQL runs in Docker's VM, so every database round trip pays the same VM network cost,
  which narrows the gap between frameworks on endpoints 4–6.
- On this Mac the loopback interface tops out near 125,000 requests per second whatever the
  load shape, so the three routes without a database show which frameworks reach that ceiling
  and how much CPU they spend doing it, not how far past it they could go.
- Laravel Go and Laravel Rust are 0.x betas; the versions measured are recorded with the results.
