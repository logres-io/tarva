# Seroni

Laravel on Java 27, ported from Laravel Go's design with Laravel Rust's compile-time checks: one
virtual thread per request, services in a record instead of a container, models as records with
generated metadata, typed inputs that must say who may send them, and Laravel's shapes for
routes, errors, JSON, validation messages and pagination.

It is built to run in little memory, with the fewest thread hand-offs and the least garbage per
request and per query; see [docs/performance.md](docs/performance.md) and
[docs/threads-and-memory.md](docs/threads-and-memory.md).

[docs/parity.md](docs/parity.md) lists what matches Laravel; [docs/divergences-and-improvements.md](docs/divergences-and-improvements.md) catalogs every deliberate architectural difference and improvement over Laravel PHP / Go / Rust.
[docs/design](docs/design) holds the contract each part was built from.

**Status:** built and tested across **Java 27** (`temurin-27.0.1.1+4`, Gradle 9.2.0 — 1,391 Java tests against live SQLite, PostgreSQL 18 JDBC & Vert.x SQL, and MySQL 8.4), **Go 1.27** (22 unified `seroni` CLI tests), and **Seroni TypeScript** (`typescript/` — 22 tests passing on **Node.js v26.15.0** with native `uWebSockets.js` + `node:sqlite`, 22 tests passing on **Bun 1.4.5** with `Bun.serve` + `bun:sqlite`, plus verified **Bun AOT** `--compile --bytecode` single binaries).

**Against the other Laravels:** on the same posts API and the same PostgreSQL, with each app
held to four CPUs, Seroni's throughput on a JVM is level with Laravel Rust (15% behind on
plain routes, 15% ahead reading one row), 1.7 to 3 times Laravel Go and many times Laravel
PHP on Octane. It is at full speed within three seconds of starting. On a JVM it uses 60 MB
idle and 110–170 MB under load, several times Go and Rust; compiled to a GraalVM native image
with profile-guided optimisation the same app uses 7 MB idle and 29 MB under load, the same as
either, and is faster than the JVM with those memory settings. The numbers and their limits
are in [docs/performance.md](docs/performance.md); the benchmark itself is in [bench](bench).

## Requirements

Java 27, no preview features. Compact object headers and G1 are its defaults, and its HTTP client
speaks HTTP/3.

```sh
mise install                       # temurin-27, from mise.toml
./gradlew test
./gradlew :examples:hello:run      # http://127.0.0.1:8000
```

The wrapper pins Gradle 9.2.0. If that Gradle will not run on JDK 27 itself, either move the
wrapper forward (`./gradlew wrapper --gradle-version <newer>`) or run Gradle on a JDK 25 by
setting `org.gradle.java.home` in `~/.gradle/gradle.properties`; JDK 27 stays the toolchain.

**Planned for March 2027:** move the build to Java 28. Value classes (JEP 401) are a preview
feature there, so the shipped jars keep plain records until the feature is final; the records
meant to become value classes are listed in [docs/threads-and-memory.md](docs/threads-and-memory.md).

## A new app

```sh
cd cli && go build -o seroni ./cmd/seroni       # the unified native CLI (Java 27 & TypeScript)
seroni new shop --seroni-dir ~/Developer/seroni               # Java: React + Inertia v3 (or --vue, --svelte, --auth)
seroni new portal --datastar --seroni-dir ~/Developer/seroni  # Java: zero-Node Datastar 1.0.5 + Seroni UI Kit
seroni new web --ts --runtime=bun --seroni-dir ~/Developer/seroni  # TypeScript: Bun / Bun AOT (or --runtime=node)
cd shop
npm install                                     # bun install for --ts --runtime=bun; skipped for Java --datastar
seroni dev                                      # watch server (Java or TypeScript)
seroni test                                     # JUnit 6 (Java) or bun test / node --test (TypeScript)
seroni build --bundle --aot                     # Java: self-contained jlink + AOT bundle
seroni build --target=bun-aot                   # TypeScript: standalone Bun AOT binary
```

Choose **Inertia v3** (React, Vue 3, or Svelte 5 + TypeScript + Tailwind) or the zero-Node **Datastar 1.0.5 + `seroni-ui`** server-rendered component kit (118 precompiled JTE components + built-in `SeroniDashboard`).

## Modules

| Module | What it holds |
|---|---|
| `seroni-bom` | Gradle `java-platform` BOM aligning all Seroni module versions |
| `seroni-core` | Config & `.env`, routing, Wayfinder & OpenAPI 3.1.0, middleware (`HandleCors`, `TrustProxies`, `TrustHosts`, `SecurityHeaders`, `HealthCheck`, `MaintenanceMode`, `ByteRanges`), JDK 27 Post-Quantum crypto (`ML-DSA`, `ML-KEM`, hybrid, `ExportSigner`), sealed B2C/B2B/M2M `Principal`s, Seroni Passport, Enterprise OIDC, signed webhooks, TOTP 2FA, encryption/hashing, sessions, CSRF, rate/concurrency limits, cache/locks/semaphores, events, queues, durable workflows, scheduler, mail/notifications, S3/local storage, broadcasting, OTel tracing, Datastar 1.0.5 core, Inertia v3, Vite, `PublicFiles`, validation |
| `seroni-http-vertx` | Vert.x 5 HTTP & Reverb/Pusher v7 WebSocket server (`HTTP_EVENT_LOOPS`, `IO_TRANSPORT`), one virtual thread per request |
| `seroni-database` | Virtual-thread `ConnectionPool`, raw queries, transactions, query & schema builders, migrations, `@Model` + `@Version` optimistic locking, `@SqlQueries` typed SQL, relationships, pagination, factories/seeders, DB stores for sessions/passwords/identities/Passport/cache/queues/features/workflows |
| `seroni-database-vertx` | Non-blocking Vert.x 5 SQL client backend (`VertxDatabase::boot`) with PostgreSQL pipelining & prepared-statement caching |
| `seroni-redis` | Virtual-thread-native RESP2 Redis/Valkey client (zero third-party deps, zero platform threads), cache/locks/semaphores, rate limits, queues, sessions, and Pub/Sub broadcasting |
| `seroni-processor` | Annotation processor generating `<Model>_`, `<Model>_Rows`, `<Input>_`, `<SqlQueries>_Impl`, and GraalVM `reflect-config.json` metadata at `javac` time |
| `seroni-views` | JTE 3.2.5 compiled, contextually auto-escaped HTML templates with namespaces, fragments, build-time precompilation (`JteSourceGenerator`), and `JteHelpers` |
| `seroni-ui` | Full Datastar 1.0.5 + JTE server-rendered UI kit (118 precompiled components, `kit.css`, Lucide icon sprite, CodeMirror & Mermaid islands, themes, i18n, `UiViews`, `Patches`, `ViewCsp`, per-tenant `ClientTheme`, and `SeroniDashboard`) |
| `seroni-console` | `serve`, `route:list`, `about`, `key:generate`, `wayfinder:generate`, `openapi:generate`, `docs`, `skills:install`, queue/schedule commands, and 16 `make:*` generators |
| `seroni-logging` | Zero-XML SLF4J 2 backend configured by `LOG_*` (`stderr`, `stdout`, `file`, `daily`, `stack`, `null`, text/JSON, auto `Context` emission) |
| `seroni-testing` | `TestClient`, `AssertableJson`, `TestConsole`, `TestHarness`, response/Inertia/cookie/session assertions, `MutableClock` |
| `examples/hello` | Full Laravel-Go-style example app: `bootstrap`, `models`, `database/migrations`, `http/requests`, `handlers`, `routes` |

## A tour

The example app in `examples/hello` is laid out like a Laravel Go app. Every snippet below is
taken from it.

```java
// bootstrap/App.java — like bootstrap/app.go
return Application.configure(env)
    .withServices(Database.KEY, Database::boot)
    .withServices(Services.KEY, Services::boot)
    .withMiddleware(m -> m
        .alias("token", new RequireToken())
        .group("api", "token"))
    .withRouting(Web::routes)
    .withRouting(Api::routes)
    .withServer(VertxHttpServer.factory());

// models/Post.java — a record; the processor writes Post_ with the column constants
@Model
public record Post(
    long id,
    long userId,
    String title,
    String body,
    @Nullable Instant publishedAt,
    @Nullable Instant lastCommentedAt,
    Instant createdAt,
    Instant updatedAt,
    @BelongsTo @Nullable User user,
    @HasMany @Nullable List<Comment> comments,
    @Count("comments") @Nullable Integer commentsCount) {}

// database/migrations/CreatePostsTable.java — listed in Migrations.ALL
Schema.create("posts", table -> {
  table.id();
  table.foreignId("user_id").constrained().cascadeOnDelete();
  table.string("title").unique();
  table.text("body");
  table.timestamp("published_at").nullable().index();
  table.timestamp("last_commented_at").nullable();
  table.timestamps();
});

// http/requests/StorePost.java — the compiler writes the binder, `authorize()` is mandatory
@Input
public record StorePost(String title, String body, long userId) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(StorePost_.TITLE, required(), max(255), ModelRules.unique(Post.class)),
        field(StorePost_.BODY, required()),
        field(StorePost_.USER_ID, required(), ModelRules.exists(User.class)));
  }
}

// http/requests/UpdatePost.java — `Sometimes<T>`: a field left out skips its rules
@Input
public record UpdatePost(Sometimes<String> title, Sometimes<String> body) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    long id = Current.request().paramLong("post");
    return Rules.of(
        field(UpdatePost_.TITLE, required(), max(255), ModelRules.unique(Post.class).ignore(id)),
        field(UpdatePost_.BODY, required()));
  }
}

// handlers/Posts.java — `GET /api/posts` answers with Laravel's paginator JSON; each post is
// written as Laravel writes a model: `user_id`, `published_at: null`, the loaded `user` and
// `comments_count`, and no `comments` key, since they were not loaded
public static Response index(Request request) {
  return Response.json(Models.query(Post.class)
      .whereNotNull(Post_.PUBLISHED_AT)
      .latest(Post_.PUBLISHED_AT)
      .with("user")
      .withCount("comments")
      .paginate(Page.fromRequest(15)));
}

// handlers/Posts.java — `POST /api/posts`: a 422 in Laravel's shape if the input is invalid
public static Response store(Request request) {
  StorePost form = request.validate(StorePost.class);
  Post post = Models.create(Post.class, Values.of(
      Post_.USER_ID, form.userId(),
      Post_.TITLE, form.title(),
      Post_.BODY, form.body()));
  return Response.json(201, post);
}

// handlers/Posts.java — `PUT /api/posts/{post}`: only the fields sent are written
public static Response update(Request request) {
  Post post = Models.fromRoute(Post.class, "post");
  UpdatePost form = request.validate(UpdatePost.class);
  return Response.json(Models.update(post, Values.ofPresent(
      Post_.TITLE, form.title(),
      Post_.BODY, form.body())));
}

// PostsTest.java — a real SQLite file, migrated per test; the clock is injected
t.api.postJson("/api/posts", Map.of("title", "Hello", "body", "First post", "user_id", 1))
    .assertCreated()
    .assertJsonPath("id", 1)
    .assertJsonPath("user_id", 1)
    .assertJsonPath("title", "Hello")
    .assertJsonPath("published_at", null)
    .assertJsonPath("created_at", "2026-12-11T09:30:00Z")
    .assertJsonMissingPath("user")
    .assertJsonMissingPath("comments_count");

t.post("Taken", null);

t.api.postJson("/api/posts", Map.of("title", "Taken", "body", "b", "user_id", 1))
    .assertUnprocessable()
    .assertInvalid("title", "The title has already been taken.");
```

```sh
./gradlew :examples:hello:run --args="migrate"   # then: serve, route:list, migrate:status
```

## What is built

- **Core:** `.env` and typed config; routing with parameters, constraints, groups, names, URL
  generation, signed/temporary signed URLs (`Urls`, `ValidateSignature`) and per-route
  `withoutMiddleware`; middleware composed once at boot with `webDefaults()` and `replace(...)`;
  services bound through `ScopedValue`; `Tasks.all`, `Tasks.compute`, `Tasks.background`, `Lottery`;
  Laravel's error shapes with `abortIf`/`abortUnless`; request ids.
- **Encryption, hashing, cookies, sessions & CSRF:** `Encrypter` (`AES-256-CBC` + HMAC-SHA256,
  `AES-128-CBC`, `AES-256-GCM`, `AES-128-GCM`, `APP_PREVIOUS_KEYS` rotation, redacted `Encrypted<T>`
  refusing JSON serialization, `key:generate`); pure-Java bcrypt `Hasher` on `Threads.compute` with
  redacted `Password` and `PasswordHash`; RFC 6265 `Cookie` and name-bound `EncryptCookies`;
  `StartSession` with `memory`, `file`, `cookie` (4 KB limit) and `database` stores, dot-notation,
  flash data and lottery GC; `PreventRequestForgery` (`Sec-Fetch-Site`, `_token`, `X-CSRF-TOKEN`,
  `X-XSRF-TOKEN`, `XSRF-TOKEN` cookie, 403 `X-CSRF-Error: token-mismatch`).
- **Authentication, authorization & verification:** `Auth` (`attempt`, `login`, `logout`, `user`,
  `updatePassword`, `redirectIntended`, `currentPasswordRule`), `AuthSession` (with password
  fingerprint invalidation and 400-day remember-me cookie), `AuthVia` stateless request guards,
  `Authenticate`, `RedirectIfAuthenticated`, `RequireVerifiedEmail`, `ModelUserProvider`, typed
  `Ability`/`GuestAbility` policies, `PasswordBroker`, `EmailVerification`, `TestClient.actingAs`.
- **Rate limiting & concurrency limiting:** Token-bucket `RateLimit` (`attempt`, `check`, `hit`,
  `clear`, `remaining`, `concurrency`), `Throttle` middleware (`perSecond/Minute/Hour/Day/per`,
  `.and(...)`, `.bucket(...)`, `.by(...)`, `.global()`, `X-RateLimit-*` & `Retry-After` headers),
  `ConcurrencyLimit` middleware (`max`, `lease`, `waitUpTo`, `bucket`, `by`, `global`, `store`,
  `X-Concurrency-Limit`), `TooManyAttemptsException.on(field, msg)`, memory, discard, database and
  Redis stores (`DatabaseRateLimitStore`, `RedisRateLimitStore`).
- **Cache, atomic locks, distributed semaphores & Redis:** `Cache` (`get`, `has`, `pull`, `many`,
  `put`, `add`, `putMany`, `touch`, `remember`, stale-while-revalidate `flexible` with background
  refresh, per-request `memo`, counters, `prune`), `CacheLock` (owner-checked release/refresh,
  blocking with HTTP 423 `LockTimeoutException`, `restoreLock`), `CacheSemaphore` (counting
  semaphore / concurrency funnel with TTL leases across memory, SQLite/DB `cache_semaphores`, and
  Redis ZSET Lua scripts), `MemoryCacheStore`, `DiscardCacheStore`, `FailoverCacheStore`,
  `DatabaseCacheStore`, and `seroni-redis` (`RedisClient`, `RedisCacheStore`, `RedisCache`).
- **Events & listeners:** `Events` (`dispatch`, `dispatchInBackground`), `EventDispatcher` with
  concrete, interface and wildcard listeners, automatic `AfterCommit` deferral inside database
  transactions (discarded on rollback; `listenAtDispatch` and `AtDispatchEvent` run inside the
  transaction), and per-app `EventFake` (`on`, `only`, `except`).
- **Views & `<head>` metadata:** Server-rendered `Head` metadata (title templates, canonical URLs,
  Open Graph, Twitter cards, JSON-LD), pluggable `ViewEngine`, `Views` (`make`, `of`, `render`,
  `exists`, `share`, `fragment`/`fragmentIf`, `withHtml`, `withErrors`), `Router.view(...)`,
  `ViewHelpers` (`csrfField`, `methodField`, `old`, `error`/`errors`, `route`, `head`, `auth`,
  `session`, `shared`), and `seroni-views` powered by JTE 3.2.5 with contextual auto-escaping,
  namespaces and `vendor/` overrides.
- **Inertia & Vite:** Inertia v3 on the server (`Inertia.render("Posts/Show", "post", post)`,
  `InertiaMiddleware`, `router.inertia(...)`): partial reloads, `lazy`/`always`/`optional`/`defer`
  props, merge and once props, shared props and errors, flash data, asset versioning, error pages
  as components, the server's `<head>` sent to the page, and SSR with fallback to the browser.
  `Vite` reads the build manifest or the dev server's hot file (`${lv.vite(...)}` in JTE); files in
  `public/` are served with `ETag`s and immutable caching for built assets; `router.fallback(...)`
  catches unmatched pages. Tests read the page (`assertInertia("Welcome").assertProp(...)`,
  `reloadOnly`, `loadDeferredProps`). `seroni new` makes a React + TypeScript + Tailwind app and
  `seroni dev` runs Vite beside the server. See [docs/design/inertia-and-vite.md](docs/design/inertia-and-vite.md).
- **HTTP client & processes:** Outbound `Http` client on JDK 27's `HttpClient` + virtual threads
  (`baseUrl`, `{name}` URL params, JSON/form/multipart attachments, `Retry-After`-aware retries,
  hooks, streaming + SSE `SseReader`, `redactUrl`, and per-app `HttpFake`); external `Processes`
  runner (`run`, `shell`, `start`, `waitUntil`, `stop`, total & idle timeouts, virtual-thread
  stdout/stderr pumping, process-tree cleanup, and per-app `ProcessFake`).
- **HTTP:** Vert.x 5 with body limits, graceful shutdown and 503 while draining.
- **Database:** `DB.select/exec/transaction`, savepoints, retry on deadlock, `afterCommit`,
  per-connection prepared-statement cache on SQLite (and driver cache settings for
  PostgreSQL/MySQL/MariaDB); the query builder; the schema builder; forward-only migrations with
  `migrate`, `migrate:fresh` and `migrate:status`.
- **Models:** `@Model` records, compile-time typed column descriptors and predicates
  (`TypedColumn`, `StringColumn`, `TemporalColumn`, `EncryptedColumn`), automatic `Encrypted<T>`
  and `PasswordHash` model columns (transparent encrypt/decrypt, key-rotation re-encrypt, excluded
  from JSON), `Models.query/find/create/update/save/delete/fromRoute`, belongs-to, has-one,
  has-many and belongs-to-many with eager loading in one query per level, `withCount`,
  `attach`/`detach`/`sync`, Laravel-shaped JSON.
- **Pagination:** `paginate` and `simplePaginate` with Laravel's JSON envelope.
- **Validation:** `@Input` records bound by generated code, `@Transform` pre-validation normalizers,
  compile-time checked `@Input(fills = Model.class)` fill structs, lenient `@QueryInput` +
  `@Default` query filters, about 60 rules with Laravel's messages, `authorize()` required by the
  compiler, 422 JSON responses and web redirect-back with flashed errors and sanitized old input.

## House rules

Records for values, each marked `@ValueBased` so it can become a value class later without breaking callers (no `==`, no locking, no identity use); sealed types for outcomes; one top-level type
per file, no nested classes; no reflection or scanning for wiring; code generation only at compile time, as readable source; time from an injected
`InstantSource`; SLF4J API only in libraries, with values as key-value fields, not in the message.
