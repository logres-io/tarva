# Cross-framework benchmark

The same posts API on Larajava, Laravel Go, Laravel Rust and Laravel PHP, measured by one
harness on one machine. The contract — endpoints, settings, what is measured and its limits — is
[docs/design/benchmarks.md](../docs/design/benchmarks.md). Results are in
[results/results.md](results/results.md) and summarised in
[docs/performance.md](../docs/performance.md).

## Needs

Docker, `wrk`, Go 1.27, JDK 27 (through `mise`), Rust 1.99 or later, PHP 8.4 with the `swoole`
and `pdo_pgsql` extensions, Composer, and Node.js for the Laravel starters' frontends.

## Run

```sh
# 1. The database: PostgreSQL 18 on 127.0.0.1:55432, seeded once into a template.
docker run -d --name larajava-bench-pg -e POSTGRES_HOST_AUTH_METHOD=trust \
  -p 127.0.0.1:55432:5432 postgres:18-alpine -c max_connections=200 -c shared_buffers=256MB
docker exec larajava-bench-pg psql -U postgres -c "CREATE DATABASE bench_template"
docker exec -i larajava-bench-pg psql -U postgres -d bench_template < bench/db/schema.sql
docker exec -i larajava-bench-pg psql -U postgres -d bench_template < bench/db/seed.sql

# 2. Dependencies, once per Laravel app (not timed).
(cd bench/apps/laravel-go && go mod download && npm install && npm run build)
(cd bench/apps/laravel-rust && cargo fetch && npm install && npm run build)
(cd bench/apps/laravel-php && composer install)

# 3. Everything, from the repository root, with JDK 27 on the PATH (here through mise). Close
#    other programs first; it takes about an hour.
go build -C bench/harness -o bench-harness .
mise exec -- bench/harness/bench-harness \
  bench/apps/larajava/bench.json \
  bench/apps/larajava/bench.vertx.json \
  bench/apps/larajava/bench.default-jvm.json \
  bench/apps/laravel-go/bench.json \
  bench/apps/laravel-rust/bench.json \
  bench/apps/laravel-php/bench.json
```

Flags: `-rounds 3`, `-duration 15s`, `-warmup 5s`, `-settle 5s`, `-threads 4`,
`-connections 64`, `-out bench/results`, `-skip-build`.

The harness resets each app's database from the template before every round, checks that the
app answers all six endpoints as the contract says, and refuses to report numbers for one that
does not.

## Layout

| Path | What it holds |
|---|---|
| `db/` | `schema.sql` and `seed.sql` |
| `apps/<app>/bench.json` | How to build, start and size the app, and every setting it runs with |
| `apps/larajava` | The Larajava app; `bench.vertx.json` and `bench.default-jvm.json` are the same app with the Vert.x SQL client, and with no JVM flags |
| `apps/laravel-go`, `apps/laravel-rust`, `apps/laravel-php` | `laravel new` apps plus the six routes |
| `harness/` | The harness (Go, no dependencies) and its `wrk` scripts |
| `results/` | `results.json` (every round), `results.md` (medians), `logs/` (server output, not committed) |
