---
title: Starter Kits
lead: Scaffold full-stack Java 27 or TypeScript applications in seconds with tarva new — choosing between zero-Node Datastar 1.0.5 hypermedia, Inertia v3 (React, Vue 3, or Svelte 5), or dual-runtime Bun/Node TypeScript.
---

## Scaffolding with `tarva new`

The unified native Go CLI (`tarva`) scaffolds complete, runnable, and tested projects with pre-generated 256-bit `APP_KEY`s, `.env` / `.env.example` files, migrations, health endpoints, and test suites:

```sh
tarva new <project-name> [options]
```

| Flag | Default | Description |
|---|---|---|
| `--frontend=<stack>` | `react` | Java starter stack: `react`, `vue`, `svelte`, or `datastar` |
| `--datastar` | `false` | Shorthand for `--frontend=datastar` (zero-Node Datastar 1.0.5 + `tarva-ui`) |
| `--vue` / `--svelte` | `false` | Shorthand for `--frontend=vue` or `--frontend=svelte` |
| `--auth` | `false` | Adds session authentication, `LoginRequest`/`RegisterRequest`, `AuthHandlers`, and starter auth pages to Inertia starters |
| `--database=<driver>` | `sqlite` | Configures `sqlite` or `postgres` driver and `DATABASE_URL` |
| `--package=<pkg>` | `app` | Base Java package (e.g. `com.acme.billing`) |
| `--ts` | `false` | Scaffolds a Tarva TypeScript project instead of Java 27 |
| `--runtime=<rt>` | `bun` | TypeScript target runtime when `--ts` is set: `bun` or `node` |
| `--blood` | `false` | Scaffolds an experimental [Tarva Blood](../blood/) project (in the CLI's next release) |
| `--tarva-dir=<path>` | — | Links a local Tarva monorepo (`includeBuild` for Gradle / `file:` overrides for TS) |
| `--force` | `false` | Allows scaffolding into a non-empty target directory |

## Datastar 1.0.5 + Tarva UI Kit (Zero-Node Java 27)

For maximum build simplicity and zero frontend toolchain (`no package.json`, `no node_modules`, no Vite build step), scaffold a Datastar starter:

```sh
tarva new portal --datastar
cd portal
tarva dev
```

What you get:
- `io.logres.tarva:tarva-ui` added to `build.gradle.kts` with all 118 precompiled JTE components (`Kit.*`), `UiAssets`, `UiViews`, `kit.css`, `datastar.js` 1.0.5, and `lucide-sprite.svg`
- `Web.java` mounting `UiViews.builder(UiAssets.bundled())` and `/` + `POST /ping`
- `Home.java` demonstrating full-page rendering and live Datastar SSE DOM patching (`views.stream(...)`)
- `Api.java` with `GET /api/health`
- `AppTest.java` verifying initial HTML rendering, `Datastar-Request: true` SSE responses, and `/tarva-ui/*` asset serving

:::tip Building an API-Only Service
Every Java starter includes a stateless `/api` group in `routes/Api.java` alongside the web routes. If you are building a pure JSON API with no frontend bundler, scaffold with `tarva new my-api --datastar`, remove `Web.routes` and `tarva-ui` from `build.gradle.kts`, and keep `Api.routes` on Vert.x 5.
:::

## Inertia v3 Starters (React, Vue 3, Svelte 5)

If you want a rich single-page application component model powered by server-side routes, controllers, and typed props—using the stock `@inertiajs/*`, `@inertiajs/vite`, `laravel-vite-plugin`, Tailwind CSS v4, and Vite+ (`vp`) packages—choose React (default), Vue 3, or Svelte 5:

```sh
# React 19 + Inertia v3 + Tailwind CSS v4 (default)
tarva new shop
tarva new shop --auth --database=postgres

# Vue 3.5 + Inertia v3 + Tailwind CSS v4
tarva new shop --vue --auth

# Svelte 5 + Inertia v3 + Tailwind CSS v4
tarva new shop --svelte --auth
```

Install frontend packages and start both servers in one command:

```sh
cd shop
npm install
tarva dev
```

### What `--auth` Adds

Passing `--auth` on any Inertia starter (`react`, `vue`, or `svelte`) wires complete session authentication out of the box:
- `bootstrap/App.java` binds `Hasher.KEY`, registers `auth.session` (`AuthSession.of(ModelUserProvider.of(User.class))`), `auth` (`Authenticate.INSTANCE`), and `guest` (`RedirectIfAuthenticated.INSTANCE`), and shares `auth.user` via `InertiaMiddleware`
- `http/requests/LoginRequest.java` and `RegisterRequest.java` typed `@Input` validation records
- `handlers/AuthHandlers.java` handling registration, sign-in, password reset, and sign-out
- Frontend pages in `resources/js/pages/`: `auth/Login`, `auth/Register`, `auth/ForgotPassword`, `auth/ResetPassword`, and `Dashboard` (`.tsx`, `.vue`, or `.svelte`)
- Updated `AppTest.java` covering auth flows and protected routes

### Frontend npm Scripts

All three Inertia starters include ready-to-run Vite+ scripts in `package.json`:

| Script | Command | Purpose |
|---|---|---|
| `npm run dev` | `vp dev` | Starts Vite+ HMR dev server (auto-launched by `tarva dev`) |
| `npm run build` | `vp build` | Builds production client bundle + manifest to `public/build/` |
| `npm run build:ssr` | `vp build && vp build --ssr` | Builds client bundle and SSR server bundle (`bootstrap/ssr/app.js`) |
| `npm run ssr` | `node bootstrap/ssr/app.js` | Starts the Inertia SSR Node renderer (default port `13714`) |
| `npm run types:check` | `tsc` / `vue-tsc` / `svelte-check` | Type-checks frontend components |

## TypeScript Starters (`--ts`)

Scaffold a Tarva TypeScript project targeting either **Bun** (`Bun.serve` + `bun:sqlite` / `Bun.SQL` + Bun AOT compilation) or **Node.js** (`uWebSockets.js` with `node:http` fallback + `node:sqlite` / `postgres.js`):

```sh
# Bun runtime (default)
tarva new pulse --ts --runtime=bun
cd pulse && bun install && tarva dev

# Node.js runtime
tarva new pulse --ts --runtime=node
cd pulse && pnpm install && tarva dev
```

Both TypeScript starters include `@tarvajs/core`, `@tarvajs/async`, `@tarvajs/database`, `@tarvajs/runtime`, `@tarvajs/security`, `@tarvajs/ui`, and `@tarvajs/testing`, pre-wired with:
- `Tracer` W3C `traceparent` middleware
- `TarvaDashboard` mounted at `/_tarva`
- `UiAssets.mount(r)` + `Kit.appShell` home page with a live Datastar SSE endpoint (`GET /ping-sse`)
- `GET /up` health check endpoint
- `test/app.test.ts` testing HTML rendering, `/up`, `/_tarva`, and Datastar SSE with `TestClient`

## Project Directory Layout

:::tabs
```text Java 27
myapp/
├── build.gradle.kts            # Java 27 toolchain, Tarva BOM, Vert.x 5, SerialGC defaults
├── settings.gradle.kts
├── mise.toml                   # java = "temurin-27"
├── .env / .env.example         # APP_KEY, HTTP_HOST/PORT, DATABASE_URL
├── tarva / artisan             # POSIX CLI shims
├── public/                     # Static files (robots.txt, Vite build/ output)
├── resources/                  # (Inertia starters) views/app.jte, css/app.css, js/pages/*
├── src/main/java/<pkg>/
│   ├── Main.java               # Console & HTTP entrypoint
│   ├── bootstrap/App.java      # Service bindings, middleware, routing, Vert.x server
│   ├── routes/Web.java         # Browser routes ("web" group)
│   ├── routes/Api.java         # Stateless API routes (/api)
│   ├── handlers/Home.java      # Route handlers
│   ├── models/User.java        # @Model record
│   ├── services/Services.java  # Custom ServiceKey bindings
│   └── database/migrations/    # CreateUsersTable.java & Migrations.java
└── src/test/java/<pkg>/AppTest.java
```
```text TypeScript
myapp/
├── package.json                # "tarva": { "runtime": "bun" | "node" }, scripts & deps
├── tsconfig.json               # ES2024 / NodeNext / strict
├── .env / .env.example         # APP_KEY, HTTP_HOST/PORT, DATABASE_URL
├── src/
│   ├── app.ts                  # createApp(env): Application, Tracer, TarvaDashboard, routes
│   └── main.ts                 # HTTP server startup + SIGINT/SIGTERM graceful shutdown
└── test/
    └── app.test.ts             # TestClient integration tests
```
:::

## Running Dev Servers, Tests & Production Builds

`tarva` detects Java (`build.gradle.kts`) vs TypeScript (`package.json`) projects automatically:

```sh
# Watch & auto-restart development server
tarva dev                             # Java: watches src/main, .env, build.gradle.kts + auto-starts Vite
                                      # TS: runs `bun --watch src/main.ts` or `node --watch src/main.ts`
tarva dev --host=0.0.0.0 --port=3000  # Override bind host/port
tarva dev --with-queue --with-schedule # Java: also run queue:work & schedule:work alongside web

# Run tests
tarva test                            # Java: JUnit 6; TS: `bun test` or `node --test test/*.test.ts`
tarva test AppTest                    # Filter Java tests by class/method pattern

# Production packaging
tarva build --bundle --aot            # Java: runs `npm run build` (if present) + jlink + JDK 27 AOT cache
tarva build --native --pgo            # Java: GraalVM native image with 2-pass PGO
tarva build --target=bun-aot          # TS: standalone compiled Bun bytecode executable in dist/
tarva build --target=node             # TS: compiles via tsc to dist/
```

During `tarva dev` on Java Inertia projects, Vite runs in its own managed process group so it stays hot while Java sources recompile and restart, and `public/hot` is automatically removed when you exit `tarva dev`.
