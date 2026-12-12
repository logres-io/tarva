# Larajava handover

As of 12 December 2026. Written for Andrew and any new agent session that picks this up.

Larajava is a faithful port of Laravel to Java 27, at **709 passing Java tests + 7 passing Go CLI
tests** (0 failed, 0 skipped, 0 compiler warnings) on Java 27 (`temurin-27.0.1.1+4`, Gradle 9.2.0,
Go 1.27), living directly in `~/Developer/larajava` on Andrew's Mac.

## Resuming after a restart

Start a new session and say:

> Read `~/Developer/larajava/HANDOVER.md` and carry on with larajava.

A new session then does this, in order:

1. Read `HANDOVER.md`, `README.md`, and `docs/parity.md`, plus the House rules section of
   `docs/design/database.md`.
2. Run the verification suite directly on the Mac (`mise exec -- ./gradlew build --no-build-cache`
   and `cd cli && go test -count=1 ./...`) and confirm **709 Java tests + 7 Go CLI tests** pass
   with 0 failures and 0 warnings before changing anything.
3. Pick up the first item under **Next steps** (or ask Andrew which area he wants next if multiple
   options remain).

## Where everything is

| What | Where | Notes |
|---|---|---|
| Project source | `~/Developer/larajava` | Git repo on `main`, clean working tree. |
| Design contracts | `docs/design/` | 19 contracts: `database.md`, `models.md`, `pagination.md`, `validation.md`, `sessions.md`, `auth.md`, `rust-ergonomics.md`, `rate-limiting.md`, `views.md`, `http-client.md`, `processes.md`, `cache.md`, `events.md`, `queues.md`, `schedule.md`, `mail-and-notifications.md`, `storage.md`, `cli-and-console.md`, `vertx-sql.md`. |
| Parity matrix | `docs/parity.md` | Every Laravel area marked `Done`, `Partial`, or `Missing`. |
| Memory & thread notes | `docs/performance.md`, `docs/threads-and-memory.md` | Allocation figures and records marked `@ValueBased` for future JEP 401 value classes. |
| Local toolchains | `mise.toml`, `/opt/homebrew/bin/` | `temurin-27.0.1.1+4` via `mise`, Gradle 9.2.0 wrapper, Go 1.27.4, and `/opt/homebrew/bin/redis-server` (used automatically by `larajava-redis` tests). |
| Legacy offline scripts | `tools/verify/` | Historical JDK 21 offline check scripts (no longer needed on the Mac where real Gradle + JDK 27 run directly). |
| Reference code | `~/Developer/flowcatalyst-framework`, `~/Developer/flowcatalyst-javalin` | Andrew's repos, read only. Source of the Vert.x + virtual-thread pattern and library versions. |
| Behaviour reference | `https://laravel.com/go/docs/<topic>` | Laravel Go docs (structure), Laravel Rust (compile-time safety), Laravel PHP (behaviour). |

Earlier design notes (Claude Docs):

- Laravel for Java 27: comparison and porting plan — <https://claude.ai/artifact/FJHVJjje3qEyb4QeSBeg4P>
- Larajava request path audit — <https://claude.ai/artifact/8W4HKyK3P1ixer7pYGfbPf>
- Larajava overnight build report — <https://claude.ai/artifact/L7kUm3b1XDDMQasBZUGyoZ>

## Recent git history

- `374b2c0` — Initial commit: Larajava core, database, sessions, auth, and Rust ergonomics
- `caeca65` — Add rate limiting (memory/database stores, Throttle middleware) and JTE views with head metadata
- `d610bfc` — Add outbound HTTP client (JDK 27 + virtual threads) and Process runner with fakes
- `4284c0d` — Add cache, atomic locks, distributed semaphores, `larajava-redis`, events, and Gradle config cache
- `559db05` — Add queues & jobs, task scheduler, AWS SigV4, mail, notifications, and file storage
- *(latest)* — Add Artisan `make:*` generators, Go `lj` CLI / `./artisan` shim, and Vert.x 5 SQL backend (`larajava-database-vertx`) with live PostgreSQL 18 parity tests and JDBC benchmark

## Standing instructions

Andrew gave these during the build, and all of them still apply:

- **Purpose:** show that Laravel can be faithfully ported to Java and that Java is a good choice
  for it. Fidelity is measured against all three official versions: Laravel Go for structure,
  Laravel Rust for compile-time safety, Laravel PHP for behaviour. The aim is for this to be the
  best of them.
- **Memory:** keep memory use low and avoid unnecessary allocations.
- **Threads:** virtual threads for anything I/O, platform threads only for genuine CPU work. Keep
  hand-offs between platform and virtual threads, and context switches, to a minimum.
- **Libraries' threads:** a library takes its threads from Larajava and does not make its own.
  HikariCP is passed a virtual-thread factory and Larajava's virtual scheduler.
- **Hidden machinery:** reactive code (Mutiny or similar) is allowed where it buys performance or
  memory, as long as the user of the framework never sees it.
- **Code generation:** ahead-of-time generation only where it is essential for ergonomics or
  performance, and debugging must stay sane. In practice: annotation processors that write plain
  source.
- **No non-SARGable query helpers:** never add `whereDate`, `whereYear`, `whereMonth`, `whereDay`,
  `whereTime`, or similar column-wrapping SQL helpers that cause indexes to be skipped. Users
  should write index-friendly range predicates instead.
- **Native CLI direction:** Option 1 — Artisan commands live in Java (`larajava-console`) behind a
  small zero-dependency Go binary (`lj`) + POSIX `./artisan` shim for auto-JDK 27 provisioning,
  `new`, `dev`, classpath caching, and short commands.
- **No nested classes:** no nested, inner, local, or anonymous classes (even in tests); one
  top-level type per file. Lambdas are fine.
- **Java version:** Java 27 with no preview features, moving to Java 28 in March 2027. Value
  classes must be an easy refactor later without breaking the contract with users.
- **Unattended work:** carry on as far as possible without asking, and report where things stand.

House rules taken from Andrew's flowcatalyst repos also bind all code:

- Every package has `package-info.java` with `@NullMarked` (JSpecify); use `@Nullable` where null is allowed.
- No secrets in the repo; never log bound SQL values, payloads, or secrets.
- SLF4J structured key-value logging only (`LOG.atInfo().setMessage("...").addKeyValue(...).log()`); never `{}` in info/warn/error messages.
- Time always comes from an injected `InstantSource` — never `Instant.now()`.
- No `ThreadLocal` — use `ScopedValue`.
- No reflection or classpath scanning for wiring.
- No `String.format` on hot paths; keep allocations within `AllocationBudgetTest` and `QueryAllocationBudgetTest`.
- Javadoc uses `///` Markdown comments.
- No `git commit` or `git push` unless explicitly asked by Andrew.

## Decisions made

| Area | Decision |
|---|---|
| Name and package | `larajava`, package root `io.belac.larajava` |
| Build | Gradle with the Kotlin DSL, version catalog in `gradle/libs.versions.toml`, wrapper pinned to 9.2.0 |
| Java | Source level 27, no preview. Records meant to become value classes carry `@io.belac.larajava.ValueBased`, guarded by `ValueBasedContractTest`. |
| HTTP server | Vert.x 5.2.3: one event loop for I/O, one virtual thread per request, the response written back on the event loop. Two thread hand-offs per request. |
| Ambient state | `ScopedValue` for the app, request, services, session, transaction, and job context. No `ThreadLocal`. |
| Threads | `Threads` in `larajava-core`: virtual threads for I/O, a small platform pool for CPU work, one scheduler. |
| Database | Public `SqlExecutor` SPI with two backends: JDBC/HikariCP 7.1.0 with virtual threads + per-connection `StatementCache` (`Database::boot`), and non-blocking Vert.x 5 SQL client (`larajava-database-vertx`, `VertxDatabase::boot`) with PostgreSQL pipelining & prepared-statement caching. |
| Code generation | `larajava-processor` writes `<Model>_` (metadata & typed columns), `<Model>_Rows` (row mapper), and `<Input>_` (binder) as plain source. No run-time reflection. |
| JSON | Jackson 3.3.0 through one shared mapper, `Json`: snake_case names, absent values left out. |
| Console & CLI | picocli 4.7.7 in `larajava-console` + zero-dependency Go binary `lj` (`cli/`) + `./artisan` POSIX shim. |
| Logging | SLF4J 2.0.20 API in libraries |
| Tests | JUnit 6.1.3 and AssertJ 3.27.7 against real SQLite (`sqlite-jdbc 3.47.2.0`) and real ephemeral `redis-server`. No mocks. |
| Errors | Laravel's shapes: `{"message": …}` for JSON, with `error` and `trace` added only in debug; 422 for validation. |
| Migrations | Forward only, as in Laravel Go: `migrate`, `migrate:fresh`, `migrate:status`, `make:migration`. |
| Static model API | `Models`, because `Model` is the annotation's name. |

## Current state

All core framework foundations, runtime subsystems, and developer CLI tooling are built and tested
(**709 Java tests + 7 Go CLI tests**, 0 failed, 0 skipped, 0 compiler warnings):

| Module | What it holds | Tests |
|---|---|---:|
| `larajava-core` | Config & `.env`, routing (`withoutMiddleware`), middleware (`webDefaults()`, `replace`), requests/responses/cookies, encryption (`Encrypter`, `Crypt`, `Encrypted<T>`), `EncryptCookies`, sessions (memory/file/cookie), CSRF (`PreventRequestForgery`), auth/policies/passwords/email verification, rate limiting (`Throttle`) & concurrency limiting (`ConcurrencyLimit`), cache/locks/semaphores (memory/discard/failover), events (`Events`, `EventFake`, `AfterCommit`), queues (`Queue`, `QueueManager`, `QueueWorker`, `Backoff`, `JobContext`, `QueueFake`, sync/memory/discard), scheduler (`Schedule`, `ScheduledTask`, zero-alloc `CronExpression` + `CacheLock` overlap/`onOneServer`), pure-Java `AwsSigV4`, mail (`Mail`, `MailManager`, `Mailable`, Resend/SES/log/array/discard/failover, `QueuedMailJob`, `MailFake`), notifications (`Notify`, `NotificationManager`, mail/Slack/memory channels, `NotificationFake`), file storage (`Storage`, `StorageManager`, `LocalDisk`, `MemoryDisk`, `S3Disk`, `StorageFake`), HTML `<head>` & view abstractions, outbound JDK 27 `Http` client & `HttpFake`, `Processes` runner & `ProcessFake`, `Lottery`, services, threads, error rendering (`abortIf`/`abortUnless`), validation & typed inputs | 198 |
| `larajava-database` | Public `SqlExecutor`/`SqlRunner`/`SqlSession`/`RowSink` SPI, HikariCP on virtual threads + per-connection prepared-statement cache (`StatementCache`), raw queries, transactions (`AfterCommit.HOOK`), query builder, schema builder, migrations, models & relationships (typed column predicates, `Encrypted<T>`, `PasswordHash`, `@Input(fills=...)`), pagination, database validation rules, database stores for sessions, rate limits, cache/locks/semaphores, queues (`DatabaseQueueDriver`, `QueueSchema`), and notifications (`DatabaseNotificationChannel`, `NotificationSchema`) | 397 |
| `larajava-database-vertx` | Non-blocking Vert.x 5 SQL client backend (`VertxDatabase::boot`, `VertxSqlExecutor`, `VertxSqlSession`, reusable `VertxRow`, `PlaceholderRewriter` `?`→`$1..$N`, `VertxTuples`, `VertxExceptions`, PostgreSQL pipelining + prepared-statement caching, MySQL/MariaDB support) + live Docker PostgreSQL 18 parity suite & JDBC-vs-Vert.x benchmark (`-Dlarajava.benchmark=true`) | 8 |
| `larajava-processor` | Annotation processor generating `<Model>_`, `<Model>_Rows`, and `<Input>_` (`@Input`, `@QueryInput`, `@Transform`, `@Default`, `@Input(fills=...)`) | 56 |
| `larajava-console` | `serve`, `route:list`, `about`, `key:generate`, `schedule:run`/`list`/`work`, `queue:work`/`failed`/`retry`/`flush`, all 12 `make:*` source generators (`make:model`, `make:migration` with `Migrations.java` auto-registration, `make:input`, `make:handler`, `make:middleware`, `make:job`, `make:mail`/`make:mailable`, `make:notification`, `make:event`, `make:policy`, `make:command`, `make:test`), and app commands | 9 |
| `larajava-http-vertx` | Vert.x 5 HTTP server: one event loop, one virtual thread per request, graceful shutdown | 7 |
| `larajava-redis` | Zero-dep virtual-thread pooled RESP2 Redis/Valkey client, `RedisCacheStore` (cache, locks, Lua ZSET semaphores), `RedisRateLimitStore`, `RedisQueueDriver` & `RedisQueue` (9 atomic Lua scripts) | 4 |
| `larajava-views` | JTE 3.2.5 compiled, contextually auto-escaped HTML templates with namespaces, `vendor/` overrides, fragments, and `JteHelpers` | 1 |
| `larajava-testing` | `TestClient` (cookie jar, `newBrowser()`, `actingAs`, `withCookie`, `withSession`, `from`, `postForm`, `getJson`, `postJson`, …), response/cookie/session/view assertions, `MutableClock` | — |
| `examples/hello` | Full Laravel-Go-style example app (`bootstrap`, `models`, `database/migrations`, `http/requests`, `handlers`, `routes`, `./artisan` shim) + `javac -Werror` compilation check for database-backed `make:*` generators | 29 |
| `cli/` (`lj`) | Zero-dependency Go native CLI: auto-JDK 27 discovery & Temurin 27 download (`jdk`), standalone & subproject discovery (`project`), `.larajava/classpath.json` caching with Kotlin DSL Gradle init script (`runner`), `lj new` project scaffolder with random `APP_KEY` & `./artisan` (`scaffold`), `lj dev` watcher/recompile/restart + optional queue/schedule sidecars (`dev`), `lj test`, `lj build`, `lj doctor`, `lj jdk`, `lj cache:clear` | 7 (Go) |

### What has been checked

- **Full Java 27 build (`mise exec -- ./gradlew build --no-build-cache`):** 709/709 tests passing, 0 failed, 0 skipped, 0 compiler warnings (including real SQLite, real ephemeral `redis-server`, live Docker PostgreSQL 18 parity tests for both JDBC & Vert.x SQL, and `javac -Werror` verification of every `make:*` generator).
- **PostgreSQL 18 JDBC vs Vert.x 5 PG benchmark (`-Dlarajava.benchmark=true`):** full numbers in `docs/performance.md`. JDBC wins uncontended 1T (+35%, 107 µs vs 149 µs p50); under 64 virtual threads on a 10-connection pool, Vert.x 5 PG delivers **+32% higher throughput on eager-loaded models** (19,445 vs 14,724 ops/s) and **5×–8× lower p99 latency** (2.9 ms vs 23.7 ms).
- **Go CLI test suite (`cd cli && go test -count=1 ./...`) + live end-to-end test:** 7/7 unit tests passing, plus full live verification (`lj new demo-blog --larajava-dir=...` → `lj test` → `./artisan route:list` → `./artisan migrate` → `./artisan make:model Invoice --all` → `./artisan migrate:status` incremental recompile → `./artisan migrate` → `lj test`), and warm-cache `./artisan route:list` running in ~0.58s with zero Gradle invocation.
- **Allocation per request (Java 27):** 177 B for a literal route, 457 B with two parameters, 808 B for a JSON response. `AllocationBudgetTest` guards these.
- **Allocation per query (Java 27 + prepared-statement cache):** 930 B for `DB.selectOne`, 1,008 B for `Models.find`, 544 B for `Models.save` (all lower than uncached plain JDBC's 1,610 B / 680 B). `QueryAllocationBudgetTest` guards framework overhead; full table in `docs/performance.md`.
- **HikariCP virtual threads verified:** `JdbcExecutor` passes `Threads.virtual("hikari")` and `threads.scheduler()`; guarded by `DatabaseTest.thePoolStartsNoPlatformThreads`.
- **AWS SigV4 verified:** bit-for-bit against official AWS S3 header-signing and presigned-URL test vectors (`AwsSigV4Test`).

### What has not been checked

- **MySQL and MariaDB live servers.** PostgreSQL 18 is now live-tested on both JDBC and Vert.x SQL; MySQL and MariaDB SQL is generated and asserted as text only.
- **Cross-framework benchmarks.** No side-by-side throughput/latency/memory benchmark yet against Laravel Go, Rust, or PHP.

## How the work is done

1. **Read the reference.** Check Laravel Go docs (`laravel.com/go/docs/<topic>`), Laravel Rust, and Laravel PHP where they differ.
2. **Write the contract.** Add a design doc in `docs/design/<area>.md` specifying public API, behaviour, files, and house rules.
3. **Implement & test.** Build directly in `~/Developer/larajava` with real SQLite / real ephemeral Redis / real `javac` tests (no mocks).
4. **Verify & audit.** Run the full build and house-rule checks (`Instant.now`, `ThreadLocal`, `String.format`, nested classes, `ValueBasedContractTest`, allocation budgets).
5. **Update docs.** Update `docs/parity.md`, `HANDOVER.md`, and (when allocation numbers change) `docs/performance.md`. Commit only when Andrew asks.

## Verifying

Run directly on the Mac:

```sh
# Full Java 27 build and test suite (701 tests, including ephemeral redis-server)
cd ~/Developer/larajava
mise exec -- ./gradlew build --no-build-cache --console=plain

# Note: after rapid consecutive edits to a dependency module, pass --rerun-tasks if Gradle
# marks a task UP-TO-DATE due to filesystem timestamp granularity.

# Go CLI tests and binary build (7 tests)
cd ~/Developer/larajava/cli
go test -count=1 ./...
go build -o lj ./cmd/lj
```

Notes:
- Gradle 9.2.0's Kotlin DSL (`.gradle.kts`) works cleanly on JDK 27, whereas Groovy DSL (`.gradle`) scripts fail with ASM major version 71 (`Unsupported class file major version 71`). Always use `.gradle.kts` (including for init scripts).
- `larajava-redis` tests automatically launch an ephemeral `/opt/homebrew/bin/redis-server` on an unused localhost port and tear it down after the suite.

## Next steps

1. **End-to-end comparison & benchmarks** against Laravel Go, Rust, and PHP.
2. **Remaining Laravel parity areas** (pick by priority from `docs/parity.md`):
   - **Inertia + Vite** (React/Vue/Svelte SPA adapter + SSR + asset manifest).
   - **Broadcasting & WebSockets** (Reverb-compatible channels, presence, private auth).
   - **Database & model depth:** soft deletes, model hooks/events, factories & seeding, cursor pagination, named connections / read replicas, Redis session store.
   - **Observability & ergonomics:** request logging context & log channels (`context`, `logging`), `strings` / `time` helpers, resource routes, file uploads & streaming responses, OAuth / feature flags / OpenTelemetry.

## Waiting on Andrew

- [ ] Pick the next milestone (Inertia + Vite, Broadcasting/WebSockets, model soft deletes/factories/seeding, logging context + helpers, or cross-framework Laravel Go/Rust/PHP benchmarks)
- [ ] Say whether to set a reminder for moving from Java 27 to Java 28 in March 2027

## Known rough edges

- `Query.find` assumes the key column is `id`; `ModelQuery` uses the model's key column.
- `withQuery` with a per-parent limit is unsupported and throws.
- `assertJsonCount(path, n)` takes its arguments in the opposite order to Laravel's `(count, key)`.
- Decimals on SQLite are approximate.
- A custom virtual-thread scheduler, with the event loop as carrier, would remove the two hand-offs per request. The seam for it is `VertxHttpServer.dispatch`; it is not built.
