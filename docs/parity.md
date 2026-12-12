# Parity with Laravel

What Larajava has, measured against Laravel Go (the reference for structure) and Laravel Rust
(the reference for compile-time safety), with Laravel PHP noted where they differ. **Done** means
built and tested here; **Partial** lists what is missing; **Missing** means not started.

Tested on Java 27 (`temurin-27.0.1.1+4`, Gradle 9.2.0) against SQLite. PostgreSQL, MySQL and
MariaDB SQL is generated and asserted as text only; driver-side prepared-statement cache settings
are configured for all three.

## Core

| Area | Status | Notes |
|---|---|---|
| `.env` and typed config | Done | `APP_*`, `HTTP_*`, `THREADS_CPU`, `LOG_REQUESTS`, `DATABASE_URL`, `DB_*`, `SESSION_*` |
| Services without a container | Done | A record bound through `ServiceKey`, like `services.From(ctx)` |
| Routing | Partial | Parameters, constraints, groups, names, static `Router.view(...)`, URL generation (`Urls.to/route/fullUrl`), signed & temporary signed URLs (`Urls.signedRoute`, `Urls.temporarySignedRoute`, `ValidateSignature` middleware, `Request.hasValidSignature`), HEAD, 405, per-route `withoutMiddleware`. Missing: resource/singleton routes (`only`/`except`/nested), compile-time typed route links (`route!(users::show, &post)` in Rust) |
| Middleware | Partial | Global, aliases, groups, `webDefaults()`, `replace(alias/class, ...)`, per-route `withoutMiddleware`, errors rendered at every layer. Missing: middleware parameters/arguments, per-route body size limits & timeouts (in Rust & Go) |
| Requests and responses | Partial | Text, HTML, JSON (snake_case keys), redirects (`Redirect.back` using `Referer` or session previous URL, `Auth.redirectIntended`, `.with(...)`, `.withInput()`, `.withError(...)`, `.withErrors(...)`), cookies (`Cookie`, `SameSite`, `withCookie`, `withoutCookie`), `bearerToken()`, `user(Class)`, `queryInput(Class)`, typed inputs from JSON, form bodies and query strings. Missing: streaming, files and downloads, uploads, content negotiation beyond JSON-or-HTML |
| Error rendering | Partial | Laravel's shapes: `{"message": …}` for JSON, status and reason for HTML, type and trace only with `APP_DEBUG`, `HttpException.abortIf` / `abortUnless` / `withHeader` (from Rust). Missing: custom error views, `Report`/`Ignore`/`Render` hooks, the debug page |
| Tasks | Done | `Tasks.all` (Go's `task.Run`), `Tasks.compute`, `Tasks.background`, `Lottery` |
| HTTP server | Done | Vert.x 5, one virtual thread per request, graceful shutdown |
| Encryption | Done | `Encrypter` (`AES-256-CBC` + HMAC-SHA256, `AES-128-CBC`, `AES-256-GCM`, `AES-128-GCM`), constant-time MAC verification, `APP_KEY` / `APP_PREVIOUS_KEYS` rotation, `Crypt` facade, redacted `Encrypted<T>` refusing JSON serialization (from Go & Rust), automatic `@Model` `Encrypted<String>` and `Encrypted<T>` JSON column encryption/decryption & key-rotation re-encryption, `key:generate` |
| Hashing | Done | Pure-Java OpenBSD bcrypt (`$2b$`/`$2a$`/`$2y$`, 72-byte UTF-8 check, `BCRYPT_ROUNDS` default 12 or 4 in `testing`), offloaded to `Threads.compute`, redacted `Password` & `PasswordHash` refusing JSON serialization, automatic `@Model` `PasswordHash` columns, `Hash.make/check/needsRehash/passwordRule()`. Missing: Argon2id |
| Cookies | Done | RFC 6265 `Cookie` & `CookieCodec`, `Cookie.of/session/forever/forget`, `EncryptCookies` middleware with name-bound HMAC prefix (anti-cookie-swapping) and `except(...)` exclusions |
| Sessions | Partial | `SessionManager`, `StartSession` middleware, `memory`, `file`, `cookie` (with 4 KB limit check) and `database` (`DatabaseSessionStore`, `SessionSchema.createTable()`) drivers, `SESSION_ENCRYPT`, dot-notation `put`/`get`/`pull`/`forget`, flash (`flash`, `now`, `reflash`, `keep`), `flush` (preserving CSRF token), `regenerate`/`invalidate`, lottery GC (`Lottery.odds(2, 100)`), `destroyOthers`. Missing: Redis session store |
| CSRF protection | Done | `PreventRequestForgery` middleware: `Sec-Fetch-Site` (`same-origin`, optional `allowSameSite()`), constant-time token check (`_token`, `X-CSRF-TOKEN`, plain or encrypted `X-XSRF-TOKEN`), `403` with `X-CSRF-Error: token-mismatch`, `XSRF-TOKEN` cookie (`HttpOnly=false`), glob `except(...)`, per-route `withoutMiddleware` |
| Auth, policies, passwords & email verification | Done | `Auth` facade (`attempt`, `validate`, `login`, `logout`, `user`, `requireUser`, `check`, `guest`, `id`, `updatePassword`, `redirectIntended`, `currentPasswordRule`), `AuthSession` (session + password fingerprint invalidation + 400-day `remember_web` cookie), `AuthVia` stateless request guards, `Authenticate`, `RedirectIfAuthenticated`, `RequireVerifiedEmail`, `ModelUserProvider`, typed `Ability`/`GuestAbility` policies (`authorize`/`can`/`cannot`/`checkAbility` + `AuthResponse`), `PasswordBroker` (`MemoryPasswordTokenStore`), `EmailVerification` (signed URLs) |
| Console | Partial | `serve`, `route:list`, `about`, `key:generate`, `migrate`, `migrate:fresh`, `migrate:status`. Missing: `make:*`, scheduling, the project scaffolder |
| Testing | Partial | `TestClient` (shared cookie jar, `newBrowser()`, `actingAs`, `withIp`, `Sec-Fetch-Site: same-origin` default, `withCookie`/`withRawCookie`, `withSession`, `from`, `postForm`/`putForm`/`patchForm`, `getJson`/`postJson`), `TestResponse` (`assertAuthenticated`/`As`/`Guest`, `assertTooManyRequests`, `assertViewIs`/`Has`/`Present`/`Missing`, `assertCookie`/`Present`/`Missing`/`Expired`, `assertSessionHas`/`Missing`/`HasErrors`, `assertInvalid`), `MutableClock`, `ModelQueryLog` for statement counts. Missing: factories, model assertions, service swapping helpers |
| Typed validation and form requests | Partial | `@Input` records with generated binders (JSON, form bodies, query strings), `@Transform` (`LOWERCASE`, `UPPERCASE`, `TRIM`, `SQUISH`) running before validation rules, `@Input(fills = Model.class)` compile-time validated fill structs (`@Fill(column, skip)`), lenient `@QueryInput` + `@Default` query filters (`Request.queryInput`), about 60 rules with Laravel's English messages, `Hash.passwordRule()`, `Auth.currentPasswordRule()`, `Sometimes<T>`, nested inputs and lists, `authorize()` required by the compiler (from Rust), 422 in Laravel's JSON shape, redirect-back with flashed `_errors` and sanitized `_old_input` on web routes, `unique`/`exists` database rules. Missing: uploads and file rules, `timezone`, `json`, `base64`, `ulid`, `macAddress`, `dateFormat`, `urlSchemes`, `minDigits`/`maxDigits`, `allowedKeys`/`requiredKeys`, wildcard paths (`items.*.x`; use `each`), named error bags, custom messages and labels, localisation |
| Views & HTML `<head>` | Done | `larajava-core` `Head`/`HeadConfig`/`HeadRenderer` (title templates, canonical URLs, Open Graph, Twitter cards, JSON-LD, XSS escaping), `Html`, `ViewEngine`, `ViewRegistry`, `ViewHelpers`, `ViewResponse` (`fragment`, `fragmentIf`, `withHtml`, `withErrors`), `Views` (`make`, `of`, `render`, `exists`, `share`), `Router.view(...)`; `larajava-views` JTE 3.2.5 engine (`ContentType.Html`, dot-notation, package namespaces + `vendor/` overrides, fragments, dev reload, precompiled mode) |

## Database

| Area | Status | Notes |
|---|---|---|
| Connections | Partial | One connection from `DATABASE_URL`, HikariCP on virtual threads (`Threads.virtual`, `Threads.scheduler`), lazy connect, per-connection prepared-statement cache for SQLite (`DB_STATEMENT_CACHE_SIZE`, default 256) and driver cache settings for PostgreSQL/MySQL/MariaDB. Missing: named connections, scoped default connections, runtime connections, read replicas, `DB_STICKY`, init statements, query listeners |
| Raw queries | Partial | `select`, `selectOne`, `exec`, `unprepared`, `DB.in`. Missing: `Cursor`, `SelectSets`, `db.Rows` bulk values, `returning` rows |
| Transactions | Done | Ambient through `ScopedValue`, savepoints, retry on deadlock, `afterCommit`. Missing: manual `Begin`, `Outside`, `Concurrent` |
| Errors | Done | `QueryException` with failure kinds, `NotFoundException` (404), `MultipleRowsException` |
| Row mapping | Done | Records by snake_case column, `@Column`, scalars, `Row`; models use generated mappers |
| Query builder | Partial | The where family, groups, raw, ordering, grouping, limits, joins, reads, aggregates, chunking by key, inserts, upserts, updates, deletes, locks, `toSql`. Missing: subqueries, `JoinOn`, unions, JSON operators, full-text, vectors, `InsertUsing`, `UpsertSet`, `Chunk`, `LimitPer`, `InOrderOf`, `SkipLocked`/`NoWait`. Deliberately omitted: non-SARGable column-wrapping date helpers (`whereDate`/`whereYear`/`whereMonth`/`whereDay`/`whereTime`) that prevent index use — use range predicates instead |
| Pagination | Partial | `paginate` and `simplePaginate` on queries and models, Laravel's JSON shape and link window, URL options. Missing: cursor pagination, HTML link rendering |
| Schema builder | Partial | Create, alter, rename, drop, introspection, the common column types and modifiers, indexes, foreign keys, `SessionSchema.createTable()`. Missing: `Change()`, SQLite table rebuilds, generated columns, full-text/spatial/vector indexes, morphs, views, checks, `WithoutForeignKeyConstraints`, `Online()` |
| Migrations | Partial | Forward-only, compiled in, listed explicitly, one transaction each, status. Missing: `make:migration`, `schema:dump` and squashing, `--database`, `--seed` |
| Models | Partial | `@Model` records with generated metadata (`Post_`), **compile-time typed column descriptors & predicates** (`TypedColumn`, `StringColumn`, `TemporalColumn`, `EncryptedColumn` rejecting `.eq()` on encrypted/hash columns at compile time; `where`/`filter`, `orderBy(col.desc())`, `pluck(col)`, `value(col)`), **automatic `Encrypted<String>`, `Encrypted<T>` JSON & `PasswordHash` columns** (transparent encrypt/decrypt, key-rotation re-encrypt, omitted from JSON), **compile-time validated fill structs (`@Input(fills = Post.class)`)** with `Models.create/update(model, form, overrides)`, `Models.query/find/create/update/save/delete/destroy/refresh/firstOrCreate/updateOrCreate/increment/fromRoute`, timestamps, `@DbDefault`, UUID v7 keys, scopes, column names checked, Laravel-shaped JSON (column names, explicit nulls, loaded relationships only). Missing: soft deletes, hooks and events, `upsert`/`createMany`/`insertMany`, `replicate`, embedded values, plain JSON-typed columns, ULID keys |
| Relationships and eager loading | Partial | belongs-to, has-one, has-many, belongs-to-many; `with` (nested paths), `withQuery`, `withCount`, `load`/`loadMissing`, one query per level; `attach`/`detach`/`sync`. Missing: has-through, polymorphic, `of_many`, pivot columns on the related model, `withSum/Avg/Min/Max/Exists`, existence filters (`has`, `whereHas`, `whereRelation`), `Related` queries, `createRelated`, `associate`, a per-parent `limit` in `withQuery` |
| Factories and seeding | Missing | |
| Full-text and vector search | Missing | |

## Everything else in Laravel Go and Rust

| Area | Status | Notes |
|---|---|---|
| Hashing (bcrypt) & redacted `PasswordHash` | Done | `Bcrypt`, `Hasher` on `Threads.compute`, `Hash` facade, `Password`, `PasswordHash`. Missing: Argon2id |
| Authentication, authorization policies, password resets, email verification | Done | `Auth`, `AuthSession`, `AuthVia`, `Authenticate`, `RedirectIfAuthenticated`, `RequireVerifiedEmail`, `ModelUserProvider`, `Ability`/`GuestAbility`/`AuthResponse`, `PasswordBroker`, `EmailVerification` |
| Rate limiting & concurrency limiting | Done | Token-bucket `RateLimiter` / `RateLimit` (`attempt`, `check`, `hit`, `clear`, `remaining`, `concurrency`), `Limit` (`perSecond/Minute/Hour/Day/per`), `TooManyAttemptsException` (429 + `Retry-After` + `.on(field, msg)`), `MemoryRateLimitStore`, `DiscardRateLimitStore`, `DatabaseRateLimitStore` + `RateLimitSchema`, `RedisRateLimitStore` + `RedisRateLimits`, `Throttle` middleware (`and`, `bucket`, `by`, `global`, `X-RateLimit-*` headers), and `ConcurrencyLimit` middleware (`max`, `lease`, `waitUpTo`, `bucket`, `by`, `global`, `store`, `X-Concurrency-Limit` header) backed by distributed semaphores |
| Signed URLs & URL helpers | Done | `Urls.to/route/signedRoute/temporarySignedRoute/hasValidSignature/fullUrl`, `ValidateSignature` middleware |
| Request logging context & log channels | Missing | In Go & Rust (`context`, `logging`) |
| HTTP client (retries, streaming/SSE, faking, on JDK 27 + virtual threads) | Done | `Http`, `PendingRequest` (`baseUrl`, `urlParameters` `{name}`/`{+name}`, `query`, `header`/`headers`, `token`/`basicAuth`, `redactUrl`, `json`/`form`/`body`/`bodyFile`/`attach` multipart, `timeout`/`connectTimeout`/`totalTimeout`, `retry` with `Retry-After` & `retryWhen`, `ensureSuccessful`, `beforeSending`/`afterResponse` hooks, `stream` + `SseReader`), `HttpClientService` on JDK 27 `HttpClient` + virtual threads, `HttpFake` (`respond`, `sequence`, `callback`, `failedConnection`, `preventStrayRequests`, `allowStrayRequests`, assertions) |
| Process runner (with timeouts, streaming & faking) | Done | `Processes`, `ProcessRunner` (`dir`, `timeout`/`forever`/`idleTimeout`, `env`/`envs`/`unsetEnv`/`withoutInheritingEnv`, `input`, `quietly`, `onOutput`, `ensureSuccessful`, `run`, `shell`, `start`, `startShell`), `RunningProcess` (`pid`, `waitUntil`, `stop`, `waitForResult` with virtual-thread stream pumping & process-tree cleanup), `ProcessFake` (`respond`, `sequence`, `timedOut`, `failedToStart`, `callback`, `preventStrayProcesses`, assertions) |
| Strings & date/time helpers | Missing | In Go & Rust (`strings`, `time`) |
| Cache, atomic locks & semaphores (memory, database, Redis) | Done | `Cache` / `CacheManager` / `CacheRepository` (`get`, `has`, `pull`, `many`, `put`, `add`, `putMany`, `touch`, `remember`, `flexible` SWR with double-checked background refresh, `memo` per-request cache, `increment`/`incrementOrAdd`, `forget`, `flush`, `prune`), `MemoryCacheStore`, `DiscardCacheStore`, `FailoverCacheStore` (locks & semaphores stay on primary), `DatabaseCacheStore` + `CacheSchema` (`cache`, `cache_locks`, `cache_semaphores`), `RedisCacheStore` (`SET NX PX` / Lua locks + Lua ZSET semaphores), `CacheLock` (423 `LockTimeoutException`), `CacheSemaphore` (`acquire`, `release`, `refresh`, `activeCount`, `run`, `block`/`blockRun`/`blockCall`, `restorePermit`) |
| Redis / Valkey client | Done | `larajava-redis`: virtual-thread-native pooled RESP2 `RedisClient` (zero third-party deps, zero platform threads, `redis://` & `rediss://`, `AUTH`, `SELECT`, `PING`, `GET`/`SET`/`PX`/`NX`/`DEL`/`INCRBY`/`PEXPIRE`/`FLUSHDB`/`EVAL`), `RedisCache` (`REDIS_CACHE_DB` default 1), `RedisCacheStore`, `RedisRateLimitStore` |
| Queues and jobs (database, Redis, SQS) | Missing | |
| Durable workflows | Missing | |
| Scheduler | Missing | |
| Events and listeners | Done | `Events` (`dispatch`, `dispatchInBackground`), `EventDispatcher` (`builder().listen(...).listenAtDispatch(...).boot()`), concrete + interface + wildcard (`Object.class`) listeners, `AfterCommit` `ScopedValue` transaction bridge (regular listeners wait for commit & discard on rollback; `listenAtDispatch` & `AtDispatchEvent` run inside transaction), per-app `EventFake` (`on`, `only`, `except` + assertions) |
| Mail (Resend, SES), Notifications, Slack, SMS | Missing | |
| File storage (`filesystem`) | Missing | |
| Broadcasting & WebSockets (Reverb-compatible) | Missing | |
| Inertia (React, Vue, Svelte, SSR) and Vite | Missing | |
| OAuth / social login | Missing | |
| Feature flags | Missing | |
| OpenTelemetry tracing | Missing | |
| Packages / service providers | Missing | |
| Agent skills and embedded docs | Missing | |

## Deliberate differences

| Laravel | Larajava | Why |
|---|---|---|
| Go passes `ctx`; PHP uses facades | `ScopedValue` holds the app, request, services, session and transaction | Same reach as a facade, no per-thread state, nothing to pass |
| Go returns `(T, error)` | Unchecked exceptions; a missing row is a 404 | Idiomatic Java, and handlers stay as short as Go's `web.Fail(err)` |
| Go fills structs by reflection; Rust uses macros | Records; an annotation processor writes mappers as source | No run-time reflection, columns checked by `javac`, debuggable output |
| Go models are changed in place | Model writes return a new record | Records are immutable and become value classes later |
| Go's `model.Query[T]`, `model.Create` | `Models.query(T.class)`, `Models.create` | `Model` is the annotation's name |
| Go's `Authorize` on an input is optional | `authorize()` has no default, so leaving it out fails to compile | Laravel Rust's rule, enforced by `javac` |
| Go binds inputs by reflection | An annotation processor writes each binder as source | No run-time reflection; type errors become validation errors |
| Go's `Default`, `Float`, `Boolean`, `Enum` | `defaultValue`, `floatColumn`, `bool`, `enumeration` | Java keywords |
| Migrations prompt in production | They refuse without `--force` | Nothing to prompt on an unattended deploy |
| `whereDate` / `whereYear` / `whereMonth` / `whereDay` / `whereTime` | Deliberately omitted | Wrapping a column in SQL functions makes predicates non-SARGable and skips B-tree indexes; use range predicates (`>= start AND < end`) instead |
