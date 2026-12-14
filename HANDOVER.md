# Seroni handover

As of 14 December 2026. Written for Andrew and any new agent session that picks this up.

Seroni is a faithful multi-runtime port of Laravel — **Seroni Java 27** AND **Seroni TypeScript
(Node.js `uWebSockets.js` + Bun `Bun.serve` + Bun AOT)** — unified under one native Go `seroni`
CLI, at **1,391 passing Java tests + 22 passing Go CLI tests + 22 passing TypeScript tests on
Node 26 AND 22 passing TypeScript tests on Bun 1.4.5** (0 failed, 0 skipped, 0 warnings) on Java 27
(`temurin-27.0.1.1+4`, Gradle 9.2.0, Go 1.27, Node v26.15.0, Bun 1.4.5). It has been measured
against Laravel Go, Rust and PHP on the same app (`bench/`, results in `docs/performance.md`):
throughput cold and warm, memory, context switches and system calls per request, on a JVM
and as a GraalVM native image, on the Mac and with each app held to four CPUs in Linux
containers. `seroni new` makes a Java Inertia v3 + React/Vue 3/Svelte 5 app, a zero-Node Java
**Datastar 1.0.5 + `seroni-ui`** app (`--datastar`), or a **Seroni TypeScript** app (`--ts
--runtime=bun|node`) with Bun AOT single-binary compilation (`seroni build --target=bun-aot`).

## Resuming after a restart

Start a new session and say:

> Read `~/Developer/seroni/HANDOVER.md` and carry on with seroni.

A new session then does this, in order:

1. Read `HANDOVER.md`, `README.md`, and `docs/parity.md`, plus the House rules section of
   `docs/design/database.md`.
2. Run the verification suites directly on the Mac:
   - Java: `cd java && mise exec -- ./gradlew build --no-build-cache` (1,391 tests)
   - Go CLI: `cd cli && go test -count=1 ./...` (22 tests)
   - TypeScript: `cd typescript && pnpm run typecheck && pnpm run test:node && pnpm run test:bun` (22 tests on Node 26 + 22 tests on Bun 1.4.5)
3. Pick up the first item under **Next steps** (or ask Andrew which area he wants next if multiple
   options remain).

## Where everything is

| What | Where | Notes |
|---|---|---|
| Project source | `~/Developer/seroni` | Git repo on `main`, remote `origin` at `https://github.com/logres-io/seroni` (`git@github.com:logres-io/seroni.git`). Website & docs deployed to `https://seroni.logres.io` via GitHub Pages; CLI releases built & published via `.github/workflows/release-cli.yml`. |
| Design contracts | `docs/design/` | 25 contracts: `benchmarks.md`, `inertia-and-vite.md`, `database.md`, `database-depth.md`, `http-and-routing.md`, `broadcasting.md`, `observability-and-extras.md`, `models.md`, `pagination.md`, `validation.md`, `sessions.md`, `auth.md`, `rust-ergonomics.md`, `rate-limiting.md`, `views.md`, `http-client.md`, `processes.md`, `cache.md`, `events.md`, `queues.md`, `schedule.md`, `mail-and-notifications.md`, `storage.md`, `cli-and-console.md`, `vertx-sql.md`. |
| Parity matrix | `docs/parity.md` | Every Laravel area marked `Done`, `Partial`, or `Missing`. |
| Divergences & improvements | `docs/divergences-and-improvements.md` | Catalog of deliberate differences and improvements over Laravel PHP / Go / Rust. |
| Seroni TypeScript plan | `docs/design/seroni-typescript-plan.md` | Architectural blueprint for Seroni TypeScript targeting Node.js, Bun, and Bun AOT (`bun build --compile`) with zero-overhead build-time adapter switching. |
| Memory & thread notes | `docs/performance.md`, `docs/threads-and-memory.md` | Allocation figures and records marked `@ValueBased` for future JEP 401 value classes. |
| Local toolchains | `mise.toml`, `/opt/homebrew/bin/` | `temurin-27.0.1.1+4` via `mise`, Gradle 9.2.0 wrapper, Go 1.27.4, and `/opt/homebrew/bin/redis-server` (used automatically by `seroni-redis` tests). |
| Cross-framework benchmark | `bench/` | The same posts API on Seroni, Laravel Go, Laravel Rust and Laravel PHP; `bench/README.md` says how to run it both ways (on the Mac, and pinned to four CPUs in Linux containers under `bench/docker/`), `bench/results/` and `bench/results/linux-4cpu/` hold the numbers. Needs the `laravel` CLI (`~/.laravel/bin/laravel` 0.5.0), Rust 1.100.1 (installed beside the default 1.98.1; selected with `RUSTUP_TOOLCHAIN`), PHP 8.4 with Swoole, `wrk`, Oracle GraalVM 25 for the native image (`~/.local/share/mise/installs/java/oracle-graalvm-25.0.4.1`, passed as `GRAALVM_HOME`), and the Docker container `seroni-bench-pg` (PostgreSQL 18 on `127.0.0.1:55432`, stopped; `docker start seroni-bench-pg`). The pinned run also uses the images `seroni-bench-tools`, `seroni-bench-rustc`, `seroni-bench-php` (`bench/docker/build.sh base`) and Oracle's `native-image:25` image. |
| Legacy offline scripts | `tools/verify/` | Historical JDK 21 offline check scripts (no longer needed on the Mac where real Gradle + JDK 27 run directly). |
| Reference code | `~/Developer/flowcatalyst-framework`, `~/Developer/flowcatalyst-javalin` | Andrew's repos, read only. Source of the Vert.x + virtual-thread pattern and library versions. |
| Behaviour reference | `https://laravel.com/go/docs/<topic>` | Laravel Go docs (structure), Laravel Rust (compile-time safety), Laravel PHP (behaviour). |

Earlier design notes (Claude Docs):

- Laravel for Java 27: comparison and porting plan — <https://claude.ai/artifact/FJHVJjje3qEyb4QeSBeg4P>
- Seroni request path audit — <https://claude.ai/artifact/8W4HKyK3P1ixer7pYGfbPf>
- Seroni overnight build report — <https://claude.ai/artifact/L7kUm3b1XDDMQasBZUGyoZ>

## Recent git history

- `374b2c0` — Initial commit: Seroni core, database, sessions, auth, and Rust ergonomics
- `caeca65` — Add rate limiting (memory/database stores, Throttle middleware) and JTE views with head metadata
- `d610bfc` — Add outbound HTTP client (JDK 27 + virtual threads) and Process runner with fakes
- `4284c0d` — Add cache, atomic locks, distributed semaphores, `seroni-redis`, events, and Gradle config cache
- `559db05` — Add queues & jobs, task scheduler, AWS SigV4, mail, notifications, and file storage
- `bfe6eaa` — Add Artisan `make:*` generators, Go `seroni` CLI / `./artisan` shim, and Vert.x 5 SQL backend (`seroni-database-vertx`) with live PostgreSQL 18 parity tests and JDBC benchmark
- `9946935` — Add Inertia v3 + Vite, React starter in `seroni new`, and the cross-framework benchmark
- *(13 December 2026)* — Benchmark follow-up: memory, context switches, cold and warm throughput, lean JVM settings, AOT cache, GraalVM native image (plain and profile-guided), the four-CPU Linux run, `seroni-logging` in place of Logback, `HTTP_EVENT_LOOPS`, `IO_TRANSPORT`, native access on every JVM launch
- *(13 December 2026)* — Seroni's own JDBC connection pool in place of HikariCP, `= any(?::bigint[])` for `whereIn` on PostgreSQL, a direct ISO-8601 writer for `Instant` in JSON, a 32 MB young generation in the lean JVM settings, JDK Flight Recorder profile of the read routes, and the four-CPU run repeated on the result
- *(13 December 2026)* — Database, models & testing depth (`docs/design/database-depth.md`): `@SoftDeletes` (`withTrashed`, `onlyTrashed`, `restore`, `forceDelete`, `trashed`), model lifecycle observers & events (`ModelObserver`, `ModelHooks`, `Models.observe`, `Models.withoutEvents`, sealed `ModelEvent`), query subqueries/unions/`inOrderOf`/`skipLocked`/`noWait`, relationship existence filters (`has`, `doesntHave`, `whereHas`, `whereDoesntHave`, `whereRelation`), related aggregates (`@Sum`/`@Avg`/`@Min`/`@Max`/`@Exists` + `withSum`/`Avg`/`Min`/`Max`/`Exists`), `@JsonColumn`, `DB_TIME_PRECISION`, keyset `cursorPaginate` (`Cursor`, `CursorPage`, `CursorPaginator`), bulk writes (`insertMany`, `createMany`, `upsert`, `replicate`), `Factory<T>` + `FakeData`, `Seeder` + `db:seed` + `migrate --seed` + `make:factory`/`make:seeder`, `DatabaseAssertions`, named connections (`DatabaseManager`, `DB.using`), read/write replicas (`ReadWriteSqlExecutor`, `DB_READ_URL`, `DB_STICKY`), and `RedisSessionStore` / `RedisSessions`
- *(13 December 2026)* — HTTP, Uploads, Streaming, Routing & Exception Hooks (`docs/design/http-and-routing.md`): RFC 7578 multipart uploads (`UploadedFile` with magic-byte sniffing, `FileRules`), file/download/streaming/SSE responses (`Response.file`/`download`/`stream`/`streamDownload`/`streamEvents`, Vert.x `sendFile` & chunked VT streaming), resource & singleton routes (`Router.resource`/`apiResource`/`singleton`/`apiSingleton`), typed `RouteRef`, parameterized middleware (`name:arg`), per-route `maxBodyBytes` (413) & `timeout` (504), and `ApplicationBuilder.withExceptions(...)` (`dontReport`, `reportable`, `renderable`, `errorView`)
- *(13 December 2026)* — Broadcasting & WebSockets (`docs/design/broadcasting.md`): Reverb/Pusher Protocol v7 WebSocket server in `seroni-http-vertx` (`/app/{appKey}`), public/private/presence channels (`BroadcastHub`, HMAC-SHA256 `/broadcasting/auth`, `ShouldBroadcast` + `AfterCommit`, `BroadcastFake`), and Redis Pub/Sub fan-out (`RedisBroadcaster`)
- *(13 December 2026)* — Observability, Utilities, Extras & Packaging (`docs/design/observability-and-extras.md`): `Context` (`ScopedValue` + lazy request-scope anchor + queue propagation), `seroni-logging` `file`/`daily`/`stack` channels + automatic `Context` emission, `Str` & `Time` helpers, pure-Java RFC 7693 BLAKE2b + RFC 9106 Argon2id + multi-driver `Hasher`, Queue chains & batches (`Queue.chain`/`batch`), Feature Flags (`Feature`, `MemoryFeatureStore`, `DatabaseFeatureStore`, `FeatureFake`), OAuth / Social login (`GitHubProvider`, `GoogleProvider`, `GenericOAuthProvider`, PKCE S256 + state, `OAuthFake`), zero-dep OpenTelemetry tracing (W3C `traceparent`, `TracingMiddleware`, outbound `Http` injection, `OtlpHttpSpanExporter`), Inertia v3 scroll & live props (`Inertia.scroll`/`live`, `Scrollable` paginators), build-time JTE precompilation (`JteViewEngine.precompile` + `JteViews.precompiled`/`precompiledFromClasspath`), processor-generated GraalVM `reflect-config.json` metadata, and Vue 3 (`--vue`) & Svelte 5 (`--svelte`) starters in `seroni new`
- *(13 December 2026, uncommitted)* — Real-world app building, full Laravel Go/Rust parity & full Laravel Testing Suite: Localisation (`Translator`, `Lang`, `SetLocale`), 11 extra validation rules + `FormRequest` `messages()`/`attributes()`/`errorBag()` + multi-bag session errors, `Application.swap` (`ServiceSwap`), pure-Java `SmtpMailer`, `SmsMessage`/`SmsNotificationChannel`, `SqsQueueDriver`, Schema `change()`/`vector`/`morphs`/`storedAs`/`virtualAs`/`check`/`fullText`/views/`withoutForeignKeyConstraints`/`dumpSql`/`schema:dump`/`--database`, Query `JoinClause`/`whereJsonContains`/`whereJsonLength`/`whereFullText`/pgvector distance/`insertUsing`/`insertReturning`/`limitPer`/`cursor`/`outsideTransaction`/`Paginator.linksHtml`, Eloquent `@UlidKey`/`related`/`createRelated`/`associate`/`dissociate`/polymorphic `morph*`/`has*Through`/`latestOfMany`/`oldestOfMany`/pivot columns (`WithPivot<T>`), Durable Workflows (`WorkflowEngine`/`Workflows`/`DatabaseWorkflowStore`), `ServiceProvider`, Inertia `InertiaPageRecord` & `InertiaDevTools`, `docs` & `skills:install`, and full Laravel Testing Toolkit (`AssertableJson`, `TestClient` auth/redirects/`withoutExceptionHandling`, `TestResponse` JSON/HTML/download/stream/session-bag assertions, `MutableClock` time travel, `TestHarness`, `UploadedFile.fake`/`fakeImage`, `TestConsole`/`PendingCommand`, `RefreshDatabase`, `DatabaseTransactions`, `DatabaseAssertions.assertQueryCount`/`assertMaxQueryCount`)
- `be30d1d` — Rename to Seroni (`dev.seroni`), complete Laravel parity, testing suite, CLI packaging (`seroni build --bundle/--aot/--native/--pgo`, `seroni new --auth`), and zero-copy JSON responses
- `89cc6bc` — Automated Optimistic Locking (`@Version`, `table.version()`, `OptimisticLockException` HTTP `409 Conflict`, automatic enforcement in `Models.update`/`save`/`increment`/`decrement`/`delete`, `Models.updateWithRetry`/`retryOnConflict`, HTTP `ETag`/`If-Match` helpers) and Typed SQL (`@SqlQueries` / `@Sql` / `@SqlFile` compile-time processor with `:param` validation, `IN (:ids)` expansion, optional `schema` table verification, zero-reflection positional DTO mappers, plus `ModelQuery` type-safe `join`/`leftJoin`, `selectInto`, and `TypedColumn.set`/`incrementBy` bulk updates)
- `b883935` — Post-Quantum Crypto & Signed Exports (`dev.seroni.crypto.pq`), Sealed Principal Model (`dev.seroni.identity`), Seroni Passport (`dev.seroni.passport`), Enterprise OIDC (`dev.seroni.oidc`), Production HTTP & TOTP 2FA, Datastar 1.0.5 core, Wayfinder & OpenAPI 3.1.0, and `docs/divergences-and-improvements.md`
- `4d623c3` — Full `seroni-ui` module (118 precompiled JTE components, `kit.css`, Lucide sprite, CodeMirror & Mermaid islands, theme & i18n engines, `UiAssets`, `UiViews`, `Patches`, `ViewCsp`, `ClientTheme`, 481 tests including 765 golden fixtures & XSS sweep) + `seroni new --datastar` CLI starter
- `f51dfa3` — Database-backed stores in `seroni-database` for `ApplicationIdentityStore` (`DatabaseApplicationIdentityStore`) and `PassportStore` (`DatabasePassportStore`)
- `ba400f5` — Signed Webhooks (`dev.seroni.webhook`: HMAC-SHA256 dual-secret + Ed25519 + ML-DSA-65/Hybrid + `VerifyWebhookSignature`), TOTP 2FA session challenge & `RequireTwoFactor` middleware, RFC 9110 HTTP `ByteRanges` (`206`/`416`) on `Response.file` & `PublicFiles`, and `make:queries` / `make:provider` generators
- `81ff9b5` — Operational UI Dashboard (`dev.seroni.ui.dashboard.SeroniDashboard` on `seroni-ui` + Datastar 1.0.5 SSE for health probes, routes, failed-job live retry/flush, and OpenTelemetry traces) and updated documentation
- `b8e3962` — End-to-end `seroni new --datastar` verification (including `seroni build --bundle --aot` 12-module `jlink` + AOT bundle), GraalVM native-image `resource-config.json` & auto-generated `reflect-config.json` for `seroni-core` and `seroni-ui`, and live MySQL 8.4 parity test (`MysqlLiveParityTest`)
- `2976c1c` — `seroni-bom` Gradle `java-platform` BOM, updated `README.md`, `EmbeddedDocs`, `skills:install`, and scaffolded projects migrated onto `seroni-bom`
- `afb4652` — Opt-in `--fixed-aot-address` (`-XX:ArchiveRelocationMode=0`) on `seroni build`, `bundle-aot` / `native-pgo` `seroni build` targets in `bench-build.sh`, and `docs/design/seroni-typescript-plan.md` (Node + Bun + Bun AOT architectural plan)
- `9a8f9de` — **Seroni TypeScript Phase T1**: `typescript/` monorepo with `@seroni/core` (`AsyncLocalStorage` scope & `Context`, Router, production HTTP middleware, `ByteRanges`, Datastar 1.0.5 SSE), `@seroni/runtime-node` (`uWebSockets.js` v20.72.0 native default with automatic `node:http` fallback), `@seroni/runtime-bun` (`Bun.serve()` + verified `bun build --compile --bytecode` AOT binary), `@seroni/runtime` zero-overhead conditional `"exports"` switcher, and `@seroni/testing`
- `0e673b4` — **Seroni TypeScript Phase T2**: `@seroni/database` + dual-target SQL drivers (`node:sqlite`/`postgres.js`/`mysql2` on Node vs `bun:sqlite`/`Bun.SQL` on Bun), `DB` ambient facade with nested savepoints & `afterCommit`, SARGable `QueryBuilder` + offset/keyset `cursorPaginate`, forward-only `Migrator`, immutable `defineModel` with automated optimistic locking (`versionColumn`, `OptimisticLockException` HTTP `409`, `updateWithRetry`, `ETag`/`If-Match` `412`), eager batch relations, `defineFactory`, and `defineQueries` Typed SQL (`:param` parser + `IN (:ids)` expansion + `::cast`/comment/literal safety)
- `68bb2df` — **Seroni TypeScript Phase T3**: `@seroni/security` (`Encrypter` key rotation, dual-target `Hasher` `Bun.password`/scrypt, `SignedUrl`, `DatabaseSessionStore` + CSRF, `defineFormRequest` mandatory `authorize()`, Post-Quantum `@noble/post-quantum` `ML-DSA-44/65/87` + `Ed25519+ML-DSA-65` hybrid + `ML-KEM-768/1024` envelopes + wire-compatible `ExportSigner`, sealed B2C/B2B/M2M `Principal`s + dual-secret `ApplicationIdentityService`, Post-Quantum `PassportServer` on SQLite, Enterprise Entra single/multi-tenant `OidcProvider` + `OidcFake`, wire-compatible `WebhookSigner`, RFC 6238 `Totp` + `TwoFactor`)
- `4f8bf97` — **Seroni TypeScript Phase T4**: `@seroni/async` (`MemoryCacheStore`/`DatabaseCacheStore` + atomic locks + `throttle` 429, `QueueManager`/`DatabaseQueueDriver` with `Context` propagation/`AfterCommit`/chains/backoff/`QueueFake`, 5-field `CronExpression` + `Scheduler` overlap locks, durable step-memoized `WorkflowEngine`, `EventBus`, `FeatureManager`, Pusher/Reverb v7 `BroadcastManager`, `MemoryDisk`/`LocalDisk`, `MailFake`, `ProcessFake`, W3C `traceparent` `Tracer`, `WayfinderGenerator`, and `OpenApiGenerator` 3.1.0)
- `88a63ad` — **Seroni TypeScript Phase T5**: `@seroni/ui` (exact `kit.css`, `datastar.js` 1.0.5, `lucide-sprite.svg`, `tokens.json`, `en.json`/`af.json` assets, `UiAssets` ETag/304, `ViewCsp`, `ThemeValues` CSS injection guard, `MessageBundle`/`LocaleResolver`, XSS-safe `html` tagged template + `Kit`, live Datastar SSE `SeroniDashboard`, and full Inertia v3 protocol)
- `c038d81` — **Seroni TypeScript Phase T6**: Unified Go `seroni` CLI extended for TypeScript (`seroni new <app> --ts [--runtime=bun|node]`, auto-detecting TS vs Java in `dev`/`test`/`build`/`doctor`, `seroni build --target=node|bun|bun-aot` verified end-to-end with real Bun AOT binary compilation)
- `9acf916` — Monorepo layout & split automation: renamed repo to `~/Developer/seroni`, moved all Java modules & Gradle wrapper into self-contained `java/` (alongside `typescript/` and `cli/`), wired `bench/apps/seroni` via `includeBuild("../../../java")`, and added `scripts/split.sh` + `.github/workflows/split.yml` (`splitsh-lite` for `seroni-java`, `seroni-ts`, `seroni-cli`)
- `c192928` — Added `bench/apps/seroni-ts/` (Node `uWebSockets.js` + `postgres.js`, Bun `Bun.serve` + `Bun.SQL`, and Bun AOT `--compile --bytecode`) + Linux 4-CPU Docker manifests, fixed cross-copy `ServiceKey`/`SCOPE`/`HttpException` singletons and Postgres `bigint` relation key matching, and ran live PostgreSQL 18 preview benchmarks (`bench/results/ts-preview/results.md`)
- `2689230`..`640c741` — Built the Seroni website & Laravel-structured versioned documentation site (`site/`, 112 pages across `0.1` & `main`, 0 broken links across 7,753 links, `.github/workflows/pages.yml`), Logres brand palette (`data-brand="seroni"`), dual Java 27 / TypeScript tabs, and trademark/copyright hygiene
- *(14 December 2026)* — Ran full pinned Linux container benchmarks across **4 CPUs**, **2 CPUs**, and **1 CPU** for all 8 headline variants (`Seroni Java Default JVM`, `Seroni Java Native PGO`, `Seroni TS Bun`, `Seroni TS Bun AOT`, `Seroni TS Node uWebSockets.js` on `node:24-trixie-slim`, `Laravel Rust`, `Laravel Go`, `Laravel PHP Octane`) into `bench/results/linux-{4cpu,4cpu-ts,2cpu,1cpu}/`, synced live data via `site/scripts/sync-bench-data.ts`, and added synchronized `4 CPUs | 2 CPUs | 1 CPU` switching, Multi-Core Scaling (`1c → 2c → 4c`) bars, and collision-free scatter callouts to both `/#benchmarks` and `/docs/{0.1,main}/benchmarks/`

## Standing instructions

Andrew gave these during the build, and all of them still apply:

- **Purpose:** show that Laravel can be faithfully ported to Java and that Java is a good choice
  for it. Fidelity is measured against all three official versions: Laravel Go for structure,
  Laravel Rust for compile-time safety, Laravel PHP for behaviour. The aim is for this to be the
  best of them.
- **Memory:** keep memory use low and avoid unnecessary allocations.
- **Threads:** virtual threads for anything I/O, platform threads only for genuine CPU work. Keep
  hand-offs between platform and virtual threads, and context switches, to a minimum.
- **Libraries' threads:** a library takes its threads from Seroni and does not make its own.
  Where a library would bring platform threads or per-thread state, Seroni does without it:
  the database connection pool is its own.
- **Hidden machinery:** reactive code (Mutiny or similar) is allowed where it buys performance or
  memory, as long as the user of the framework never sees it.
- **Code generation:** ahead-of-time generation only where it is essential for ergonomics or
  performance, and debugging must stay sane. In practice: annotation processors that write plain
  source.
- **No non-SARGable query helpers:** never add `whereDate`, `whereYear`, `whereMonth`, `whereDay`,
  `whereTime`, or similar column-wrapping SQL helpers that cause indexes to be skipped. Users
  should write index-friendly range predicates instead.
- **Native CLI direction:** Option 1 — Artisan commands live in Java (`seroni-console`) behind a
  small zero-dependency Go binary (`seroni`) + POSIX `./artisan` shim for auto-JDK 27 provisioning,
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
| Name and package | `seroni`, package root `dev.seroni` |
| Build | Gradle with the Kotlin DSL, version catalog in `gradle/libs.versions.toml`, wrapper pinned to 9.2.0 |
| Java | Source level 27, no preview. Records meant to become value classes carry `@dev.seroni.ValueBased`, guarded by `ValueBasedContractTest`. |
| HTTP server | Vert.x 5.2.3: event loops for I/O (`HTTP_EVENT_LOOPS`: two with four or more cores, else one; one server per loop on the same port), one virtual thread per request, the response written back on the event loop. Two thread hand-offs per request. `IO_TRANSPORT` picks `nio` (default), `epoll` or `io_uring`. |
| JVM launch | Always with `--enable-native-access=ALL-UNNAMED` (`seroni`, scaffolded and example `applicationDefaultJvmArgs`, test JVMs, benchmark manifests). Without it Netty on Java 25+ frees buffers by closing a shared arena, which stops every thread; Seroni warns at start-up when it is missing. In a native image, which has no such flag, Seroni selects Netty's pooled allocator. On Linux `seroni` also sets `MALLOC_ARENA_MAX=2` and `-XX:TrimNativeHeapInterval=1000`. Serial GC always gets `-XX:NewSize=32m` (without it: hundreds of collections a second under load). |
| Ambient state | `ScopedValue` for the app, request, services, session, transaction, and job context. No `ThreadLocal`. |
| Threads | `Threads` in `seroni-core`: virtual threads for I/O, a small platform pool for CPU work, one scheduler. |
| Database | Public `SqlExecutor` SPI with two backends: JDBC on virtual threads through Seroni's own `ConnectionPool` (no `ThreadLocal`, no proxies, no threads; HikariCP removed 13 December 2026) with a per-connection `StatementCache` on SQLite (`Database::boot`), and non-blocking Vert.x 5 SQL client (`seroni-database-vertx`, `VertxDatabase::boot`) with PostgreSQL pipelining & prepared-statement caching. |
| Code generation | `seroni-processor` writes `<Model>_` (metadata & typed columns), `<Model>_Rows` (row mapper), and `<Input>_` (binder) as plain source. No run-time reflection. |
| JSON | Jackson 3.3.0 through one shared mapper, `Json`: snake_case names, absent values left out. |
| Console & CLI | picocli 4.7.7 in `seroni-console` + zero-dependency Go binary `seroni` (`cli/`) + `./artisan` POSIX shim. |
| Logging | SLF4J 2.0.20 API in libraries; applications ship `seroni-logging`, Seroni's own backend set up by `LOG_*` variables with no configuration file (`docs/design/logging.md`). Logback and its XML are gone. |
| Tests | JUnit 6.1.3 and AssertJ 3.27.7 against real SQLite (`sqlite-jdbc 3.47.2.0`) and real ephemeral `redis-server`. No mocks. |
| Errors | Laravel's shapes: `{"message": …}` for JSON, with `error` and `trace` added only in debug; 422 for validation. |
| Migrations | Forward only, as in Laravel Go: `migrate`, `migrate:fresh`, `migrate:status`, `make:migration`. |
| Static model API | `Models`, because `Model` is the annotation's name. |

## Current state

All core framework foundations, runtime subsystems, UI kits, and developer CLI tooling are built and tested
(**1,388 Java tests + 20 Go CLI tests**, 0 failed, 0 skipped, 0 compiler warnings):

| Module | What it holds | Tests |
|---|---|---:|
| `seroni-core` | Config & `.env`, routing (resources/singletons, `RouteRef`, `withoutMiddleware`, Wayfinder TS generator, OpenAPI 3.1.0 generator), middleware (`webDefaults()`, `replace`, parameterized aliases, `maxBodyBytes`/`timeout`, `HandleCors`, `TrustProxies`, `TrustHosts`, `SecurityHeaders`, `HealthCheck`, `MaintenanceMode`), requests/responses/cookies, RFC 9110 `ByteRanges` (`206`/`416`), multipart uploads (`UploadedFile`, `FileRules`), file/download/streaming/SSE responses, encryption (`Encrypter`, `Crypt`, `Encrypted<T>`), hashing (bcrypt + RFC 9106 Argon2id), **JDK 27 Post-Quantum Crypto & Signed Exports (`dev.seroni.crypto.pq`: `Ed25519`, `ML-DSA-44`/`65`/`87`, `Ed25519+ML-DSA-65` hybrid, `SigningKeyRing`, `ExportSigner`, `PqEnvelope` `ML-KEM-768`/`1024`)**, **Signed Webhooks (`dev.seroni.webhook`: HMAC dual-secret + PQ/Hybrid + `VerifyWebhookSignature`)**, `EncryptCookies`, sessions (memory/file/cookie, multi-bag errors), CSRF, auth/policies/passwords/email verification/RFC 6238 `Totp`/`TwoFactor`/`RequireTwoFactor`, **sealed `Principal` identity model (`CustomerPrincipal`, `WorkforcePrincipal`, `ApplicationPrincipal` + dual-secret rotation)**, **Seroni Passport (PQ/hybrid OAuth2 + PATs + `PassportGuard` + `RequireScopes`)**, **Enterprise OIDC (Entra single/multi-tenant + generic + `OidcFake`)**, rate & concurrency limiting, cache/locks/semaphores, events (`AfterCommit`), queues (sync/memory/discard/SQS, chains & batches, `Context` propagation), durable workflows (`WorkflowEngine`, `Workflows`, `WorkflowContext` step/sleep/signal), scheduler (`Schedule`, `CronExpression`), pure-Java `AwsSigV4`, mail (SMTP/Resend/SES/log/array/discard/failover), notifications (mail/Slack/SMS Twilio+Vonage/memory), file storage (Local/Memory/S3), broadcasting (`Broadcast`, `BroadcastHub`, Pusher auth), `Context`, `Str` & `Time`, localisation (`Translator`, `Lang`, `SetLocale`), feature flags, consumer OAuth (`GitHub`/`Google`/generic), OpenTelemetry tracing, `ServiceProvider` lifecycle, `Application.swap`, HTML `<head>` & views, Datastar 1.0.5 core (`Datastar`, `ServerSentEventGenerator`, `DatastarAssets`), Inertia v3 (typed `InertiaPageRecord`, `InertiaDevTools`, scroll/live/defer/merge/once props, SSR), `Vite`, `PublicFiles` (with `Range` support), JDK 27 `Http` client & `HttpFake`, `Processes` & `ProcessFake`, error hooks (`withExceptions`), validation (70+ rules, custom messages/labels, named error bags) | 303 |
| `seroni-database` | Public `SqlExecutor` SPI, `ConnectionPool` + `StatementCache`, `DatabaseManager` (`DB.using`), `ReadWriteSqlExecutor` (`DB_READ_URL`/`DB_STICKY`), `TimePrecision`, raw queries + `cursor` + `outsideTransaction`, transactions (`AfterCommit.HOOK`), query builder (subqueries, unions, `inOrderOf`, `skipLocked`/`noWait`, `joinOn`, `whereJsonContains`/`Length`, `whereFullText`, pgvector `orderByVectorDistance`/`selectVectorDistance`, `insertUsing`, `insertReturning`, `limitPer`), schema builder (`change()` + SQLite table rebuilds, `ulid`, `version()`, `vector`, `morphs`, generated columns, `check`, `fullText`, views, `withoutForeignKeyConstraints`, `dumpSql`), migrations (`--seed`, `--database`, `schema:dump`), models & relationships (`@SoftDeletes`, `@UlidKey`, **`@Version` automated optimistic locking + `ETag`/`If-Match`**, `ModelObserver`/`ModelHooks`/`ModelEvent`, typed predicates/joins/`selectInto`/bulk `set`/`incrementBy`, **`@SqlQueries` compile-time typed SQL**, `Encrypted<T>`, `PasswordHash`, `@JsonColumn`, `@Input(fills=...)`, `has`/`whereHas`/`whereRelation`, `@Sum`/`@Avg`/`@Min`/`@Max`/`@Exists`, `related`/`createRelated`/`associate`, polymorphic `morphOne`/`morphMany`/`morphTo`, `hasOneThrough`/`hasManyThrough`, `latestOfMany`/`oldestOfMany`, `pivots` → `WithPivot<T>`), `Scrollable` offset & keyset cursor pagination + `linksHtml()`, `Factory<T>` + `FakeData`, `Seeder` + `db:seed`, `DatabaseAssertions`, DB stores for sessions, password reset tokens (`DatabasePasswordTokenStore`), **application identities (`DatabaseApplicationIdentityStore`), Passport OAuth2 & PATs (`DatabasePassportStore`)**, rate limits, cache/locks/semaphores, queues, notifications, feature flags (`DatabaseFeatureStore`), and durable workflows (`DatabaseWorkflowStore`) | 437 |
| `seroni-database-vertx` | Non-blocking Vert.x 5 SQL client backend (`VertxDatabase::boot`, `VertxSqlExecutor`, `VertxSqlSession`, reusable `VertxRow`, `PlaceholderRewriter` `?`→`$1..$N`, `VertxTuples`, `VertxExceptions`, PostgreSQL pipelining + prepared-statement caching, MySQL/MariaDB support) + live Docker PostgreSQL 18 parity suite & JDBC-vs-Vert.x benchmark (`-Dseroni.benchmark=true`) | 8 |
| `seroni-processor` | Annotation processor generating `<Model>_`, `<Model>_Rows`, `<Input>_`, and `<SqlQueries>_Impl` (`@Model`, `@SoftDeletes`, `@UlidKey`, `@Version`, `@JsonColumn`, `@Sum`/`@Avg`/`@Min`/`@Max`/`@Exists`, `@SqlQueries`/`@Sql`/`@SqlFile`, `@Input`, `@QueryInput`, `@Transform`, `@Default`, `@Input(fills=...)`), AND automatic GraalVM reachability metadata (`META-INF/native-image/seroni-*/reflect-config.json`) | 64 |
| `seroni-console` | `serve`, `route:list`, `about`, `key:generate`, `schedule:run`/`list`/`work`, `queue:work`/`failed`/`retry`/`flush`, `wayfinder:generate`, `openapi:generate`, `docs` (`--search`), `skills:install`, all 16 `make:*` source generators (`make:queries`, `make:provider`, …), and app commands | 20 |
| `seroni-http-vertx` | Vert.x 5 HTTP & Reverb/Pusher v7 WebSocket server (`/app/{appKey}`): one or two event loops, one virtual thread per request, `sendFile` & chunked VT streaming, `IO_TRANSPORT`, graceful shutdown | 15 |
| `seroni-redis` | Zero-dep virtual-thread pooled RESP2 Redis/Valkey client, `RedisCacheStore` (cache, locks, Lua ZSET semaphores), `RedisRateLimitStore`, `RedisQueueDriver` & `RedisQueue` (9 atomic Lua scripts), `RedisSessionStore` & `RedisSessions`, `RedisBroadcaster` & `RedisBroadcast` (`PUBLISH`/`SUBSCRIBE`) | 7 |
| `seroni-logging` | Seroni's own SLF4J 2 backend: `LOG_LEVEL`, `LOG_CHANNEL` (`stderr`, `stdout`, `file`/`single`, `daily` with `LOG_DAYS` pruning, `stack`, `null`), `LOG_FORMAT` (text or JSON), `LOG_LEVELS`, automatic `Context` emission; no configuration file, safe in a native image | 10 |
| `seroni-views` | JTE 3.2.5 compiled, contextually auto-escaped HTML templates with namespaces, `vendor/` overrides, fragments, build-time precompilation (`JteViewEngine.precompile`, `JteSourceGenerator`, `JteViews.precompiled`/`precompiledFromClasspath`), and `JteHelpers` | 5 |
| `seroni-ui` | Full Datastar 1.0.5 + JTE server-rendered UI component kit: **118 precompiled JTE components** (`Kit`, `Props`, `Classes`, `Markup`, `Nav`, `ChartGeometry`, `MarkdownHtml`, `JsonPretty`, `Theme`), full static assets (`kit.css`, `datastar.js` 1.0.5, `lucide-sprite.svg`, `fc-code-editor.js`, `fc-diagram.js`, `mermaid.min.js`, notices/licenses), `UiAssets`, `UiViews`, `Patches`, `ViewCsp`, per-tenant `ClientTheme`, `ThemeFile`/`ThemeTokens`/`ThemeValues`, i18n catalogs (`en`, `af`), built-in **`SeroniDashboard`** (overview/health/routes/queues/traces), and 482 tests (including 765 component golden fixtures & XSS injection sweep) | 482 |
| `seroni-testing` | `TestClient` (cookie jar, `newBrowser()`, `actingAs`, `withCookie`, `withSession`, `from`, `postForm`, `postMultipart`, `getJson`, `postJson`, …), `AssertableJson`, `TestConsole`, `TestHarness`, response/cookie/session/view assertions, Inertia assertions (`asInertia`, `assertInertia`, `assertProp`, `assertDeferred`, `assertFlash`, `reloadOnly`, `loadDeferredProps`), `MutableClock` | 7 |
| `examples/hello` | Full Laravel-Go-style example app (`bootstrap`, `models`, `database/migrations`, `http/requests`, `handlers`, `routes`, Inertia demo, `./seroni` & `./artisan` shims) + `javac -Werror` compilation check for database-backed `make:*` generators | 30 |
| `bench/` | Cross-framework benchmark: `apps/seroni` (Gradle subproject `:bench:apps:seroni`, four manifests: JDBC and Vert.x SQL on a lean JVM with an AOT cache, a JVM with no flags, and a GraalVM native image; `bench-build.sh` builds each into `out/<variant>/`), stock `laravel new` apps for Go, Rust and PHP with the same six routes, a zero-dependency Go harness (`harness/`: builds, starts, checks conformance, drives `wrk` cold then warm, reads physical footprint, context switches, system calls and threads from the kernel, records the flags the JVM reports, writes `results/results.json` and `results.md`), shared `db/schema.sql` and `seed.sql` | — |
| `cli/` (`seroni`) | Zero-dependency Go native CLI: auto-JDK 27 discovery & Temurin 27 download (`jdk`), standalone & subproject discovery (`project`), `.seroni/classpath.json` caching with Kotlin DSL Gradle init script (`runner`), `seroni new` project scaffolder with random `APP_KEY`, `./seroni` + `./artisan`, `--auth`, and **React, Vue 3 (`--vue`), Svelte 5 (`--svelte`), and Datastar 1.0.5 (`--datastar`)** starters (`scaffold`), `seroni dev` watcher/recompile/restart + Vite's dev server + optional queue/schedule sidecars (`dev`), `seroni test`, `seroni build` (`--bundle`, `--no-jlink`, `--aot`, `--native`, `--pgo`), `seroni doctor`, `seroni jdk`, `seroni cache:clear` | 20 (Go) |

### What has been checked

- **Full Java 27 build (`mise exec -- ./gradlew build --no-build-cache`):** 1,388/1,388 tests passing, 0 failed, 0 skipped, 0 compiler warnings (including real SQLite, real ephemeral `redis-server`, live Vert.x HTTP/SSE/WebSockets, live local TCP SMTP delivery, RFC 7693 BLAKE2b & RFC 9106 Argon2id test vectors, JDK 27 FIPS 203/204 `ML-DSA` + `ML-KEM` + hybrid signatures & Passport OAuth2/PKCE/refresh replay detection with both memory & SQLite stores, Enterprise OIDC Entra multi-tenant & PQ JWKS, HMAC/PQ signed webhooks, TOTP 2FA challenge & recovery codes, RFC 9110 `ByteRanges` 206/416, full `seroni-ui` 118-component JTE kit + 765 golden fixtures + XSS sweep + `SeroniDashboard`, Wayfinder & OpenAPI 3.1.0, automated `@Version` optimistic locking, compile-time `@SqlQueries`, durable workflow replay across SQLite restarts, Inertia allocation budget, build-time JTE precompilation, processor-generated GraalVM reachability metadata, live Docker PostgreSQL 18 parity tests for both JDBC & Vert.x SQL, and `javac -Werror` verification of every `make:*` generator).
- **PostgreSQL 18 JDBC vs Vert.x 5 PG benchmark (`-Dseroni.benchmark=true`):** full numbers in `docs/performance.md`. JDBC wins uncontended 1T (+35%, 107 µs vs 149 µs p50); under 64 virtual threads on a 10-connection pool, Vert.x 5 PG delivers **+32% higher throughput on eager-loaded models** (19,445 vs 14,724 ops/s) and **5×–8× lower p99 latency** (2.9 ms vs 23.7 ms).
- **Go CLI test suite (`cd cli && go test -count=1 ./...`) + live end-to-end test:** 13/13 unit tests passing (including React, Vue 3, and Svelte 5 Inertia starters), and the CLI cross-compiles for Linux and Windows, plus full live verification (`seroni new demo-blog --seroni-dir=...` → `seroni test` → `./artisan route:list` → `./artisan migrate` → `./artisan make:model Invoice --all` → `./artisan migrate:status` incremental recompile → `./artisan migrate` → `seroni test`), and warm-cache `./artisan route:list` running in ~0.58s with zero Gradle invocation.
- **Inertia starter, end to end (12 December 2026, Node 26.15, Chrome):** `seroni new demo-shop` → `npm install` → `npm run build` → `seroni test` (2/2) → `seroni serve`: the Welcome page mounts in the browser with the server's title, built assets are served with immutable cache headers, a stale asset version gets `409` + `X-Inertia-Location`, an unknown page renders the Error component with `404`, and an unknown `/api` path gets the JSON `404` with no cookies. With an extra page added by hand: client-side links, a deferred prop, a partial reload, a form with a validation error, and flash data after a redirect all work. `seroni dev` runs the server and Vite together (pages load from `localhost:5173` with React refresh) and leaves nothing running and no `public/hot` on Ctrl+C. With `npm run build:ssr`, `node bootstrap/ssr/app.js` and `INERTIA_SSR=true`, pages arrive rendered and hydrate; with the SSR server stopped they fall back to the browser with one warning per page. A fresh project passes `seroni test` before `npm install`.
- **Cross-framework benchmark (12 December 2026, three rounds, zero errors, seven apps):** against `go.laravel.com` 0.3.0, `laravel-rust` 0.3.0 and Laravel 13.46 on Octane/Swoole, on one PostgreSQL 18. Full tables, the reasoning and the limits are in `docs/performance.md`; in short:
  - *Throughput, warm:* level with Laravel Rust (2% ahead reading one post with Vert.x SQL, 12% behind on the paginated read), ahead of Laravel Go on every database route with JDBC, 5–7× Laravel PHP on reads. Differences under about 10% are noise on this machine.
  - *Throughput, cold:* the JVM's first second runs at 50–80% of its warm rate and it is at full speed by the third second; the first five seconds are within noise of the warm figure.
  - *CPU and context switches:* ~125,000 req/s on plain routes on 1.5 cores (Rust 2.8, Go 6.0) at 0.8 context switches per request (Rust 0.7, Go 2.2). Seroni used few cores because it had one event loop then, and that loop was at 100% of a core at that rate: it is the limit on plain routes. Each JDBC statement adds four to five switches; the Vert.x SQL client about half that. Laravel Rust does a database request in about half the switches and system calls of anything else.
  - *Carrier threads:* JDBC's switches come from the JVM starting one virtual-thread carrier per core (14), each busy 18% of the time and asleep when a parked virtual thread needs it. With 4 carriers (`-Djdk.virtualThreadScheduler.parallelism=4`, or a JVM that sees 4 cores) reading one post goes from 40,056 to 45,927 req/s and from 4.6 to 3.2 switches per request (one round each).
  - *Memory (physical footprint):* 64 MB idle / 143 MB peak on the lean JVM, against 125 / 212 MB with no JVM flags and 10 / 34–41 MB for Go and Rust. As a GraalVM native image: 9 MB idle / 29 MB peak, below both.
  - *Start-up, relaunched:* 28 ms native image, 29 ms Go, 26 ms Rust, 165 ms JVM with an AOT cache, 440 ms without. The earlier figures (196 ms native, 80–90 ms Go and Rust) were first launches, dominated by reading the program back from disk on a swapping machine; the harness now launches five times per round and reports both.
  - *What runs at start:* models and inputs are processed at compile time. At run time picocli reads command annotations by reflection (33 ms cold on a JVM, now only for the command being run), `Models` finds `<Model>_.META` by name once per type, Jackson inspects records on first use, and Logback parses its XML (80–90 ms cold, the largest single item). The phase table is in `docs/performance.md`.
- **The same benchmark on four fixed CPUs (13 December 2026, three rounds, zero errors, eight apps, 16 database connections each):** each app in a Linux container on CPUs 0–3, `wrk` on 4–7, PostgreSQL on 8–12. Run again after the pool and young-generation changes. Tables and reasoning in `docs/performance.md` ("On four fixed CPUs"); in short:
  - *Throughput:* lean JVM on JDBC 383,000 req/s plain, 128,000 reading one post, 25,900 paginated (p99 2.5 / 2.0 / 6.5 ms); Laravel Rust 390,000 / 97,000 / 22,800 (p99 0.4 / 1.3 / 4.8 ms); Laravel Go 107,000 / 65,000 / 9,900. With no JVM flags Seroni is the fastest of the eight on every read (478,000 / 158,000 / 27,700) at 136 MB idle and 598 MB peak; the lean JVM is 64 MB idle and 131 MB peak.
  - *The young generation:* Serial GC starts with 3 MB for new objects and never grows it for a server whose requests leave nothing behind: 290 collections a second, 18% of the time spent stopping threads. `-Xmn32m` (benchmark) / `-XX:NewSize=32m` (`seroni`, scaffold, example) gives 12–20% on plain routes and reading one post and 6–7% on the paginated read for 5 MB more idle. The lean settings now cost 20% / 19% / 7% against no flags (were 31% / 28% / 12%).
  - *The connection pool:* Seroni's own pool keeps HikariCP's throughput and takes the paginated read's p99 from 11.7 to 7.3 ms. A strictly first-come-first-served pool is 10% slower for the same tail; that is where the Vert.x SQL client's pool sits, and why it trails JDBC.
  - *Measured and not adopted:* pgjdbc `prepareThreshold=1` and `assumeMinServerVersion` (no steady-state gain), Seroni's statement cache on top of pgjdbc's (3–4% slower; stays SQLite-only).
  - *`= any(?::bigint[])`* for `whereIn` on whole numbers on PostgreSQL: +3% on the paginated read over JDBC, nothing on Vert.x SQL.
  - *Profile (JDK Flight Recorder):* reading one post is kernel socket I/O (pgjdbc 37%, Netty 35% of CPU; Seroni and Jackson 14% together). On the paginated read Jackson was 18% and timestamps through `DateTimeFormatter` 5–8%; `IsoInstant` now writes them by arithmetic (no throughput change there, less CPU and allocation).
  - *Native image:* 7 MB idle / 30 MB peak, the same as Go and Rust. Profile-guided optimisation with `-march=native` adds 32% on plain routes and 11% reading one post (343,000 / 135,000 / 22,100).
  - *Vert.x SQL against JDBC:* JDBC is 31% ahead reading one post and 19% on the paginated read; level on plain routes and on the paginated p99; Vert.x SQL has fewer context switches and the lower peak memory.
  - *Native access:* without `--enable-native-access=ALL-UNNAMED` the Vert.x SQL backend ran the paginated read at 7,000 req/s instead of 18,000 (Netty closing a shared arena per result buffer). Found from thread dumps; now the rule for every launch.
  - *Event loops:* a second loop takes plain routes from about 180,000 to 300,000 req/s on four CPUs for 3 MB; a third adds nothing; database routes are unchanged.
  - *Linux memory:* `MALLOC_ARENA_MAX=2` and `-XX:TrimNativeHeapInterval=1000` take the lean JVM from 95 MB idle / 174 MB peak to 63 / 113 MB.
  - *Transports:* epoll is within noise of NIO; io_uring is 10–18% ahead reading one post and not consistently elsewhere, and needs seccomp relaxed in Docker. NIO stays the default.
- **Where the JVM's memory goes (12 December 2026):** not the heap (limits from 32 to 256 MB peak within 15 MB of each other). It is the JIT compiler's arenas (45 MB at the peak, four compiler threads because the Mac has 14 cores), freed after warm-up but kept by the macOS allocator. `-XX:CICompilerCount=2` and `MallocSpaceEfficient=1` take about 85 MB off the peak with no loss of throughput. `seroni` and the scaffold now use both; **compact object headers were already on by default** in JDK 27 (the JVM reports `true` with no flag) and the flag is now passed explicitly as well.
- **GraalVM native image of the benchmark app:** builds in about 66 s with Oracle GraalVM 25.0.4.1, serves all six routes on JDBC and passes the harness's conformance checks; also booted by hand on the Vert.x SQL backend. Compiled at Java 25 class-file level (`-Pseroni.release=25`), which the source needs no change for.
- **Allocation per request (Java 27):** 177 B for a literal route, 457 B with two parameters, 808 B for a JSON response. `AllocationBudgetTest` guards these.
- **Allocation per query (Java 27 + prepared-statement cache):** 930 B for `DB.selectOne`, 1,008 B for `Models.find`, 544 B for `Models.save` (all lower than uncached plain JDBC's 1,610 B / 680 B). `QueryAllocationBudgetTest` guards framework overhead; full table in `docs/performance.md`.
- **The connection pool starts no platform thread:** its housekeeping runs on `threads.scheduler()` and hands work to `Threads.virtual("db-pool")`; guarded by `DatabaseTest.thePoolStartsNoPlatformThreads` and `ConnectionPoolTest`.
- **AWS SigV4 verified:** bit-for-bit against official AWS S3 header-signing and presigned-URL test vectors (`AwsSigV4Test`).

### What has not been checked

- **MySQL and MariaDB live servers.** PostgreSQL 18 is now live-tested on both JDBC and Vert.x SQL; MySQL and MariaDB SQL is generated and asserted as text only.
- **The benchmark off this Mac.** The pinned run's four CPUs are virtual CPUs of a VM on the same Mac, with the load generator beside them. Not run on a Linux server or with a separate load machine.
- **Inertia with Vue or Svelte.** The server side is the same, but only the React starter exists and only React was run in a browser.
- **`seroni dev` and Vite on Windows.** The process-tree stop there uses `taskkill /T /F`; it compiles but has not been run.
- **Inertia's cost per request.** No allocation budget covers `Inertia.render` yet.
- **A native image beyond the benchmark app.** Only `bench/apps/seroni` has been compiled with `native-image`; sessions, views (JTE compiles at run time, so it cannot work as is), queues, mail and the console's other commands have not.
- **musl.** The Linux images are Debian (glibc). Alpine has not been tried.
- **`bench/results/` predates the launch change.** It holds the full run of 12 December; its start-up column is first launches. `-render` prints a dash for the first-launch column of older files.

## How the work is done

1. **Read the reference.** Check Laravel Go docs (`laravel.com/go/docs/<topic>`), Laravel Rust, and Laravel PHP where they differ.
2. **Write the contract.** Add a design doc in `docs/design/<area>.md` specifying public API, behaviour, files, and house rules.
3. **Implement & test.** Build directly in `~/Developer/seroni` with real SQLite / real ephemeral Redis / real `javac` tests (no mocks).
4. **Verify & audit.** Run the full build and house-rule checks (`Instant.now`, `ThreadLocal`, `String.format`, nested classes, `ValueBasedContractTest`, allocation budgets).
5. **Update docs.** Update `docs/parity.md`, `HANDOVER.md`, and (when allocation numbers change) `docs/performance.md`. Commit only when Andrew asks.

## Verifying

Run directly on the Mac:

```sh
# Full Java 27 build and test suite (806 tests, including ephemeral redis-server)
cd ~/Developer/seroni
mise exec -- ./gradlew build --no-build-cache --console=plain

# Note: after rapid consecutive edits to a dependency module, pass --rerun-tasks if Gradle
# marks a task UP-TO-DATE due to filesystem timestamp granularity.

# Go CLI tests and binary build (12 tests)
cd ~/Developer/seroni/cli
go test -count=1 ./...
go build -o lj ./cmd/seroni

# Cross-framework benchmark (about an hour and a half; close other programs first). See bench/README.md.
cd ~/Developer/seroni
docker start seroni-bench-pg
go build -C bench/harness -o bench-harness .
GRAALVM_HOME=~/.local/share/mise/installs/java/oracle-graalvm-25.0.4.1 \
  mise exec -- bench/harness/bench-harness bench/apps/seroni/bench.json \
  bench/apps/seroni/bench.vertx.json bench/apps/seroni/bench.default-jvm.json \
  bench/apps/seroni/bench.native.json \
  bench/apps/laravel-go/bench.json bench/apps/laravel-rust/bench.json bench/apps/laravel-php/bench.json
docker stop seroni-bench-pg

# The same pinned to four CPUs in Linux containers (about two hours): bench/README.md,
# "Four fixed CPUs". Check `sysctl vm.swapusage` and `uptime` first: a busy Mac ruins it.
```

Notes:
- Gradle 9.2.0's Kotlin DSL (`.gradle.kts`) works cleanly on JDK 27, whereas Groovy DSL (`.gradle`) scripts fail with ASM major version 71 (`Unsupported class file major version 71`). Always use `.gradle.kts` (including for init scripts).
- `seroni-redis` tests automatically launch an ephemeral `/opt/homebrew/bin/redis-server` on an unused localhost port and tear it down after the suite.

## Next steps

1. **What the benchmark showed is worth doing next:**
   - **The paginated read in one statement** (`count(*) over ()` instead of a count and a
     page). Not tried; measure carefully, the window function is not free for PostgreSQL.
   - **JSON responses without the final copy.** Jackson builds the bytes in blocks and
     copies them into one array: a fifth of the paginated route's allocation.
   - **The Vert.x SQL client's pool hands connections out strictly in order**, and a
     strictly fair JDBC pool measures the same as it does, 10% under the unfair one. Whether
     the Vert.x pool can be made to behave otherwise has not been looked into.
   - **The Mac benchmark has not been rerun** since the pool and young-generation changes;
     `bench/results/` (not `linux-4cpu/`) and the Mac section of `docs/performance.md` are
     from 12 December.
   - **G1 instead of Serial GC** was 8–28% faster than the old lean settings at a 64 MB
     limit for about 25 MB more at the peak; against `-Xmn32m` it is ahead only on plain
     routes. Kept Serial; worth another look for apps with large heaps.
   - **`seroni build` produces the optimised application (decided by Andrew, 13 December).** The
     `seroni` binary is what builds an app for deployment, so the optimisation belongs in it and
     not in a script beside the benchmark:
     - a `jlink` runtime holding only the modules the app needs (54 MB measured, against a
       484 MB image on the full JDK), so a deployment is self-contained;
     - an AOT cache recorded by a training run, for start-up (about 430 ms to 170 ms) and
       idle memory. The cache is good only for the runtime that recorded it, so it is
       recorded **with the `jlink` runtime**, after linking, on the target platform;
     - a launcher with the lean JVM settings (`docs/threads-and-memory.md`).
     Open design points: how the app says what its training run exercises (the benchmark
     uses `bench/apps/seroni/exercise.sh`), and building for Linux from a Mac (the
     benchmark does the platform-dependent steps in a container). Then move the benchmark's
     JVM variants onto `seroni build` and run the benchmarks again; `bench-build.sh` does these
     steps by hand today, without `jlink`.
   - **Native image as a supported target.** With profile-guided optimisation the benchmark
     app is as small as Laravel Go and Rust and faster than the lean JVM. To support it:
     generate the reachability metadata in `seroni-processor` instead of recording it with
     the tracing agent, precompile JTE templates, and give `seroni build` a native mode with the
     profile step.
   - **Context switches on database routes.** Laravel Go and Rust need a tenth of Seroni's.
     Options: the Vert.x SQL client on the HTTP server's own event loops, or a custom
     virtual-thread scheduler with the event loop as carrier (`VertxHttpServer.dispatch`).
   - **`-XX:ArchiveRelocationMode=0`** takes another 20 MB off the lean JVM's idle memory on
     Linux; it is a diagnostic flag and gives up address randomisation for the AOT cache, so
     it needs Andrew's decision.
   - **Start-time work that could move to the build.** Commands described without run-time
     reflection (picocli's programmatic API, or `seroni-processor` generating the model),
     and generated JSON writers for records.
   - **Timestamp precision.** Laravel Go and Rust have `DB_TIME_PRECISION`; Seroni returns
     microseconds from `Models.create` even when the column stores whole seconds.
2. **Shipping & deployment packaging:**
   - Wire `seroni build` to produce `jlink` + AOT cache bundles and native-image PGO builds (leveraging the build-time JTE precompilation and processor-generated GraalVM `reflect-config.json` already built).
   - Optional auth pages for starters and `examples/hello` Inertia page.
   - Optional benchmark reruns (Mac rerun + Linux 4-CPU rerun after `seroni build` `jlink` + AOT).

## Waiting on Andrew

- [ ] Rename the outer repository folder from `~/Developer/larajava` to `~/Developer/seroni` (then optionally move the Java root into `java/` alongside `typescript/` and `cli/` in one clean `git mv` commit before setting up `splitsh-lite` GitHub splits)
- [ ] Say whether `-XX:ArchiveRelocationMode=0` should be a default on Linux (currently opt-in via `seroni build --fixed-aot-address`)
- [ ] Decide if you want a **Seroni TypeScript benchmark app** added to `bench/apps/seroni-ts/` to measure Node (`uWebSockets.js`), Bun (`Bun.serve`), and Bun AOT directly against Seroni Java, Laravel Go, Laravel Rust, and Laravel PHP on the same 4-CPU Linux harness!
- [ ] Say whether to set a reminder for moving from Java 27 to Java 28 in March 2027

## Known rough edges

- `Query.find` assumes the key column is `id`; `ModelQuery` uses the model's key column.
- `withQuery` with a per-parent limit is unsupported and throws.
- `assertJsonCount(path, n)` takes its arguments in the opposite order to Laravel's `(count, key)`.
- Decimals on SQLite are approximate.
- `Models.create` returns timestamps with microseconds even when the column is `timestamp(0)`, so the response can differ from the stored row by a fraction of a second.
- JTE templates (including the Inertia root view `resources/views/app.jte`) are compiled at run time on first use, not at build time.
- Public files up to 2 MiB each (32 MiB in all) are held in memory after first use; larger files are read on every request, and there are no range requests.
- An XHR request now counts as wanting JSON only when its `Accept` is absent, empty or contains `*/*`, so that Inertia visits (`Accept: text/html, application/xhtml+xml`) get HTML error pages. An XHR that sends `Accept: text/html` alone used to get JSON errors.
- A root fallback route does not answer for `/api` (see Deliberate differences in `docs/parity.md`).
- Inertia shares one error bag (`errors`); `X-Inertia-Error-Bag` nests it under the named bag, but handlers cannot put errors into several bags.
- Records sent as Inertia props are written with snake_case keys and without nulls, like every other JSON response; map keys are written as given.
- The starter's `package.json` pins the same Vite+ toolchain as Laravel Go's starter (`vite-plus 1.8.0`); `npm install` prints two deprecation warnings from its dependencies.
- `seroni` and the scaffold now pass `-XX:CICompilerCount=2`. On a server with many cores and a large app that slows warm-up; `JAVA_OPTS` replaces `seroni`'s list.
- The benchmark's Seroni package is 68 MB with the AOT cache (15 MB without); the cache is tied to the exact JDK build and classpath it was recorded with.
- `epoll` and `io_uring` need Netty's native library for the platform on the class path (the benchmark app adds both for Linux); without it `IO_TRANSPORT` falls back to `nio` with a warning. Docker's default seccomp profile blocks io_uring.
- The profile-guided native image is built with `-march=native`, so it runs only on the kind of CPU it was built on, and its profile comes from the benchmark's own routes.
- A native image needs GraalVM, and the newest (25) cannot read Java 27 class files, so the benchmark compiles the same source with `-Pseroni.release=25` into `build/release25/`. That switch exists only for this.
- `Models` and the input binder find `<Model>_.META` / `<Input>_.META` by class name, once per type. That is reflection, against the house rule, and is why a native image needs metadata for every model and input.
- A custom virtual-thread scheduler, with the event loop as carrier, would remove the two hand-offs per request. The seam for it is `VertxHttpServer.dispatch`; it is not built.
