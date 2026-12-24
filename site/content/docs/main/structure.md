---
title: Directory Structure
lead: Predictable, convention-first project layouts and modular package architecture for both Java 27 and TypeScript Tarva applications.
---

## Philosophy

Tarva borrows Laravel's clear separation of HTTP, domain, and bootstrap concerns while keeping wiring 100% explicit — no classpath scanning, no magic auto-discovery, and no hidden dependency injection containers. Whether you scaffold a Java 27 service or a TypeScript app with `tarva new`, every file has a single obvious home.

## Java 27 Application Layout

Scaffolding a Java project with `tarva new myapp` produces a standard Gradle project using `io.logres.tarva:tarva-bom` and Java 27:

```text
myapp/
├── build.gradle.kts                 # Dependencies via io.logres.tarva:tarva-bom + tarva-processor
├── settings.gradle.kts
├── .env / .env.example              # Local secrets (gitignored) and committed template
├── tarva                            # POSIX shim invoking the tarva CLI
├── public/                          # Static files served directly & Vite build output
├── database/                        # Local SQLite databases (gitignored)
├── src/
│   ├── main/
│   │   ├── java/app/
│   │   │   ├── Main.java            # Entry point: boots App and delegates to Console
│   │   │   ├── package-info.java    # @NullMarked JSpecify null-safety boundary
│   │   │   ├── bootstrap/
│   │   │   │   └── App.java         # Application.configure(env) + create(env)
│   │   │   ├── providers/           # Modular ServiceProvider implementations
│   │   │   ├── routes/
│   │   │   │   ├── Web.java         # Browser / Inertia / Datastar routes
│   │   │   │   └── Api.java         # JSON API routes
│   │   │   ├── handlers/            # Route handlers (Posts, Comments, Auth, Home)
│   │   │   ├── http/
│   │   │   │   └── requests/        # @Input FormRequest records with authorize()
│   │   │   ├── middleware/          # Custom HTTP Middleware implementations
│   │   │   ├── models/              # Immutable @Model records + generated metamodels
│   │   │   ├── database/
│   │   │   │   ├── migrations/      # Forward-only migrations + Migrations.ALL registry
│   │   │   │   └── seeders/         # Database seeders
│   │   │   └── services/            # App services record + ServiceKey<Services>
│   │   └── resources/
│   │       ├── views/               # JTE / HTML view templates (optional with Inertia)
│   │       └── lang/                # Localization translation files
│   └── test/
│       └── java/app/                # JUnit integration tests using TestClient
└── build/                           # Gradle output & annotation-processor generated sources
```

### Key Java Directories & Files

- **`Main.java`**: Loads `Env.load(Path.of("").toAbsolutePath())`, builds `Application` via `App.create(env)`, attaches database and custom commands to `Console.of(app)`, and runs CLI arguments (`serve`, `migrate`, `route:list`, `make:*`, etc.). For non-`serve` commands, it closes the `Application` before exiting.
- **`bootstrap/App.java`**: Exposes two static methods by convention — `configure(Env)` returning `ApplicationBuilder` (so tests can swap clocks, services, or middleware before building) and `create(Env)` calling `configure(env).build()`.
- **`providers/`**: Holds `ServiceProvider` classes (`register(ApplicationBuilder)` and `boot(Application)`) for organizing larger apps or reusable internal modules into cohesive units.
- **`routes/`**: Splits route declarations cleanly into `Web.java` and `Api.java`, each exposing a `public static void routes(Router router)` method passed to `.withRouting(Web::routes)`.
- **`handlers/`**: Plain classes or static handler methods (`Response index(Request req)`). Because services are read via `ServiceKey` (`ScopedValue`), handlers do not require constructor-injection boilerplate.
- **`http/requests/`**: `@Input`-annotated Java records implementing `FormRequest` with mandatory `authorize()` and typed `rules()`. The `tarva-processor` annotation processor generates matching `<Name>_` field metamodels (for example, `StorePost_.TITLE`) at compile time.
- **`models/`**: Immutable `@Model` Java records representing database rows, paired with compile-time generated `<Model>_` column metamodels from `tarva-processor`.
- **`database/migrations/`**: Explicit forward-only `Migration` classes collected in `Migrations.ALL`.
- **`services/`**: Typically contains a `Services` record with `public static final ServiceKey<Services> KEY = ServiceKey.create("services")` and a `boot(BootContext ctx)` factory.
- **`public/`**: Static assets served automatically on `GET`/`HEAD` by `PublicFiles` (`APP_PUBLIC_DIR`, defaulting to `public`), including compiled Vite manifests and bundles.
- **`build/generated/sources/annotationProcessor/`**: Compile-time generated `@Model`, `@Input`, and `@Queries` classes emitted by `tarva-processor`. Never edit these files manually.

### Java Framework Modules

Tarva Java is split into focused Gradle artifacts aligned by `io.logres.tarva:tarva-bom`:

| Module | Responsibility |
|---|---|
| `tarva-bom` | Bill of Materials aligning versions across all Tarva modules |
| `tarva-core` | `Application`, `Env`, `Config`, `Router`, `Middleware`, `Request`, `Response`, `Validation`, `Session`, `Auth`, `Passport`, `OIDC`, `Http` client, `Cache`, `Queue`, `Events`, `Mail`, `Storage`, `Inertia`, `Datastar`, `Telemetry`, `Workflows` |
| `tarva-http-vertx` | Vert.x 5 Netty HTTP + Reverb WebSocket server (`VertxHttpServer`) |
| `tarva-database` | Query builder, `@Model` runtime, migrations, optimistic locking, SQLite/PostgreSQL JDBC drivers |
| `tarva-database-vertx` | Optional non-blocking Vert.x reactive PostgreSQL SQL backend |
| `tarva-processor` | Zero-reflection annotation processor generating `@Model`, `@Input`, and `@Queries` code at compile time |
| `tarva-views` | JTE template engine adapter for `ViewEngine` |
| `tarva-ui` | Built-in developer dashboard (`/_tarva`), UI kit components, and bundled static assets |
| `tarva-redis` | Redis client powering Redis cache, sessions, rate limiting, and queues |
| `tarva-logging` | Structured JSON/text SLF4J logging with `Context` propagation |
| `tarva-console` | Picocli CLI (`serve`, `route:list`, `key:generate`, `make:*`, `wayfinder:generate`, `openapi:generate`, `queue:work`, `schedule:work`) |
| `tarva-testing` | `TestClient`, `TestResponse`, `AssertableJson`, `TestCookieJar`, `TestHarness`, `MutableClock` |

## TypeScript Application Layout

Scaffolding a TypeScript project with `tarva new myapp --ts` creates a strict ESM project that runs identically on Node.js 22+ and Bun (including Bun AOT single-file executables):

```text
myapp/
├── package.json                     # ESM ("type": "module"), scripts, @tarvajs/* deps
├── tsconfig.json                    # strict: true, NodeNext ESM
├── .env / .env.example              # Local environment variables & committed template
├── .gitignore                       # Ignores node_modules/, dist/, storage/*.db, .env
├── storage/                         # Local SQLite databases & file storage (gitignored)
├── .agents/skills/tarva/SKILL.md    # Guide for coding agents (tarva skills:install updates it)
├── src/
│   ├── app.ts                       # createApp(env) factory: services, middleware, routes, jobs
│   ├── main.ts                      # async function main() entry point (Bun AOT safe)
│   ├── console.ts                   # Runs tarva migrate, queue:work, ...: seeders, schedule, commands
│   ├── database/
│   │   ├── migrations.ts            # The list of migrations, in order
│   │   ├── migrations/              # One file for each migration
│   │   ├── factories/ seeders/      # Made by make:factory and make:seeder
│   ├── models/ requests/ handlers/  # Made by make:model, make:input and make:handler
│   └── policies/ jobs/ mail/ ...    # and so on for the other generators
├── test/
│   ├── support.ts                   # testApp(): the app with a migrated database in memory
│   └── app.test.ts                  # Runs identically on `bun test` and `node --test`
└── dist/                            # Compiled JS (tsc) or Bun AOT binary output
```

### Key TypeScript Files

- **`src/app.ts`**: Exports `async createApp(env: Env = Env.system())`, which opens the database in `DATABASE_URL` and builds the `Application`. Keeping this in a factory lets `src/main.ts`, `src/console.ts` and `test/*.test.ts` start isolated instances with their own `Env.of(...)` values.
- **`src/main.ts`**: Calls `createApp()`, binds the HTTP server via `await app.serve({ host, port })`, and wires `SIGINT` / `SIGTERM` handlers to `running.close()` and `app.close()`.
- **`test/`**: Uses `node:test`, `node:assert/strict`, and `@tarvajs/testing`'s `TestClient` so the exact same test suite runs under both `node --test` and `bun test`.

The app's own files are imported with their real extension, `./app.ts`. Node.js runs TypeScript directly and does not look for `app.ts` when it is asked for `app.js`; `tsc` writes `.js` into the compiled output (`rewriteRelativeImportExtensions`).

:::note Why `async function main()` in TypeScript?
Bun's `--compile --bytecode` AOT compiler optimizes CommonJS bytecode snapshots and rejects top-level `await`. Wrapping startup in `async function main()` and invoking `void main();` keeps `src/main.ts` compatible across Node.js, Bun, and Bun AOT compilation without changes.
:::

### TypeScript Workspace Packages

Tarva TypeScript ships as focused `@tarvajs/*` packages:

| Package | Responsibility |
|---|---|
| `@tarvajs/core` | `Application`, `Env`, `Config`, `ServiceKey`, `Current`, `Context`, `Router`, `MiddlewareRegistry`, `TarvaRequest`, `TarvaResponse`, `Cookie`, `Redirect`, `Http` outbound client, `Datastar`, `CpuPool`, `Logger`, production middleware (`handleCors`, `trustProxies`, `trustHosts`, `securityHeaders`, `maintenanceMode`, `healthCheck`, `ByteRanges`) |
| `@tarvajs/runtime` | Runtime detection (`runtimeInfo()`) and `defaultServer()` factory selecting Node.js or Bun adapters automatically |
| `@tarvajs/runtime-node` | `uWebSockets.js` server, `node:http` fallback, cluster worker coordinator, and Node SQL drivers |
| `@tarvajs/runtime-bun` | `Bun.serve()` adapter (with multi-worker `reusePort`) and native Bun SQL drivers |
| `@tarvajs/database` | `Database`, `QueryBuilder`, `defineModel`, `defineQueries`, `Schema`, migrations, seeders, optimistic locking |
| `@tarvajs/security` | `Session`, `startSession`, `preventRequestForgery`, `Auth`, `authenticate`, `redirectIfAuthenticated`, `requireTwoFactor`, `Passport`, `passportGuard`, `requireScopes`, `Oidc`, `Totp`, `Crypto`, post-quantum crypto, `Validation`, `defineFormRequest`, `verifyWebhookSignature` |
| `@tarvajs/async` | `Cache`, `EventDispatcher`, `Queue`, `SqsQueue`, `Redis`, `Scheduler`, `Storage`, `S3Disk`, `Mail`, `Workflows`, `Tracer`, `OpenApiGenerator`, `WayfinderGenerator` |
| `@tarvajs/ui` | `Kit` server-rendered UI components, `html` tagged template escaping, `Inertia`, `inertiaMiddleware`, `TarvaDashboard`, `UiAssets`, `i18n` (`setLocale`) |
| `@tarvajs/testing` | `TestClient`, `TestResponse`, `AssertableJson`, database assertion helpers |

## Generating Files with the CLI

Laravel-style generators place files where they belong, in Java and TypeScript projects alike. In a Java project:

```sh
./tarva make:handler PostHandler
./tarva make:input StorePost
./tarva make:middleware RequireTenant
./tarva make:model Post
./tarva make:migration create_posts_table
./tarva make:provider BillingServiceProvider
./tarva make:policy PostPolicy
./tarva make:job SendInvoice
./tarva make:test PostTest
```

## Next Steps

- Learn how environment variables, `ServiceProvider`s, and `Config` work in [Configuration](../configuration/).
- Trace boot and request execution in [Request Lifecycle](../lifecycle/).
- Register your first routes in [Routing](../routing/).
