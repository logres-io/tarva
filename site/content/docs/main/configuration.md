---
title: Configuration
lead: Load environment variables cleanly, read strongly typed config values, organize modules with ServiceProviders, swap services in tests, and manage maintenance mode and health probes.
---

## Environment Files & `Env`

Tarva keeps configuration simple and 12-factor compliant: settings come from a `.env` file during local development overlaid by real OS environment variables in staging and production. **Process environment variables always win over `.env`.**

Never commit `.env` to version control. Commit `.env.example` with placeholder values instead.

```sh
APP_NAME=BillingPortal
APP_ENV=local
APP_DEBUG=true
APP_KEY=base64:...
APP_URL=http://127.0.0.1:8000

HTTP_HOST=127.0.0.1
HTTP_PORT=8000
HTTP_MAX_BODY=2mb
HTTP_WORKERS=1

DATABASE_URL=sqlite:./storage/app.db
```

### Loading `Env`

Both runtimes represent environment state as an immutable `Env` object. In tests, build an in-memory `Env` with `Env.of(...)` so tests never touch the host OS environment or `.env` on disk.

:::tabs
```java Java 27
// Default: loads .env from the working directory under System.getenv()
Env env = Env.load(Path.of("").toAbsolutePath());

// Or call Application.configure() with no arguments to do the same:
ApplicationBuilder builder = Application.configure();

// Isolated environment for tests (never reads .env or System.getenv()):
Env testEnv = Env.of(Map.of(
    "APP_ENV", "testing",
    "APP_DEBUG", "true",
    "APP_KEY", "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "DATABASE_URL", "sqlite::memory:"));
```
```ts TypeScript
import { Application, Env } from "@tarvajs/core";
import { readFileSync } from "node:fs";

// Default: reads process.env (Bun automatically loads .env; on Node use --env-file=.env)
const env = Env.system();

// Parse a .env file string explicitly when needed:
const dotEnv = Env.parseDotEnv(readFileSync(".env", "utf8"));

// Isolated environment for tests:
const testEnv = Env.of({
  APP_ENV: "testing",
  APP_DEBUG: "true",
  APP_KEY: "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
  DATABASE_URL: "sqlite::memory:",
});

const app = Application.configure(testEnv).build();
```
:::

Java's built-in `.env` parser (`DotEnv`) supports `KEY=value`, optional `export ` prefixes, `#` full-line and ` #` inline comments, literal `'single quotes'`, `"double quotes"` with `\n`, `\t`, `\r`, `\"`, `\\`, and `${VAR}` interpolation referencing earlier keys or process environment variables. A quoted value may run over several lines, such as a PEM key. Invalid syntax throws `ConfigException` immediately at startup.

## Typed Configuration (`Config`)

Access configuration through `Config` on `BootContext` (`ctx.config()` / `ctx.config`), `ApplicationBuilder` (`builder.config()` in Java), or `Application` (`app.config()` / `app.config`). Missing required keys or malformed values fail fast at boot with `ConfigException` (Java) or `ConfigError` (TypeScript).

:::tabs
```java Java 27
Config config = ctx.config();

// Dotted keys map automatically to UPPER_SNAKE_CASE env vars:
// "http.max-body" -> HTTP_MAX_BODY
String host = config.string("http.host", "127.0.0.1");
int port = config.integer("http.port", 8000);
boolean debug = config.bool("app.debug", false);
Duration timeout = config.duration("http.idle-timeout", Duration.ofSeconds(60));
long maxBody = config.bytes("http.max-body", 2L * 1024 * 1024);

// Fail fast if missing or blank:
String stripeKey = config.require("stripe.secret"); // reads STRIPE_SECRET

// Raw nullable value and convenience accessors:
String rawUrl = config.raw("app.url");
String appName = config.appName();       // APP_NAME (default "Tarva")
String envName = config.environment();   // APP_ENV  (default "production")
```
```ts TypeScript
const config = ctx.config;

const host = config.string("HTTP_HOST", "127.0.0.1");
const port = config.int("HTTP_PORT", 8000);
const debug = config.bool("APP_DEBUG", false);

// Fail fast if missing or empty:
const stripeKey = config.require("STRIPE_SECRET");
```
:::

### Supported Typed Formats

- **Booleans:** Java `config.bool(...)` accepts `true`, `1`, `yes`, `on` and `false`, `0`, `no`, `off` (case-insensitive). TypeScript `config.bool(...)` accepts `true`, `1`, `yes` and `false`, `0`, `no`.
- **Durations (Java):** `config.duration(...)` parses `250ms`, `30s`, `5m`, `2h`, `1d`, or ISO-8601 strings such as `PT30S`.
- **Byte Sizes (Java):** `config.bytes(...)` parses `512`, `64kb`, `2mb`, `1gb` (powers of 1024).

## Core Environment Variables

| Variable | Java Default | TypeScript Default | Purpose |
|---|---|---|---|
| `APP_NAME` | `Tarva` | `Tarva` | Application display name (`app.name()` / `app.name`) |
| `APP_ENV` | `production` | `local` | Active environment (`local`, `testing`, `staging`, `production`) |
| `APP_DEBUG` | `false` | `APP_ENV !== "production"` | Includes exception details in `500` responses when `true` |
| `APP_KEY` | — (required by crypto/cookies/signing) | — (required by crypto/signing) | Base64-encoded encryption & HMAC key (generated by `key:generate`) |
| `APP_CIPHER` | `AES-256-CBC` | `AES-256-GCM` | Cipher suite used by `Encrypter` / `key:generate` |
| `APP_URL` | `http://localhost` | `http://localhost` | Canonical base URL for signed URLs and `Urls.absolute(...)` |
| `APP_PUBLIC_DIR` | `public` | `public` | Directory served by `PublicFiles` / `publicFiles` and `Vite` manifests |
| `HTTP_HOST` | `127.0.0.1` | `127.0.0.1` | Server bind address |
| `HTTP_PORT` | `8000` | `8000` | Server listen port |
| `HTTP_MAX_BODY` | `2mb` | — (use `maxBodyBytes` middleware) | Maximum incoming request payload size in Vert.x |
| `HTTP_IDLE_TIMEOUT` | `60s` | — | Vert.x idle socket timeout |
| `HTTP_SHUTDOWN_GRACE` | `10s` | `5000ms` (`shutdownTimeoutMs`) | Time allowed for in-flight requests to drain on shutdown |
| `HTTP_EVENT_LOOPS` | `min(max(1, cores), 4)` | — | Number of Vert.x Netty event loops |
| `IO_TRANSPORT` | `nio` | — | Netty transport: `nio`, `epoll`, or `io_uring` (Linux) |
| `HTTP_WORKERS` | — | `1` (`1`, `N`, or `"auto"`) | Multi-process TypeScript HTTP worker count |
| `THREADS_CPU` | CPU cores | — | Java CPU-bound thread pool size |
| `CPU_POOL_SIZE` | — | `auto` | TypeScript worker-thread CPU offload pool size |
| `LOG_REQUESTS` | `false` | `APP_ENV !== "testing"` | Enables structured per-request access logs |

### Generating `APP_KEY`

Both Java (`tarva-console`) and TypeScript (`@tarvajs/console`) include a built-in `key:generate` console command matching Laravel:

```sh
./tarva key:generate          # writes APP_KEY=... into .env if empty
./tarva key:generate --show   # prints a generated key without editing .env
./tarva key:generate --force  # overwrites an existing APP_KEY in .env
```

:::warning Keep `APP_DEBUG=false` in Production
When `APP_DEBUG=true`, uncaught `500` errors expose exception class names, messages, and stack traces. Always set `APP_ENV=production` and `APP_DEBUG=false` in production deployments.
:::

## Service Keys & `BootContext`

Instead of a reflection-based DI container, Tarva binds shared singletons (database pools, HTTP clients, domain services) using strongly typed `ServiceKey<T>` handles:

:::tabs
```java Java 27
public record BillingServices(StripeClient stripe, Ledger ledger) {
    public static final ServiceKey<BillingServices> KEY = ServiceKey.create("billing");

    public static BillingServices boot(BootContext ctx) {
        Database db = ctx.service(Database.KEY); // read earlier registered services
        StripeClient stripe = new StripeClient(ctx.config().require("stripe.secret"));
        ctx.onClose(stripe::close);              // runs in reverse order on app.close()
        return new BillingServices(stripe, new Ledger(db));
    }

    public static BillingServices from() {
        return KEY.get();
    }
}
```
```ts TypeScript
import { ServiceKey, type BootContext } from "@tarvajs/core";
import { DB_KEY } from "@tarvajs/database";

export interface BillingServices {
  readonly stripe: StripeClient;
  readonly ledger: Ledger;
}

export const BILLING_KEY = ServiceKey.create<BillingServices>("billing");

export function bootBilling(ctx: BootContext): BillingServices {
  const db = ctx.service(DB_KEY).connection();
  const stripe = new StripeClient(ctx.config.require("STRIPE_SECRET"));
  ctx.onClose(() => stripe.close());
  return { stripe, ledger: new Ledger(db) };
}
```
:::

Register services in dependency order with `.withServices(key, factory)`. Inside any request handler, middleware, job, or `app.run(...)` / `app.call(...)` block, call `KEY.get()` (or `Current.service(KEY)` in TypeScript) to retrieve the bound instance.

## Modular `ServiceProvider`s

When an application grows or you package a reusable subsystem (billing, notifications, audit logging), group its service registrations, middleware, routes, and boot-time listeners into a `ServiceProvider`:

:::tabs
```java Java 27
import dev.tarva.foundation.Application;
import dev.tarva.foundation.ApplicationBuilder;
import dev.tarva.provider.ServiceProvider;

public final class BillingServiceProvider implements ServiceProvider {

    @Override
    public void register(ApplicationBuilder builder) {
        builder
            .withServices(BillingServices.KEY, BillingServices::boot)
            .withMiddleware(m -> m.alias("billing.active", new RequireActiveSubscription()))
            .withRouting(BillingRoutes::routes);
    }

    @Override
    public void boot(Application app) {
        // Runs inside app.run(...) after every service has booted
        Events.listen(OrderPaid.class, event -> BillingServices.from().ledger().record(event));
    }
}

// Wire into Application.configure(env):
Application app = Application.configure(env)
    .withProviders(new BillingServiceProvider(), new AuditServiceProvider())
    .build();
```
```ts TypeScript
import { Application, type ApplicationBuilder, type ServiceProvider } from "@tarvajs/core";

export class BillingServiceProvider implements ServiceProvider {
  register(builder: ApplicationBuilder): void {
    builder
      .withServices(BILLING_KEY, bootBilling)
      .withMiddleware((m) => m.alias("billing.active", requireActiveSubscription()))
      .withRouting(registerBillingRoutes);
  }

  boot(app: Application): void {
    // Runs inside app.call(...) after every service has booted
    app.logger.info("Billing provider booted");
  }
}

const app = Application.configure(env)
  .withProvider(new BillingServiceProvider())
  .build();
```
:::

## Swapping Services in Tests (`Application.swap`)

Replace any `ServiceKey` binding temporarily during a test without rebuilding the entire `Application`. Both runtimes restore the previous binding automatically when you close/invoke the returned handle:

:::tabs
```java Java 27
try (ServiceSwap ignored = app.swap(BillingServices.KEY, fakeBilling)) {
    client.postJson("/api/checkout", payload).assertOk();
}
// Original BillingServices binding is restored here.
```
```ts TypeScript
const restore = app.swap(BILLING_KEY, fakeBilling);
try {
  (await client.postJson("/api/checkout", payload)).assertOk();
} finally {
  restore();
}
```
:::

## Maintenance Mode

`MaintenanceMode` (Java) and `MaintenanceMode` / `maintenanceMode(...)` / `fileMaintenanceMode(...)` (TypeScript) let you put a running application into maintenance mode, returning HTTP `503 Service Unavailable` (or a custom status/redirect) with an optional `Retry-After` header while exempting health probes and allowing staff through via a secret bypass URL.

Both stacks support **shared persistence** for CLI (`down` / `up`) and multi-replica coordination:
- **Java 27:** Back `MaintenanceMode` with any `MaintenanceStore` (`MemoryMaintenanceStore`, `FileMaintenanceStore` via `MaintenanceMode.fromFile(path)`, or `CacheMaintenanceStore` via `MaintenanceMode.fromCache(cache)`), storing a `MaintenanceState.Payload`.
- **TypeScript:** Use an in-memory `MaintenanceMode`, a dynamic `maintenanceMode({ active })` predicate, or `fileMaintenanceMode(path)` from `@tarvajs/console` synchronized with `down` / `up` CLI commands.

Register it as global middleware so it intercepts traffic before route dispatch:

:::tabs
```java Java 27
import dev.tarva.http.MaintenanceMode;
import dev.tarva.http.MaintenanceState;
import java.nio.file.Path;

// Shared file store (synced with `./tarva down` and `./tarva up`):
MaintenanceMode maintenance = MaintenanceMode.fromFile(Path.of("storage/framework/down.json"));
// Or cache-backed across replicas (e.g. Redis / Database cache):
// MaintenanceMode maintenance = MaintenanceMode.fromCache(cacheStore);

Application app = Application.configure(env)
    .withMiddleware(m -> m.prepend(maintenance))
    .withRouting(r -> r.get("/up", HealthCheck.create()))
    .build();

// Put the app down programmatically (or via `./tarva down --retry=60 --secret=ops-secret-token --except=/up`):
maintenance.down(60, "ops-secret-token", "/up");

// Bring the app back online (or via `./tarva up`):
maintenance.up();
```
```ts TypeScript
import { fileMaintenanceMode } from "@tarvajs/console";
import { Application, MaintenanceMode, healthCheck, maintenanceMode } from "@tarvajs/core";

// Option 1: Shared file store (synced with `down` and `up` CLI commands):
const fileMaint = fileMaintenanceMode("storage/framework/down.json");

// Option 2: Mutable in-memory controller
const maintenance = new MaintenanceMode({
  except: ["/up", "/health/*"],
  signingKey: env.get("APP_KEY"), // signs bypass cookie with HMAC-SHA256 + expiry
});

const app = Application.configure(env)
  .withMiddleware((m) => m.prepend(fileMaint))
  .withRouting((r) => r.get("/up", healthCheck()))
  .build();

maintenance.down({
  retryAfterSeconds: 60,
  secret: "ops-secret-token",
  redirectTo: "/dashboard",
});

// Later:
maintenance.up();
```
:::

Toggle maintenance mode from the CLI in both Java and TypeScript:

```sh
./tarva down --retry=60 --secret=ops-secret-token --except=/up --status=503
./tarva up
```

When a request hits `/<secret>`, Tarva sets the `tarva_maintenance_bypass` cookie (12-hour TTL by default) and redirects (`302`) to `/` (or `--redirect` / `redirectTo`). Bypass cookies are verified in constant time.

## Health Checks (`/up`)

Expose a zero-cache health endpoint with `HealthCheck` (Java) or `healthCheck(...)` (TypeScript) for load balancers and Kubernetes readiness probes. Every registered probe runs on request; if all succeed, Tarva responds `200 OK` with `Cache-Control: no-store`. If any probe throws, Tarva responds `503 Service Unavailable` and reports each check's status (`"ok"` or `"failed"`).

:::tabs
```java Java 27
router.get("/up", HealthCheck.create()
    .probe("database", () -> DB.selectOne(Long.class, "select 1"))
    .probe("cache", () -> Cache.put("health:ping", "1", Duration.ofSeconds(10))));
```
```ts TypeScript
import { healthCheck } from "@tarvajs/core";
import { DB } from "@tarvajs/database";

router.get(
  "/up",
  healthCheck({
    database: async () => {
      await DB.query("SELECT 1");
    },
    cache: async () => {
      await cache.put("health:ping", "1", 10);
    },
  }),
);
```
:::

Example healthy (`200`) and degraded (`503`) JSON payloads:

```json
{
  "status": "ok",
  "checks": {
    "database": "ok",
    "cache": "ok"
  }
}
```

```json
{
  "status": "degraded",
  "checks": {
    "database": "ok",
    "cache": "failed"
  }
}
```
