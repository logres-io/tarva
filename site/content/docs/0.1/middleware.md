---
title: Middleware
lead: Inspect, transform, short-circuit, prioritize, group, exclude, and terminate HTTP requests across both Java 27 and TypeScript with full Laravel middleware semantics.
---

## Introduction

Middleware provides a convenient, composable mechanism for inspecting and filtering incoming HTTP requests before they reach your route handlers — and transforming responses or executing post-response work afterward. Authentication, CSRF verification, CORS headers, rate limiting, cookie encryption, request tracing, and maintenance mode are all implemented as Tarva middleware.

Every middleware chain — global and per-route — is **resolved, sorted, and compiled once at boot** when `ApplicationBuilder.build()` runs. Unknown aliases, circular groups, or invalid registrations fail fast at startup with zero per-request reflection or lookup cost.

## Defining Middleware

In Java applications, generate a new middleware class under `src/main/java/<pkg>/middleware/` using the CLI:

```sh
./tarva make:middleware EnsureTokenIsValid
```

A middleware is simply a function that receives the incoming `Request` (`TarvaRequest`) and a `next` `Handler`, returning a `Response` (`TarvaResponse`):

- **Java 27:** `dev.tarva.http.Middleware` is a `@FunctionalInterface` (`Response handle(Request request, Handler next) throws Exception`), so you can implement it either as a dedicated class or a concise lambda.
- **TypeScript:** `MiddlewareFn` is `(request: TarvaRequest, next: Handler) => TarvaResponse | Promise<TarvaResponse>`.

### Before, After & Short-Circuiting Middleware

Whether a middleware executes **before** or **after** the route handler depends solely on where your code runs relative to `next`:

:::tabs
```java Java 27
import dev.tarva.http.Handler;
import dev.tarva.http.HttpException;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

// 1. "Before" + short-circuit middleware (runs before the handler; can abort early)
public final class EnsureTokenIsValid implements Middleware {
    private final String expected;

    public EnsureTokenIsValid(String expected) {
        this.expected = expected;
    }

    @Override
    public Response handle(Request request, Handler next) throws Exception {
        if (!expected.equals(request.header("X-Internal-Token"))) {
            throw HttpException.forbidden("Invalid internal token.");
        }
        return next.handle(request);
    }
}

// 2. "After" middleware (transforms the response after the handler finishes)
Middleware addServerTiming = (request, next) -> {
    long start = System.nanoTime();
    Response response = next.handle(request);
    double ms = (System.nanoTime() - start) / 1_000_000.0;
    return response.withHeader("Server-Timing", String.format("app;dur=%.2f", ms));
};
```
```ts TypeScript
import { HttpException, type Middleware } from "@tarvajs/core";

// 1. "Before" + short-circuit middleware (runs before the handler; can abort early)
export function ensureTokenIsValid(expected: string): Middleware {
  return (req, next) => {
    if (req.header("x-internal-token") !== expected) {
      throw HttpException.forbidden("Invalid internal token.");
    }
    return next(req);
  };
}

// 2. "After" middleware (transforms the response after the handler finishes)
export const addServerTiming: Middleware = async (req, next) => {
  const start = performance.now();
  const res = await next(req);
  const ms = (performance.now() - start).toFixed(2);
  return res.withHeader("Server-Timing", `app;dur=${ms}`);
};
```
:::

If a middleware transforms the incoming request before calling `next` (for example, decrypting cookies or attaching derived attributes), call `Current.updateRequest(updatedRequest)` so downstream helpers reading `Current.request()` observe the updated instance.

## Registering Global Middleware

Global middleware executes on **every** incoming HTTP request — including unmatched `404` and `405` requests. Register global middleware inside `Application.configure(env).withMiddleware(...)`:

- **`append(...)`**: Adds middleware to the **end** of the global stack (innermost).
- **`prepend(...)`**: Adds middleware to the **start** of the global stack (outermost).
- **`remove(...)`**: Removes a previously added global middleware (by class or instance in Java; by function reference or alias name in TypeScript).

:::tabs
```java Java 27
Application app = Application.configure(env)
    .withMiddleware(m -> m
        .prepend(TrustProxies.of("10.0.0.1"))
        .append(TrustHosts.of("app.example.com", "*.example.com"))
        .append(new HandleCors(CorsConfig.forOrigins("https://app.example.com")))
        .append(SecurityHeaders.defaults())
        .append(TracingMiddleware.INSTANCE)
        // Remove a global middleware added by an earlier provider:
        .remove(LegacyAuditMiddleware.class))
    .withRouting(Web::routes)
    .build();
```
```ts TypeScript
import {
  Application,
  corsForOrigins,
  handleCors,
  securityHeaders,
  trustHosts,
  trustProxies,
} from "@tarvajs/core";

const app = Application.configure(env)
  .withMiddleware((m) => {
    m.prepend(trustProxies({ proxies: ["10.0.0.0/8"] }));
    m.append(
      trustHosts("app.example.com", "*.example.com"),
      handleCors(corsForOrigins("https://app.example.com")),
      securityHeaders(),
    );
    // Remove a global middleware added earlier:
    m.remove(legacyAuditMiddleware);
  })
  .withRouting(registerWebRoutes)
  .build();
```
:::

## Assigning Middleware to Routes & Groups

Attach middleware to individual routes or entire route groups with `.middleware(...)`. You may mix registered alias names, group names, parameterized middleware strings, and inline middleware instances/functions freely. Group middleware executes before route-specific middleware (subject to middleware priority sorting).

:::tabs
```java Java 27
// Single route with aliases, parameterized middleware, and inline instances:
router.get("/profile", Profile::show)
    .middleware("web", "auth", "throttle:60,1")
    .middleware(new EnsureSubscribed());

// Entire route group:
router.prefix("/api")
    .middleware("api", "throttle:120,1")
    .group(api -> {
        api.get("/orders", Orders::index);
        api.post("/orders", Orders::store).middleware("scopes:orders:write");
    });
```
```ts TypeScript
// Single route with aliases, parameterized middleware, and inline functions:
router
  .get("/profile", showProfile)
  .middleware("web", "auth", "throttle:60,1", ensureSubscribed());

// Entire route group:
router
  .prefix("/api")
  .middleware("api", "throttle:120,1")
  .group((api) => {
    api.get("/orders", listOrders);
    api.post("/orders", storeOrder).middleware("scopes:orders:write");
  });
```
:::

## Excluding Middleware

### On Individual Routes (`.withoutMiddleware`)

When a route lives inside a middleware group (such as `web` or `api`) but needs to opt out of a specific middleware — for example, an inbound Stripe webhook inside a `web` group or a public health route inside a throttled `api` group — call `.withoutMiddleware(...)`:

:::tabs
```java Java 27
router.middleware("web").group(web -> {
    // Exclude by alias name or group name:
    web.post("/webhooks/stripe", StripeWebhook::handle)
        .withoutMiddleware("csrf");

    // Or exclude by middleware class (Java):
    web.get("/api/health", req -> Response.text("ok"))
        .withoutMiddleware(PreventRequestForgery.class, Throttle.class);
});
```
```ts TypeScript
router.middleware("web").group((web) => {
  // Exclude by alias name, parameterized base name, or group name:
  web.post("/webhooks/stripe", handleStripeWebhook).withoutMiddleware("csrf");
  web.get("/health", () => TarvaResponse.text("ok")).withoutMiddleware("throttle");
});
```
:::

Passing a parameterized middleware's base name (such as `"throttle"`) excludes any parameterized invocation like `"throttle:60,1"`.

### Bypassing Middleware in Tests (`TestClient.withoutMiddleware`)

Both Java and TypeScript `TestClient` let you bypass middleware per test without altering your application bootstrap:

:::tabs
```java Java 27
TestClient http = TestClient.of(app);

// Bypass all global & route middleware:
http.withoutMiddleware().postJson("/api/orders", payload).assertCreated();

// Bypass specific middleware by class:
http.withoutMiddleware(Throttle.class, Authenticate.class).get("/api/orders").assertOk();

// Bypass by alias, group name, or parameterized base name ("throttle" skips "throttle:60,1"):
http.withoutMiddleware("csrf", "throttle").postForm("/checkout", form).assertRedirect();

// Re-enable all middleware on a derived client:
TestClient full = http.withoutMiddleware().withMiddleware();
```
```ts TypeScript
const http = TestClient.of(app);

// Bypass all global & route middleware:
(await http.withoutMiddleware().postJson("/api/orders", payload)).assertCreated();

// Bypass specific middleware by alias, group name, or parameterized base name:
(await http.withoutMiddleware("csrf", "throttle").postForm("/checkout", form)).assertRedirect();

// Re-enable all middleware on a derived client:
const full = http.withoutMiddleware().withMiddleware();
```
:::

## Middleware Groups

Group several middleware under a single reusable key such as `"web"` or `"api"`. Groups can even reference other groups — Tarva expands them recursively at boot and throws immediately if a group contains a cycle.

### Defining & Modifying Groups

Both runtimes provide the full suite of Laravel group mutation methods on `MiddlewareRegistry`:

| Method | Effect |
|---|---|
| `group(name, ...members)` | Defines a named group |
| `appendToGroup(name, ...members)` | Adds middleware to the end of an existing group |
| `prependToGroup(name, ...members)` | Adds middleware to the beginning of an existing group |
| `removeFromGroup(name, ...members)` | Removes matching entries from an existing group |
| `replaceInGroup(name, target, replacement)` | Swaps an entry in place while preserving its exact position |
| `replace(aliasOrTarget, replacement)` | Replaces a registered alias or middleware instance globally across the registry |

:::tabs
```java Java 27
.withMiddleware(m -> m
    .alias("auth", Authenticate.INSTANCE)
    .alias("verified", RequireVerifiedEmail.INSTANCE)
    .alias("inertia", InertiaMiddleware.builder().build())
    .group("api", "throttle:60,1", "auth")
    .group("api.verified", "api", "verified") // nested group

    // Customize existing groups cleanly:
    .prependToGroup("api", "request_context")
    .appendToGroup("api", "etag")
    .removeFromGroup("api", "etag")
    .replaceInGroup("api", "auth", "passport"))
```
```ts TypeScript
.withMiddleware((m) => {
  m.alias("auth", authenticate())
    .alias("inertia", inertiaMiddleware({ version: "1" }))
    .group("api", "throttle:60,1", "auth")
    .group("api.verified", "api", requireVerifiedEmail) // nested group

    // Customize existing groups cleanly:
    .prependToGroup("api", requestContextMiddleware)
    .appendToGroup("api", etagMiddleware)
    .removeFromGroup("api", etagMiddleware)
    .replaceInGroup("api", "auth", "passport");
})
```
:::

### Built-In `web` Defaults (`webDefaults` / `registerWebDefaults`)

Register Laravel's standard `web` stack (`encrypt_cookies`, `start_session`, and `csrf`) in one call, and customize individual members via `replace(...)` or `appendToGroup("web", ...)`:

:::tabs
```java Java 27
.withMiddleware(m -> m
    // Registers aliases "encrypt_cookies", "start_session", "csrf" and group "web":
    .webDefaults()
    // Customize an alias without redeclaring the group:
    .replace("encrypt_cookies", EncryptCookies.except("theme"))
    .replace("csrf", PreventRequestForgery.defaults().except("/webhooks/*"))
    // Or replace by class across global + aliased middleware:
    // .replace(PreventRequestForgery.class, PreventRequestForgery.defaults().except("/webhooks/*"))
    .appendToGroup("web", "inertia"))
```
```ts TypeScript
import { preventRequestForgery, registerWebDefaults, startSession } from "@tarvajs/security";

// Option 1: Helper from @tarvajs/security (wires start_session + csrf + "web" group)
.withMiddleware((m) => {
  registerWebDefaults(m, {
    session: { store: sessionStore },
    csrf: { exceptPaths: ["/webhooks/"] },
    extra: ["inertia"],
  });
})

// Option 2: Direct m.webDefaults(...) on MiddlewareRegistry (keeps @tarvajs/core decoupled)
.withMiddleware((m) => {
  m.webDefaults({
    startSession: startSession({ store: sessionStore }),
    csrf: preventRequestForgery({ exceptPaths: ["/webhooks/"] }),
    extra: ["inertia"],
  });
  // Later customize an alias in place:
  m.replace("csrf", preventRequestForgery({ exceptPaths: ["/webhooks/", "/stripe/*"] }));
})
```
:::

## Middleware Aliases & Parameterized Middleware

Use `.alias(name, middleware)` for zero-argument middleware and `.parameterized(name, factory)` for middleware that accepts route-specific parameters after a colon (`:`).

When a route declares `.middleware("throttle:60,1")` or `.middleware("scopes:orders:read,orders:write")`, Tarva splits on the **first** colon and invokes your factory **once at route-compile time** with the raw argument string (`"60,1"` or `"orders:read,orders:write"`).

:::tabs
```java Java 27
.withMiddleware(m -> m
    .alias("auth", Authenticate.INSTANCE)
    .alias("guest", RedirectIfAuthenticated.INSTANCE)
    .alias("signed", ValidateSignature.INSTANCE)

    // Single or comma-separated arguments: "throttle:60,1" -> 60 attempts per 1 minute
    .parameterized("throttle", arg -> {
        String[] parts = arg.split(",");
        int max = Integer.parseInt(parts[0].strip());
        int minutes = parts.length > 1 ? Integer.parseInt(parts[1].strip()) : 1;
        return Throttle.per(max, Duration.ofMinutes(minutes));
    })

    // Comma-separated scopes: "scopes:orders:read,orders:write"
    .parameterized("scopes", arg -> {
        String[] scopes = Arrays.stream(arg.split(","))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .toArray(String[]::new);
        return RequireScopes.all(scopes);
    }))
```
```ts TypeScript
import { throttle } from "@tarvajs/async";
import { authenticate, redirectIfAuthenticated, requireScopes } from "@tarvajs/security";

.withMiddleware((m) => {
  m.alias("auth", authenticate())
    .alias("guest", redirectIfAuthenticated())

    // "throttle:60,1" -> 60 attempts per 1 minute
    .parameterized("throttle", (arg) => {
      const [rawMax, rawMins] = arg.split(",");
      const maxAttempts = Number.parseInt(rawMax!.trim(), 10);
      const minutes = rawMins ? Number.parseInt(rawMins.trim(), 10) : 1;
      return throttle({ cache, maxAttempts, decaySeconds: minutes * 60 });
    })

    // "scopes:orders:read,orders:write"
    .parameterized("scopes", (arg) => {
      const scopes = arg
        .split(",")
        .map((s) => s.trim())
        .filter(Boolean);
      return requireScopes(...scopes);
    });
})
```
:::

Routes then read cleanly:

:::tabs
```java Java 27
router.post("/api/orders", Orders::store)
    .middleware("passport", "throttle:60,1", "scopes:orders:read,orders:write");
```
```ts TypeScript
router
  .post("/api/orders", storeOrder)
  .middleware("passport", "throttle:60,1", "scopes:orders:read,orders:write");
```
:::

## Sorting Middleware (Priority List)

Occasionally, route middleware must always execute in a specific order regardless of the order in which route groups and route declarations list them — for example, `StartSession` must run before `Authenticate`, and `Authenticate` must run before `RequireScopes` or `Throttle` (when throttling per authenticated user ID).

Tarva implements **exact Laravel `SortedMiddleware` semantics** in both Java and TypeScript:

- **`priority(...)`**: Replaces the priority list (highest priority first — outermost in execution).
- **`prependToPriorityList(...)`**: Moves or adds entries to the **front** (highest priority).
- **`appendToPriorityList(...)`**: Moves or adds entries to the **end** (lowest priority).

Whenever a higher-priority middleware appears after a lower-priority middleware in a route's expanded chain, Tarva moves it immediately before that earlier lower-priority middleware, repeating until every prioritized middleware is in priority order while preserving the relative order of all non-prioritized middleware.

:::tabs
```java Java 27
// Prioritize by middleware class:
.withMiddleware(m -> m
    .priority(
        EncryptCookies.class,
        StartSession.class,
        Authenticate.class,
        Throttle.class,
        RequireScopes.class)
    .prependToPriorityList(TrustProxies.class)
    .appendToPriorityList(SetLocale.class))

// Or prioritize by alias name:
.withMiddleware(m -> m
    .priority("encrypt_cookies", "start_session", "auth", "throttle", "scopes")
    .prependToPriorityList("tenant")
    .appendToPriorityList("locale"))
```
```ts TypeScript
// Prioritize by alias name or middleware function reference:
.withMiddleware((m) => {
  m.priority("encrypt_cookies", "start_session", "auth", "throttle", "scopes")
    .prependToPriorityList("tenant")
    .appendToPriorityList(localeMiddleware);
})
```
:::

**Worked example:** Suppose `priority("start_session", "auth", "scopes")` is configured, and a route declares `.middleware("custom_logger", "scopes:billing", "auth", "start_session")`. At compile time, Tarva stably reorders the chain to `["custom_logger", "start_session", "auth", "scopes:billing"]` — keeping `"custom_logger"` right where it was while guaranteeing session, auth, and scope checks execute in exact priority order.

## Terminable Middleware

Sometimes a middleware needs to perform work **after** the HTTP response has already been produced and flushed to the client — such as flushing telemetry buffers, recording asynchronous audit logs, or releasing external resources.

- **Java 27:** Override `default void terminate(Request request, Response response)` on your `Middleware` class. At route compile time, `RouteTable` checks once whether the class overrides `terminate` so regular lambdas and non-terminable middleware incur **zero** tracking overhead. Under `VertxHttpServer`, `terminate` executes on a fresh virtual thread **after** Vert.x finishes writing the HTTP response (or after a streaming body closes), with the `Application`, `ServiceKey`s, and `RequestScope` still bound, and tracked by graceful shutdown (`HTTP_SHUTDOWN_GRACE`). Under `TestClient` (direct `app.handle`), `terminate` runs synchronously before `handle` returns so tests can assert its side effects immediately.
- **TypeScript:** Wrap your handler with `terminableMiddleware(handle, terminate)` (or attach a `.terminate` property onto a `Middleware` function). `Application.handle` runs every executed middleware's `terminate(request, response)` after response finalization (`X-Request-Id` / `HEAD` handling) inside the active `AsyncLocalStorage` scope.

In both runtimes, exceptions thrown inside `terminate(...)` are caught and forwarded to your `withExceptions(...)` reporter so they **never** fail or corrupt the already-produced HTTP response.

:::tabs
```java Java 27
import dev.tarva.http.Handler;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

public final class AuditLogMiddleware implements Middleware {
    private final AuditWriter audit;

    public AuditLogMiddleware(AuditWriter audit) {
        this.audit = audit;
    }

    @Override
    public Response handle(Request request, Handler next) throws Exception {
        return next.handle(request);
    }

    @Override
    public void terminate(Request request, Response response) {
        // Runs on a virtual thread after HTTP response flush in Vert.x
        // (and synchronously in TestClient). Services & Current.request() remain bound.
        audit.record(request.method().name(), request.path(), response.status());
    }
}
```
```ts TypeScript
import { terminableMiddleware } from "@tarvajs/core";

export function auditLogMiddleware(audit: AuditWriter) {
  return terminableMiddleware(
    (req, next) => next(req),
    async (req, res) => {
      // Runs after response finalization inside the active AsyncLocalStorage scope.
      // Errors are reported to withExceptions() without failing the HTTP response.
      await audit.record(req.method, req.path, res.status);
    },
  );
}
```
:::

## Built-In Middleware Reference

Every built-in middleware ships ready for immediate use across global stacks, groups, and individual routes:

| Middleware | Java 27 Class / Package | TypeScript Function / Package | Purpose |
|---|---|---|---|
| **CORS** | `HandleCors` (`dev.tarva.http`) | `handleCors` (`@tarvajs/core`) | Handles `OPTIONS` preflights, `Access-Control-*`, `Vary: Origin` |
| **Trusted Proxies** | `TrustProxies` (`dev.tarva.http`) | `trustProxies` (`@tarvajs/core`) | Honors `X-Forwarded-*` only from trusted proxy IPs/CIDRs |
| **Trusted Hosts** | `TrustHosts` (`dev.tarva.http`) | `trustHosts` (`@tarvajs/core`) | Rejects untrusted `Host` headers with `400 Bad Request` |
| **Security Headers** | `SecurityHeaders` (`dev.tarva.http`) | `securityHeaders` (`@tarvajs/core`) | Sets `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, optional HSTS & CSP |
| **Maintenance Mode** | `MaintenanceMode` (`dev.tarva.http`) | `maintenanceMode` (`@tarvajs/core`) / `fileMaintenanceMode` (`@tarvajs/console`) | Returns `503` + `Retry-After` with `/<secret>` bypass cookie & exempt paths |
| **Rate Limiting** | `Throttle` (`dev.tarva.rate`) | `throttle` (`@tarvajs/async`) | Enforces sliding/fixed request quotas (`429`, `Retry-After`, `X-RateLimit-*`) |
| **Concurrency Limit** | `ConcurrencyLimit` (`dev.tarva.rate`) | `concurrencyLimit` (`@tarvajs/async`) | Caps simultaneous in-flight requests via distributed semaphore (`429`) |
| **Cookie Encryption** | `EncryptCookies` (`dev.tarva.cookie`) | `encryptCookies` (`@tarvajs/security`) | Encrypts outgoing and decrypts incoming cookies bound to cookie name |
| **Session** | `StartSession` (`dev.tarva.session`) | `startSession` (`@tarvajs/security`) | Loads/persists session data, flash bags, and CSRF token per request |
| **CSRF Protection** | `PreventRequestForgery` (`dev.tarva.http`) | `preventRequestForgery` (`@tarvajs/security`) | Validates CSRF token / `Sec-Fetch-Site` on state-changing routes (`419`) |
| **Authentication** | `Authenticate` (`dev.tarva.auth`) | `authenticate` (`@tarvajs/security`) | Requires signed-in user; redirects HTML to login or returns `401` JSON |
| **Guest Only** | `RedirectIfAuthenticated` (`dev.tarva.auth`) | `redirectIfAuthenticated` (`@tarvajs/security`) | Redirects signed-in users away from login/register pages |
| **Two-Factor Auth** | `RequireTwoFactor` (`dev.tarva.auth`) | `requireTwoFactor` (`@tarvajs/security`) | Requires verified TOTP/recovery challenge (`403` JSON or redirect) |
| **Verified Email** | `RequireVerifiedEmail` (`dev.tarva.auth`) | `requireVerifiedEmail` (`@tarvajs/security`) | Requires verified email (`403` JSON or redirect) |
| **Session Auth Loader** | `AuthSession` (`dev.tarva.auth`) | `AuthSession` (`@tarvajs/security`) | Hydrates session user & `remember_web` cookie into `Auth` scope |
| **Passport / PAT Guard** | `new AuthVia<>(new PassportGuard(passport))` (`dev.tarva.auth` / `dev.tarva.passport`) | `passportGuard(passport)` (`@tarvajs/security`) | Authenticates Bearer JWT / Personal Access Tokens (`tarva_pat_...`) |
| **Token Scopes** | `RequireScopes` (`dev.tarva.passport`) | `requireScopes` (`@tarvajs/security`) | Requires all or any OAuth/PAT scopes (`401`/`403`) |
| **Webhook Signatures** | `VerifyWebhookSignature` (`dev.tarva.webhook`) | `verifyWebhookSignature` (`@tarvajs/security`) | Verifies HMAC-SHA256 or post-quantum/Ed25519 signed webhooks (`401`) |
| **Signed URLs** | `ValidateSignature` (`dev.tarva.http`) | `SignedUrl` (`@tarvajs/security`) | Verifies HMAC-SHA256 signed & temporary URLs (`403`) |
| **Localization** | `SetLocale` (`dev.tarva.lang`) | `setLocale` (`@tarvajs/core`) | Resolves locale from query, session (Java), or `Accept-Language` |
| **Distributed Tracing** | `TracingMiddleware` (`dev.tarva.telemetry`) | `tracingMiddleware` (`@tarvajs/async`) | Extracts/propagates W3C `traceparent`, opens server span, enriches `Context` |
| **Inertia v3** | `InertiaMiddleware` (`dev.tarva.inertia`) | `inertiaMiddleware` (`@tarvajs/ui`) | Handles `X-Inertia-Version` (`409`), `PUT`/`PATCH`/`DELETE` `303` redirects, shared props |
| **Body & Time Caps** | Route `.maxBodyBytes(n)` & `.timeout(Duration)` | Route `.maxBodyBytes(n)` | Enforces per-route `413 Payload Too Large` and (Java) `504 Gateway Timeout` |

### Production Stack Example

Putting the core built-in middleware together in a real application:

:::tabs
```java Java 27
Application app = Application.configure(env)
    .withMiddleware(m -> m
        // Global stack (outermost to innermost)
        .append(TrustProxies.of("10.0.0.1"))
        .append(TrustHosts.of("app.example.com", "*.example.com"))
        .append(new HandleCors(CorsConfig.forOrigins("https://app.example.com")))
        .append(maintenance)
        .append(SecurityHeaders.defaults()
            .withHsts(31_536_000, true)
            .withContentSecurityPolicy("default-src 'self'"))
        .append(TracingMiddleware.INSTANCE)

        // Default web stack + Inertia + locale
        .webDefaults()
        .replace("csrf", PreventRequestForgery.defaults().except("/webhooks/*"))
        .alias("inertia", InertiaMiddleware.builder().build())
        .alias("locale", new SetLocale(List.of("en", "fr", "de")))
        .appendToGroup("web", "locale", "inertia")

        // Auth, Passport & API stack
        .alias("auth", Authenticate.INSTANCE)
        .alias("guest", RedirectIfAuthenticated.INSTANCE)
        .alias("verified", RequireVerifiedEmail.INSTANCE)
        .alias("signed", ValidateSignature.INSTANCE)
        .alias("passport", new AuthVia<>(new PassportGuard(passport)))
        .alias("webhook.stripe", VerifyWebhookSignature.hmac(stripeSecret, clock))
        .parameterized("throttle", arg -> Throttle.perMinute(Integer.parseInt(arg)))
        .parameterized("scopes", arg -> RequireScopes.all(arg.split(",")))
        .group("api", "passport", "throttle:120")

        // Enforce deterministic ordering regardless of route declaration order
        .priority(
            EncryptCookies.class,
            StartSession.class,
            PreventRequestForgery.class,
            Authenticate.class,
            Throttle.class,
            RequireScopes.class))
    .withRouting(Web::routes)
    .withRouting(Api::routes)
    .build();
```
```ts TypeScript
import { Tracer, throttle } from "@tarvajs/async";
import {
  Application,
  corsForOrigins,
  handleCors,
  maintenanceMode,
  securityHeaders,
  setLocale,
  trustHosts,
  trustProxies,
} from "@tarvajs/core";
import {
  authenticate,
  passportGuard,
  redirectIfAuthenticated,
  registerWebDefaults,
  requireScopes,
  requireTwoFactor,
  verifyWebhookSignature,
} from "@tarvajs/security";
import { inertiaMiddleware } from "@tarvajs/ui";

const app = Application.configure(env)
  .withMiddleware((m) => {
    // Global stack
    m.append(
      trustProxies({ proxies: ["10.0.0.0/8"] }),
      trustHosts("app.example.com", "*.example.com"),
      handleCors(corsForOrigins("https://app.example.com")),
      maintenanceMode(maintenance),
      securityHeaders({
        hsts: "max-age=31536000; includeSubDomains",
        contentSecurityPolicy: "default-src 'self'",
      }),
      tracer.middleware(),
    );

    // Default web stack + locale + Inertia
    registerWebDefaults(m, {
      session: { store: sessionStore },
      csrf: { exceptPaths: ["/webhooks/"] },
      extra: ["locale", "inertia"],
    });

    m.alias("locale", setLocale(translator, { supported: ["en", "fr", "de"] }))
      .alias("inertia", inertiaMiddleware({ version: "1" }))
      .alias("auth", authenticate())
      .alias("guest", redirectIfAuthenticated())
      .alias("2fa", requireTwoFactor())
      .alias("passport", passportGuard(passport))
      .alias("webhook.stripe", verifyWebhookSignature({ mode: "hmac", secret: stripeSecret }))
      .parameterized("throttle", (arg) =>
        throttle({ cache, maxAttempts: Number.parseInt(arg, 10), decaySeconds: 60 }),
      )
      .parameterized("scopes", (arg) => requireScopes(...arg.split(",")))
      .group("api", "passport", "throttle:120")

      // Enforce deterministic ordering
      .priority("start_session", "csrf", "auth", "throttle", "scopes");
  })
  .withRouting(registerWebRoutes)
  .withRouting(registerApiRoutes)
  .build();
```
:::
