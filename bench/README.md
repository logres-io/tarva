# Cross-framework benchmark

The same posts API on Tarva, Seroni, Laravel Go, Laravel Rust and Laravel PHP, measured by one
harness on one machine. The contract — endpoints, settings, what is measured and its limits — is
[docs/design/benchmarks.md](../docs/design/benchmarks.md). The results are summarised in
[docs/performance.md](../docs/performance.md). There are two ways to run it:

| Run | Where each app runs | Results |
|---|---|---|
| Four fixed CPUs | A Linux container pinned to four CPUs, with `wrk` and PostgreSQL on others | [results/linux-4cpu/results.md](results/linux-4cpu/results.md) |
| On the Mac | A process on macOS, sharing every core with `wrk` | [results/results.md](results/results.md) |

The pinned run is the one to quote: every app has the same four CPUs to itself and the load
generator cannot take them.

## Run on four fixed CPUs

Needs Docker with at least 14 CPUs in its Linux VM, Go 1.27 and JDK 27 (through `mise`). The
toolchains for Rust, PHP and the native image come as Docker images.

```sh
# 1. The database, as below (step 1 of "Run on the Mac").

# 2. The helper image (wrk, curl) and the Rust and PHP builder images. Downloads packages.
bench/docker/build.sh base

# 3. Everything, from the repository root. About two hours. Before starting, check that the
#    Mac is quiet and not swapping (`sysctl vm.swapusage`, `uptime`); a busy machine shows
#    up in every figure.
go build -C bench/harness -o bench-harness .
mise exec -- bench/harness/bench-harness -out bench/results/linux-4cpu \
  bench/docker/tarva.json \
  bench/docker/tarva-vertx-sql.json \
  bench/docker/tarva-default-jvm.json \
  bench/docker/tarva-native.json \
  bench/docker/tarva-native-pgo.json \
  bench/docker/laravel-go.json \
  bench/docker/laravel-rust.json \
  bench/docker/laravel-php.json
```

A manifest with an `image` runs in a container. The harness stays on the host and starts
three containers of its own:

| Container | CPUs (flag) | What it is |
|---|---|---|
| `lb-app` | 0–3 (`-app-cpus`) | The app under test, on the host network, started fresh for every launch |
| `lb-load` | 4–7 (`-load-cpus`) | `wrk`, and the `curl` loop that times start-up |
| `lb-probe` | 13 (`-probe-cpus`) | Owns the process namespace the app joins, so `/proc` can be read for memory, threads and context switches |
| `seroni-bench-pg` | 8–12 (`-db-cpus`) | PostgreSQL, pinned for the run and released afterwards |

Each app reaches PostgreSQL at its container address, and each is given a pool of 16
connections; the report shows how many it actually held.

## Run on the Mac

Needs Docker, `wrk`, Go 1.27, JDK 27 (through `mise`), Rust 1.99 or later, PHP 8.4 with the `swoole`
and `pdo_pgsql` extensions, Composer, and Node.js for the Laravel starters' frontends. The
native-image variant also needs a GraalVM 25 (`mise install java@oracle-graalvm-25`), named by
`GRAALVM_HOME`.

```sh
# 1. The database: PostgreSQL 18 on 127.0.0.1:55432, seeded once into a template.
docker run -d --name seroni-bench-pg -e POSTGRES_HOST_AUTH_METHOD=trust \
  -p 127.0.0.1:55432:5432 postgres:18-alpine -c max_connections=200 -c shared_buffers=256MB
docker exec seroni-bench-pg psql -U postgres -c "CREATE DATABASE bench_template"
docker exec -i seroni-bench-pg psql -U postgres -d bench_template < bench/db/schema.sql
docker exec -i seroni-bench-pg psql -U postgres -d bench_template < bench/db/seed.sql

# 2. Dependencies, once per Laravel app (not timed).
(cd bench/apps/laravel-go && go mod download && npm install && npm run build)
(cd bench/apps/laravel-rust && cargo fetch && npm install && npm run build)
(cd bench/apps/laravel-php && composer install)

# 3. Everything, from the repository root, with JDK 27 on the PATH (here through mise). Close
#    other programs first; it takes about an hour and a half.
go build -C bench/harness -o bench-harness .
GRAALVM_HOME=~/.local/share/mise/installs/java/oracle-graalvm-25.0.4.1 \
mise exec -- bench/harness/bench-harness \
  bench/apps/tarva/bench.json \
  bench/apps/tarva/bench.vertx.json \
  bench/apps/tarva/bench.default-jvm.json \
  bench/apps/tarva/bench.native.json \
  bench/apps/laravel-go/bench.json \
  bench/apps/laravel-rust/bench.json \
  bench/apps/laravel-php/bench.json
```

Flags: `-rounds 3`, `-launches 5`, `-cold 5s`, `-warmup 20s`, `-duration 15s`, `-settle 5s`, `-threads 4`,
`-connections 64`, `-out bench/results`, `-skip-build`.

The harness resets each app's database from the template before every round, checks that the
app answers all six endpoints as the contract says, and refuses to report numbers for one that
does not.

## Layout

| Path | What it holds |
|---|---|
| `db/` | `schema.sql` and `seed.sql` |
| `apps/<app>/bench.json` | How to build, start and size the app, and every setting it runs with |
| `apps/tarva` | The Tarva app and `bench-build.sh`, which builds each variant into `out/<variant>/`: `bench.json` (JDBC, lean JVM settings, AOT cache), `bench.vertx.json` (the Vert.x SQL client), `bench.default-jvm.json` (no JVM flags), `bench.native.json` (GraalVM native image, metadata in `native/`) |
| `apps/tarva-ts` | The Tarva TypeScript app, built by `bench-build.sh` for Node, Bun, Bun AOT and, as an experiment, [Perry](https://perryts.com). `docker/tarva-ts-node-http.json` is Node without uWebSockets.js, the same HTTP path as Perry |
| `apps/seroni-go`, `apps/seroni-java`, `apps/seroni-rust`, `apps/seroni-ts` | The same routes on [Seroni](https://seroni.logres.io) |
| `apps/tarva-blood` | Builds `blood/apps/posts`, the experimental Blood port: `bench.json` on the Mac, `docker/tarva-blood.json` for the pinned run |
| `gcp/` | The same run on a Google Cloud VM with local NVMe storage: `GCP_PROJECT=... ./run-gcp-bench.sh`; results in `results/gcp-*`. `run-gcp-ts.sh {arm64\|amd64}` measures only the TypeScript apps, into `typescript/` in the same folder |
| `apps/laravel-go`, `apps/laravel-rust`, `apps/laravel-php` | `laravel new` apps plus the six routes |
| `docker/` | The pinned run: one manifest per app, the Dockerfiles for the Rust and PHP images and the helper image, and `build.sh`, which builds the three stock apps' images (`apps/tarva/bench-build.sh` builds Tarva's; `build.sh seroni` and the `apps/seroni-*` scripts build Seroni's from a checkout beside this one) |
| `harness/` | The harness (Go, no dependencies) and its `wrk` scripts |
| `results/` | The Mac run: `results.json` (every round), `results.md` (medians), `logs/` (server output, not committed) |
| `results/linux-4cpu/` | The same for the pinned run |
