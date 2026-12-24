---
title: Request Lifecycle
lead: Trace every stage of a Tarva application from boot and service wiring through socket accept, scoped middleware pipelines, response finalization, terminable hooks, and graceful shutdown.
---

## Overview

Understanding how Tarva boots an `Application` and processes each HTTP request makes debugging middleware order, service wiring, exception rendering, and shutdown behavior predictable across both Java 27 and TypeScript.

Unlike reflection-heavy frameworks that scan the classpath or build a dynamic container per request, Tarva compiles its service bindings, middleware stacks, and route table **once at boot**. Every incoming request then runs against immutable, precompiled structures inside an isolated per-request scope (`ScopedValue` on a virtual thread in Java 27; `AsyncLocalStorage` in TypeScript).

## Boot Sequence

An application starts from `Application.configure(env)` and finishes when `.build()` returns an immutable `Application`:

1. **Environment & Config Loading:** `Env` merges `.env` with the process environment (OS variables take precedence), and wraps it in a typed `Config`.
2. **ServiceProvider `register(...)`:** Modular `ServiceProvider` instances register services, middleware, routes, and exception hooks onto `ApplicationBuilder`. In Java, `withProvider(p)` invokes `p.register(builder)` immediately; in TypeScript, `build()` runs each registered provider's `register(builder)` in order before constructing services.
3. **Service Factories & Built-In Services:** Every `withServices(key, factory)` callback executes once in registration order with a `BootContext` (`config`, `clock`, previously registered services, and `onClose(...)` cleanup hooks). Tarva automatically boots built-in framework services that you did not explicitly override (such as `HttpClientService` in both runtimes, plus `RateLimiter`, `CacheManager`, `EventDispatcher`, `QueueManager`, `Schedule`, `MailManager`, `NotificationManager`, `StorageManager`, `Vite`, `BroadcastManager`, `FeatureManager`, `OAuthManager`, `Tracer`, `Translator`, and `WorkflowEngine` in Java).
4. **Middleware Resolution & Route Compilation:** `router.compile(...)` resolves all middleware aliases, groups, parameterized middleware strings (such as `throttle:60,1`), exclusions, and middleware priority ordering into a precompiled `RouteTable`. Unknown aliases, duplicate routes, or duplicate route names fail fast at boot rather than in production.
5. **Global Pipeline Composition:** Global middleware wraps the application's internal `dispatch` handler into a single pre-composed pipeline.
6. **ServiceProvider `boot(app)`:** Once `Application` is constructed, every provider's `boot(app)` hook runs inside `app.run(...)` (Java) or `app.call(...)` (TypeScript) with all bound services available in scope.

:::tabs
```java Java 27
Application app = Application.configure(Env.load(Path.of("").toAbsolutePath()))
    .withProvider(new BillingServiceProvider())
    .withServices(Database.KEY, Database::boot)
    .withServices(Services.KEY, Services::boot)
    .withMiddleware(m -> m
        .append(SecurityHeaders.defaults())
        .webDefaults()
        .alias("auth", new Authenticate()))
    .withRouting(Web::routes)
    .withRouting(Api::routes)
    .withExceptions(e -> e.dontReport(ValidationException.class))
    .withServer(VertxHttpServer.factory())
    .build();
```
```ts TypeScript
import { Application, Env, securityHeaders } from "@tarvajs/core";
import { DB_KEY, DatabaseManager } from "@tarvajs/database";
import { defaultServer, openDatabase } from "@tarvajs/runtime";
import { authenticate } from "@tarvajs/security";

const db = await openDatabase(process.env.DATABASE_URL!);

const app = Application.configure(Env.system())
  .withProvider(new BillingServiceProvider())
  .withServices(DB_KEY, (ctx) => {
    ctx.onClose(() => db.close());
    return new DatabaseManager(db);
  })
  .withServices(BILLING_KEY, bootBilling)
  .withMiddleware((m) => {
    m.append(securityHeaders());
    m.alias("auth", authenticate());
  })
  .withRouting(registerWebRoutes)
  .withRouting(registerApiRoutes)
  .withExceptions((e) => {
    e.dontReport(ValidationException);
  })
  .withServer(defaultServer())
  .build();
```
:::

## Incoming Request Pipeline

When a client connects and sends an HTTP request, both runtimes execute the same deterministic sequence:

### 1. Socket Accept & Framing

- **Java 27 (`tarva-http-vertx`):** Vert.x 5 Netty event loops (`HTTP_EVENT_LOOPS`, defaulting to `min(max(1, cores), 4)`) accept sockets, parse HTTP headers (up to `32 KB`), enforce `HTTP_MAX_BODY` (default `2 MB`, returning `413 Payload Too Large` immediately on overflow), reject unknown HTTP verbs with `405`, and collect the request body. When draining during shutdown, the event loop immediately replies `503 Service Unavailable`. Once framed, the event loop hands the immutable `Request` off to a fresh virtual thread (`Thread.startVirtualThread`).
- **TypeScript (`@tarvajs/runtime`):** On Node.js, `uWebSockets.js` (with fallback to `node:http`) handles socket I/O and copies the request into an immutable `TarvaRequest`. On Bun (and Bun AOT binaries), Zig-powered `Bun.serve()` parses the request and invokes the application dispatcher. Multi-worker scaling is enabled via `HTTP_WORKERS` (`SO_REUSEPORT` / cluster workers).

### 2. Scope Binding & Request ID

`Application.handle(request)` creates an isolated per-request execution scope:

- **Java 27:** Binds `Current.APP`, every registered `ServiceKey`, and `Current.REQUEST` (holding the `RequestScope` and attributes) via `ScopedValue.Carrier`. Because `ScopedValue` is lexically scoped rather than stored in a `ThreadLocal`, zero state can leak between requests.
- **TypeScript:** Enters an `AsyncLocalStorage` frame (`SCOPE.run(frame, ...)`) carrying the `Application`, service map, `requestScope` (request, `requestId`, mutable attributes map), fresh `Context` bag, and a `terminables` list.

Tarva assigns a correlation ID to every request:
- In Java, an incoming `X-Request-Id` header is preserved if it is 1–64 characters matching `[A-Za-z0-9._-]`; otherwise a random 64-bit hex ID is generated.
- In TypeScript, an incoming `X-Request-Id` header is reused if present; otherwise `randomUUID()` is generated.

### 3. Global Middleware

Global middleware (`append` / `prepend`) runs around **every** request, including requests that will later return `404` or `405`. This is where cross-cutting layers belong: `TrustProxies`, `TrustHosts`, `HandleCors`, `MaintenanceMode`, `SecurityHeaders`, and `TracingMiddleware`.

Any global middleware can short-circuit the request (for example, CORS preflight `OPTIONS` returning `204`, or `MaintenanceMode` returning `503`) before routing ever runs.

### 4. Route Dispatch, Public Files & Fallbacks

Inside the global pipeline, `dispatch(request)` looks up `(method, path)` in the precompiled `RouteTable`:

| Match Outcome | Java 27 Behavior | TypeScript Behavior |
|---|---|---|
| **RouteFound** | Attaches route name and path parameters (`request.withRoute(...)`), updates `Current.request()`, and invokes the route's pre-composed middleware + handler chain. | Attaches route name and path parameters (`request.withRoute(...)`), updates `Current.request()`, and invokes the route's pre-composed middleware + handler chain. |
| **MethodNotAllowed** | Checks `PublicFiles` (`APP_PUBLIC_DIR`, default `public/`) for `GET`/`HEAD` first; otherwise throws `HttpException(405)` with an `Allow` header listing valid verbs. | Throws `HttpException(405)` with an `Allow` header listing valid verbs. |
| **RouteNotFound** | Checks `PublicFiles` for `GET`/`HEAD`, then checks registered fallback routes (`GET`/`HEAD`; root fallbacks never swallow `/api/*`), then throws `HttpException.notFound()` (`404`). | Checks registered fallback routes via `routeTable.fallbackFor(method, path)`, then throws `HttpException.notFound()` (`404`). |

### 5. Route Middleware & Handler

Matched routes execute their compiled middleware stack — groups (`web`, `api`), route aliases, parameterized middleware (`throttle:60,1`, `scopes:...`), and inline middleware — sorted according to any configured middleware priority list, followed by the route handler itself.

If a middleware calls `Current.updateRequest(modified)` (for example, `EncryptCookies` decrypting incoming cookies or route dispatch binding path params), `Current.request()` stays synchronized for downstream code and terminable hooks.

### 6. Exception Boundary & Rendering

Uncaught exceptions thrown from global middleware, route middleware, or handlers are caught by the application's exception boundary:

- Registered `dontReport(...)` types skip reporting; all other exceptions invoke `reportable(...)` callbacks.
- Custom `renderable(...)` callbacks get first chance to return a `Response` / `TarvaResponse`.
- Otherwise, Tarva's default renderer maps `ValidationException` to `422` (`{ message, errors }` or web redirect-with-errors in Java), `HttpException` to its status and headers, `OptimisticLockException` to `409`, and unexpected exceptions to `500` (with details hidden whenever `APP_DEBUG=false`).

In Java tests, `TestClient.withoutExceptionHandling()` binds `Application.PROPAGATE_EXCEPTIONS = true` so exceptions bubble straight out of `handle(...)` instead of being rendered.

### 7. Response Finalization & Access Logging

Before returning the response to the server adapter:

1. Tarva attaches the `X-Request-Id` header.
2. For `HEAD` requests, Tarva strips the response body (`withoutBody()`), preserving `Content-Length` in Java.
3. If request logging is enabled (`LOG_REQUESTS=true`; defaults to `false` in Java and `APP_ENV !== "testing"` in TypeScript), Tarva emits a single structured `"request handled"` log entry containing `method`, `path`, `status`, `duration_ms`, and `request_id`.

### 8. Terminable Middleware

Any middleware that implements post-response termination work runs **after** the response is finalized:

- **Java 27 (`Middleware.terminate(Request, Response)`):** In `VertxHttpServer`, the virtual thread hands the `Response` back to the Vert.x event loop via `loop.runOnContext(...)`. Once the HTTP response write completes (or the streaming body closes), Vert.x spawns a virtual thread to execute each recorded middleware's `terminate(finalRequest, finalResponse)` inside the bound `Application` and `RequestScope`. In `TestClient` (direct `app.handle(req)`), terminables run synchronously before `handle` returns so tests can assert their side effects immediately.
- **TypeScript (`terminableMiddleware(handle, terminate)`):** After `X-Request-Id` and `HEAD` finalization, `Application.handle` awaits each recorded middleware's `terminate(finalRequest, out)` inside the active `AsyncLocalStorage` scope.

In both runtimes, exceptions thrown inside `terminate(...)` are caught and forwarded to the exception reporter (`withExceptions`) so they never corrupt or fail an already-completed HTTP response.

## Running Outside HTTP Requests

CLI commands, queue workers, scheduled tasks, and unit tests can enter the exact same `Application` and `ServiceKey` scope without going through HTTP:

:::tabs
```java Java 27
// Run synchronous work with Application + all ServiceKeys bound
app.run(() -> {
    Database db = Database.KEY.get();
    // ...
});

// Return a value from scoped work
int processed = app.call(() -> syncInvoices());

// Fire-and-forget on the app's virtual-thread I/O pool with scope bound
app.background(() -> sendWeeklyDigest());
```
```ts TypeScript
// Run synchronous or async work with Application + all ServiceKeys bound
const processed = await app.call(async () => {
  return syncInvoices(DB.current());
});
```
:::

## Graceful Shutdown

When the process receives `SIGINT` or `SIGTERM`, Tarva drains active traffic before tearing down services:

1. **Stop Accepting / Drain HTTP:**
   - In Java (`ServeCommand` -> `VertxHttpServer.close()`), `draining` flips atomically to `true` so new incoming requests immediately receive `503 Service Unavailable` (`{"message":"The server is shutting down."}`) with `Connection: close`. In-flight requests — including streaming responses and post-response terminable middleware tracked by `inFlight` — are given up to `HTTP_SHUTDOWN_GRACE` (default `10s`) to complete before Vert.x closes its event loops.
   - In TypeScript (`running.close()`), single-worker and multi-worker servers stop accepting new connections and wait up to `shutdownTimeoutMs` (default `5000ms` for cluster workers) for active workers and requests to drain.
2. **Close Application Resources (LIFO):** Calling `app.close()` executes every `BootContext.onClose(...)` hook in **reverse registration order** (newest first) so higher-level services flush before database pools, Redis clients, or CPU worker pools close. In Java, `Application.close()` then shuts down the `Threads` pools.

:::tabs
```java Java 27
// ServeCommand registers this shutdown sequence automatically:
Runtime.getRuntime().addShutdownHook(
    Thread.ofPlatform().name("shutdown").unstarted(() -> {
        server.close();
        app.close();
    }));
```
```ts TypeScript
const running = await app.serve();

const shutdown = async () => {
  await running.close();
  await app.close();
  process.exit(0);
};

process.on("SIGINT", shutdown);
process.on("SIGTERM", shutdown);
```
:::

## Next Steps

- Explore how files and modules are organized in [Directory Structure](../structure/).
- Configure environment variables, `ServiceProvider`s, and health checks in [Configuration](../configuration/).
- Learn how the pipeline executes in [Middleware](../middleware/) and [Error Handling](../errors/).
