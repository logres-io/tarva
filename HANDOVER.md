# Larajava handover

As of 12 December 2026. Written by Claude for Andrew, and for any new Claude session that picks
this up. The same text is a Claude Doc: <https://claude.ai/artifact/RpqqNfZmUdP5srVmNdXYZK>.

Larajava is a faithful port of Laravel to Java 27, at **695 passing tests** (0 failed, 0 skipped)
on Java 27 (`temurin-27.0.1.1+4`, Gradle 9.2.0), and everything needed to carry on is in
`~/Developer/larajava` on Andrew's Mac.

## Resuming after a restart

Open a new chat in the Claude desktop app with `~/Developer` connected, and say:

> Read `~/Developer/larajava/HANDOVER.md` and carry on with larajava.

A new session then does this, in order:

1. Read `HANDOVER.md`, `README.md` and `docs/parity.md`, then the House rules section of
   `docs/design/database.md`.
2. Rebuild the check in its own workspace (see Verifying) and run it. It must report 587 tests
   successful and 0 failed before anything is changed.
3. Pick up the first item under Next steps, unless Andrew says otherwise.

A new session has no memory of the earlier chat and may have a fresh cloud workspace. The Mac
folder is the only copy that is sure to survive.

## Where everything is

| What | Where | Notes |
|---|---|---|
| Project source | `~/Developer/larajava` on the Mac | Git initialized (`main`, initial commit `374b2c0`); `larajava-src.tgz` and `_to_delete/` removed. |
| Working copy | `/home/claude/larajava` in Claude's cloud workspace | Where the code is edited and tested. It may not exist in a new session. |
| Check scripts | `tools/verify/` in the project | Not part of the Gradle build. |
| Dependency jars | `~/.m2/repository` on the Mac, connected read-only | The 41 jars the check needs are listed in `tools/verify/jars.txt`. |
| Design contracts | `docs/design/` | `database.md`, `models.md`, `pagination.md`, `validation.md`, `sessions.md`, `auth.md`, `rust-ergonomics.md`, `rate-limiting.md`, `views.md`, `http-client.md`, `processes.md`, `cache.md`, `events.md`, `queues.md`, `schedule.md`, `mail-and-notifications.md`, `storage.md`. Code is built from these. |
| What is missing | `docs/parity.md` | Every Laravel area with Done, Partial or Missing. |
| Memory and thread notes | `docs/performance.md`, `docs/threads-and-memory.md` | Allocation figures, the records due to become value classes. |
| Reference code | `~/Developer/flowcatalyst-framework`, `flowcatalyst-javalin` | Andrew's repos, read only. The source of the Vert.x and virtual-thread pattern and the library choices. |
| Behaviour reference | `https://laravel.com/go/docs/<topic>` | Topics read so far: database, queries, migrations, schema, models, model-relationships, pagination, validation, errors. |
| Leftovers on the Mac | `larajava-src.tgz`, `_to_delete/` | Safe to delete. Claude has no delete permission in that folder. |

Three Claude Docs hold the reasoning:

- Laravel for Java 27: comparison and porting plan — <https://claude.ai/artifact/FJHVJjje3qEyb4QeSBeg4P>
- Larajava request path audit — <https://claude.ai/artifact/8W4HKyK3P1ixer7pYGfbPf>
- Larajava overnight build report — <https://claude.ai/artifact/L7kUm3b1XDDMQasBZUGyoZ>

## Standing instructions

Andrew gave these during the build, and all of them still apply.

- **Purpose:** show that Laravel can be faithfully ported to Java and that Java is a good choice
  for it. Fidelity is measured against all three official versions: Laravel Go for structure,
  Laravel Rust for compile-time safety, Laravel PHP for behaviour. The aim is for this to be the
  best of them.
- **Memory:** keep memory use low and avoid unnecessary allocations.
- **Threads:** virtual threads for anything I/O, platform threads only for genuine CPU work. Keep
  hand-offs between platform and virtual threads, and context switches, to a minimum.
- **Libraries' threads:** a library takes its threads from larajava and does not make its own.
  HikariCP is passed a virtual-thread factory.
- **Hidden machinery:** reactive code (Mutiny or similar) is allowed where it buys performance or
  memory, as long as the user of the framework never sees it.
- **Code generation:** ahead-of-time generation only where it is essential for ergonomics or
  performance, and debugging must stay sane. In practice: annotation processors that write plain
  source.
- **No non-SARGable query helpers:** never add `whereDate`, `whereYear`, `whereMonth`, `whereDay`,
  `whereTime`, or similar column-wrapping SQL helpers that cause indexes to be skipped. Users
  should write index-friendly range predicates instead.
- **Native CLI direction:** Option 1 — build Artisan commands in Java (`larajava-console`) and put
  a small Go binary (`lj` / `larajava`) + tiny `./artisan` project shim in front of it for zero-prereq
  JDK 27 provisioning, `new`, `dev`, classpath caching, and short commands (no long Gradle lines).
- **No nested classes:** no nested, inner, local or anonymous classes; one top-level type per
  file. Lambdas are fine.
- **Java version:** Java 27 with no preview features, moving to Java 28 in March 2027. Value
  classes must be an easy refactor later without breaking the contract with users.
- **Who builds:** Claude designs and writes the contract; Opus or Sonnet subagents write the code;
  Claude reviews and verifies it.
- **Unattended work:** carry on as far as possible without asking, and report where things stand.

House rules taken from Andrew's flowcatalyst repos also bind the code: no secrets in the repo;
never log bound values or secrets; SLF4J with values as key-values and no `{}` in info, warn or
error messages; time from an injected `InstantSource`; no reflection or scanning for wiring; no
`git commit` or push unless asked.

## Decisions made

| Area | Decision |
|---|---|
| Name and package | `larajava`, package root `io.belac.larajava` |
| Build | Gradle with the Kotlin DSL, version catalog in `gradle/libs.versions.toml`, wrapper pinned to 9.2.0 |
| Java | Source level 27, no preview. Records meant to become value classes carry `@io.belac.larajava.ValueBased`, and `ValueBasedContractTest` guards the contract. |
| HTTP server | Vert.x 5.2.3: one event loop for I/O, one virtual thread per request, the response written back on the event loop. Two thread hand-offs per request. |
| Ambient state | `ScopedValue` for the app, request, services and transaction. No `ThreadLocal`. |
| Threads | `Threads` in `larajava-core`: virtual threads for I/O, a small platform pool for CPU work, one scheduler. |
| Database | JDBC through HikariCP 7.1.0, with larajava's virtual-thread factory and scheduler, connecting lazily. A `SqlExecutor` seam exists for a second backend. |
| Code generation | `larajava-processor` writes `<Model>_` (metadata), `<Model>_Rows` (row mapper) and `<Input>_` (binder) as plain source. No run-time reflection. |
| JSON | Jackson 3.3.0 through one shared mapper, `Json`: snake_case names, absent values left out. |
| Console | picocli 4.7.7 |
| Logging | SLF4J 2.0.20 API in libraries |
| Tests | JUnit 6.1.3 and AssertJ 3.27.7 against a real SQLite file (sqlite-jdbc 3.47.2.0). No mocks. |
| Errors | Laravel's shapes: `{"message": …}` for JSON, with `error` and `trace` added only in debug; 422 for validation. |
| Migrations | Forward only, as in Laravel Go: `migrate`, `migrate:fresh`, `migrate:status`. |
| Static model API | `Models`, because `Model` is the annotation's name. |

## Current state

The core, HTTP server, data layer (with per-connection prepared-statement cache), validation
(including `@Transform`, compile-time checked `@Input(fills = ...)` fill structs, lenient
`@QueryInput` + `@Default`, and web redirect-back with errors and old input), encryption (including
automatic `Encrypted<T>` model columns & key rotation), pure-Java bcrypt hashing (on
`Threads.compute`, with `PasswordHash` model columns), cookies, sessions (memory, file, cookie,
database), CSRF protection, signed URLs, authentication, authorization policies, password resets,
email verification, compile-time typed model columns & predicates, token-bucket rate limiting &
concurrency limiting (memory, discard, database, Redis stores + `Throttle` & `ConcurrencyLimit`
middleware), server-rendered HTML `<head>` metadata, JTE 3.2.5 views (`larajava-views`), outbound
JDK 27 HTTP client (virtual threads, retries, SSE, `HttpFake`), external process runner (timeouts,
idle timeouts, virtual-thread pumping, `ProcessFake`), cache + atomic locks + distributed
semaphores (memory, discard, failover, database, and virtual-thread RESP2 `larajava-redis`),
events & listeners (concrete/interface/wildcard, `AfterCommit` transaction bridge, `EventFake`),
queues & jobs (sync, memory, discard, database, Redis Lua driver, `QueueWorker`, retry/backoff,
`TooManyAttemptsException` release, `AfterCommit`, `QueueFake`), task scheduler (zero-allocation
cron expressions, `CacheLock` overlap prevention & `onOneServer`, `schedule:run`/`list`/`work`,
`queue:work`/`failed`/`retry`/`flush`), mail (Resend, AWS SES v2 with pure-Java `AwsSigV4`, log,
array, discard, failover, queued mail, `MailFake`), notifications (mail, Slack webhooks, in-memory
& SQLite database channel, `NotificationFake`), file storage (`local`, `memory`, S3-compatible with
`AwsSigV4` & presigned URLs, `StorageFake`),
and the example app are built: **695 tests pass** on Java 27 (`temurin-27.0.1.1+4`, Gradle 9.2.0)
against real SQLite and real ephemeral Redis with 0 skipped and 0 compiler warnings.
Artisan console/CLI (`lj`), Vert.x SQL backend, and Inertia are next.

| Module | What it holds |
|---|---|
| `larajava-core` | Config and `.env`, routing (with `withoutMiddleware`), middleware (with `webDefaults()`, `replace`), requests/responses/cookies, encryption (`Encrypter`, `Crypt`, `Encrypted<T>`), `EncryptCookies`, sessions (`Session`, `SessionManager`, `StartSession`, memory/file/cookie stores), CSRF (`PreventRequestForgery`), auth/policies/passwords/verification, rate limiting (`Throttle`) & concurrency limiting (`ConcurrencyLimit`), cache/locks/semaphores, events (`Events`, `EventFake`, `AfterCommit`), queues (`Queue`, `QueueManager`, `QueueWorker`, `Backoff`, `JobContext`, `QueueFake`, sync/memory/discard drivers), task scheduler (`Schedule`, `ScheduledTask`, `CronExpression` + `CacheLock` overlap/`onOneServer`), pure-Java `AwsSigV4`, mail (`Mail`, `MailManager`, `Mailable`, Resend/SES/log/array/discard/failover, `QueuedMailJob`, `MailFake`), notifications (`Notify`, `NotificationManager`, mail/Slack/memory channels, `NotificationFake`), file storage (`Storage`, `StorageManager`, `LocalDisk`, `MemoryDisk`, `S3Disk`, `StorageFake`), head metadata & view abstractions, outbound JDK 27 `Http` client & `HttpFake`, `Processes` runner & `ProcessFake`, `Lottery`, services, threads, error rendering (`abortIf`/`abortUnless`), validation and typed inputs |
| `larajava-http-vertx` | The HTTP server: one Vert.x event loop, one virtual thread per request |
| `larajava-database` | Connections on HikariCP with virtual threads + per-connection prepared-statement cache (`StatementCache`, `DB_STATEMENT_CACHE_SIZE`), raw queries, transactions (`AfterCommit.HOOK`), query builder, schema builder, migrations, models and relationships, pagination, database validation rules, database session/rate-limit/cache/lock/semaphore/queue (`DatabaseQueueDriver`, `QueueSchema`)/notification (`DatabaseNotificationChannel`, `NotificationSchema`) stores |
| `larajava-redis` | Virtual-thread-native pooled RESP2 Redis/Valkey client (zero third-party deps, zero platform threads), `RedisCacheStore` (cache, atomic locks, Lua ZSET semaphores), `RedisRateLimitStore`, `RedisQueueDriver` & `RedisQueue` (atomic Lua queue/delayed/reserved/failed) |
| `larajava-views` | JTE 3.2.5 compiled HTML templates with namespaces, overrides, fragments, and `JteHelpers` |
| `larajava-processor` | The annotation processor for models and inputs |
| `larajava-console` | `serve`, `route:list`, `about`, `key:generate`, `schedule:run`/`list`/`work`, `queue:work`/`failed`/`retry`/`flush`, and the app's own commands |
| `larajava-testing` | `TestClient` (cookie jar, `newBrowser()`, `withCookie`, `withSession`, `from`, `postForm`, `getJson`, `postJson`, …), response/cookie/session assertions, `MutableClock` |
| `examples/hello` | A posts API laid out like a Laravel Go app |

What has been checked:

- **Real Gradle build on Java 27 (`mise exec -- ./gradlew clean build`):** 695 tests successful,
  0 failed, 0 skipped, no compiler warnings (including real ephemeral `redis-server` tests).
- **Allocation per request (Java 27):** 177 B for a literal route, 457 B with two parameters,
  808 B for a JSON response. `AllocationBudgetTest` guards these.
- **Allocation per query (Java 27 + prepared-statement cache):** 930 B for `DB.selectOne`,
  1,008 B for `Models.find`, 544 B for `Models.save` (all lower than uncached plain JDBC's
  1,610 B / 680 B). `QueryAllocationBudgetTest` compares against reused-statement plain JDBC and
  guards framework overhead; full table in `docs/performance.md`.
- **HikariCP virtual threads verified:** `JdbcExecutor` sets `Threads.virtual("hikari")` and
  `threads.scheduler()` (virtual worker); bytecode audit of HikariCP 7.1.0 confirms
  `addConnectionExecutor`, `closeConnectionExecutor`, `abortActiveConnections`,
  `netTimeoutExecutor`, and `houseKeepingExecutorService` all run on virtual threads, guarded by
  `DatabaseTest.thePoolStartsNoPlatformThreads`.
- **Laravel Rust vs Go parity audit completed:** gaps documented in `docs/parity.md` (typed
  column predicates, `@Input(fills = Model.class)` fill structs, lenient `@QueryInput` filters,
  `@Transform`, typed route links, and missing Go/Rust areas such as rate limiting, signed URLs,
  HTTP client, processes, logging context, strings/time, notifications).

What has not been checked:

- **PostgreSQL, MySQL and MariaDB.** Their SQL is generated and asserted as text only; driver-side
  prepared-statement cache settings are configured.
- **Speed.** There is no benchmark, and no comparison with Laravel Go, Rust or PHP.

## How the work is done

Each part goes through the same five steps.

1. **Read the reference.** Fetch the Laravel Go docs page for the area, and check Laravel Rust and
   PHP where they differ.
2. **Write the contract.** A design file in `docs/design/` gives the public API, the behaviour,
   the files to create, and the house rules and verify command from `docs/design/database.md`.
3. **Hand the build to a subagent.** Opus for the harder parts (processor, query builder, models,
   validation, allocation work), Sonnet for the more mechanical ones (schema and migrations, the
   example app). The prompt names the contract file and the files the agent owns.
4. **Review and verify.** Run `verify.sh`, then the offline Gradle build, then the house-rule
   searches: no nested classes, no `Instant.now`, no `String.format`, no `ThreadLocal`. Update
   `docs/parity.md` and `docs/performance.md`.
5. **Checkpoint to the Mac.** Pack the project without `build` and `.gradle`, copy the archive to
   `~/Developer/larajava/larajava-src.tgz`, unpack it there with
   `tar -xzf larajava-src.tgz --overwrite`, and compare file lists. Files that no longer exist in
   the workspace are moved into `_to_delete/`.

Two things learned the hard way:

- **Parallel subagents collide** unless each run of the check uses its own temp directory and
  leaves out the packages the other agent is writing. `verify.sh` does both (`SKIP`, `NOPROC`,
  `MODULES`).
- **Plain `tar -xzf` fails on the Mac** with "File exists", because Claude cannot delete there.
  `--overwrite` fixes it.

## Verifying

The check is `tools/verify/verify.sh`, which compiles every module and runs every test in about
40 seconds. It exists because neither machine Claude can reach will run the real build: the cloud
workspace has JDK 21 and cannot reach Maven Central, and Claude's shell on the Mac has JDK 11 and
no network.

To rebuild the check in a new cloud workspace:

1. On the Mac, pack `~/Developer/larajava` into one archive, leaving out `build`, `.gradle` and
   `_to_delete`. Copy it to the workspace and unpack it into `/home/claude/larajava`.
2. Copy the 41 jars listed in `tools/verify/jars.txt` from `~/.m2/repository` into one flat
   folder, `/home/claude/m2flat`. The list gives each jar's path inside the repository.
3. Confirm `java -version` reports 21. Newer APIs than 21 are not used, apart from `ScopedValue`,
   which is why the check turns preview on.
4. Run it:

```sh
/home/claude/larajava/tools/verify/verify.sh 2>&1 | tail -15
```

It must end with `587 tests successful` and `0 tests failed`, and print no compiler warnings or
errors.

| Setting | Effect |
|---|---|
| `SRC=/path` | The project to check. Default `/home/claude/larajava`. |
| `JARS=/path` | The flat folder of jars. Default `/home/claude/m2flat`. |
| `KEEP=1 W=/tmp/lj-keep` | Keep the compiled output; generated sources land in `$W/gen`. |
| `MODULES="larajava-core …"` | Compile and test only these modules. |
| `SKIP=query,schema` | Leave out those sub-packages of the database module. |
| `NOPROC=1` | Skip the annotation processor. |

Two further checks:

- **Gradle, offline.** Copy the project to a scratch folder and run
  `gradle --offline --no-daemon -q -I tools/verify/offline.init.gradle.kts build` there. This uses
  the workspace's own Gradle 8.14.3, not the wrapper's 9.2.0, and forces JDK 21 with preview on.
  The init script reads jars from `/home/claude/m2flat`. Expect 587 tests with 7 skipped.
- **Allocation probes.** Run `KEEP=1 W=/tmp/lj-keep tools/verify/verify.sh`, then
  `tools/verify/probe.sh`. It prints bytes per request and per query. Figures move a little
  between runs: on 12 December the builder row read 3,016 bytes against 2,921 in
  `docs/performance.md`, and the other rows were within 20 bytes.

The real build is `mise install && ./gradlew test` on the Mac, on Java 27. Only Andrew can run it,
and it has not been run.

## Next steps

1. **Artisan Console & Go CLI (`lj` / `./artisan` shim with auto-JDK 27 fetch, classpath caching, `new`, `dev`, `make:*`).**
2. **A second database backend** on the Vert.x SQL client behind the `SqlExecutor` seam, with a
   benchmark against JDBC (needs a PostgreSQL server).
3. **An end-to-end comparison** with Laravel Go, Rust and PHP.

## Waiting on Andrew

- [x] Run the first real build on Java 27 (`mise exec -- ./gradlew clean build` — 634/634 passing!)
- [x] Delete `larajava-src.tgz` and `_to_delete/`
- [x] Run `git init` (initialized; no commits made yet)
- [x] Build Auth, Hashing, Signed URLs, Policies, Password Resets, Email Verification & Rust compile-time ergonomics
- [ ] Say whether to make an initial `git commit`, and which next area to prioritize (Views/JTE, Rate Limiting, Cache/Queues, or HTTP Client)
- [ ] Say whether to set a reminder for the move to Java 28 in March 2027

## Known rough edges

- `Query.find` assumes the key column is `id`; `ModelQuery` uses the model's key column.
- `withQuery` with a per-parent limit is unsupported and throws.
- `assertJsonCount(path, n)` takes its arguments in the opposite order to Laravel's
  `(count, key)`.
- Decimals on SQLite are approximate.
- A custom virtual-thread scheduler, with the event loop as carrier, would remove the two
  hand-offs per request. The seam for it is `VertxHttpServer.dispatch`; it is not built.
