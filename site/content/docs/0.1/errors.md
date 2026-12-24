---
title: Error Handling
lead: Report, ignore, and render exceptions cleanly across JSON APIs and HTML pages with withExceptions, HttpException, debug-safe 500 responses, and test helpers.
---

## Overview

Every exception thrown inside global middleware, route middleware, or a route handler is intercepted by Tarva's exception boundary and converted into a consistent HTTP response. Both runtimes inspect `request.wantsJson()` automatically — API clients receive JSON error payloads (`{"message": "..."}`), while browser requests receive clean HTML pages (or custom views / session redirects in Java).

## Throwing HTTP Exceptions (`HttpException`)

Abort a request from any handler, middleware, or service by throwing `HttpException` or calling `abortIf` / `abortUnless`:

:::tabs
```java Java 27
import dev.tarva.http.HttpException;

// Built-in status factories:
throw HttpException.badRequest("Invalid cursor format.");      // 400
throw HttpException.unauthorized();                            // 401
throw HttpException.forbidden();                               // 403
throw HttpException.notFound();                                // 404
throw HttpException.payloadTooLarge();                         // 413

// Custom status and response headers (such as Retry-After or WWW-Authenticate):
throw new HttpException(429, "Rate limit exceeded.")
    .withHeader("Retry-After", "60");

// Conditional abort helpers (Laravel abort_if / abort_unless):
HttpException.abortIf(order.isArchived(), 410, "This order has been archived.");
HttpException.abortUnless(user.canManage(team), 403, "Team admin role required.");
```
```ts TypeScript
import { HttpException } from "@tarvajs/core";

// Built-in status factories:
throw HttpException.badRequest("Invalid cursor format.");      // 400
throw HttpException.unauthorized();                            // 401
throw HttpException.forbidden();                               // 403
throw HttpException.notFound();                                // 404
throw HttpException.conflict("Version mismatch.");             // 409
throw HttpException.preconditionFailed("Stale ETag.");         // 412
throw HttpException.payloadTooLarge();                         // 413
throw HttpException.unprocessable("Cannot process order.");    // 422
throw HttpException.tooManyRequests(60);                       // 429 + Retry-After

// Custom status and headers:
throw new HttpException(402, "Payment Required").withHeader("X-Billing-Portal", "/billing");

// Conditional abort helpers:
HttpException.abortIf(order.archived, 410, "This order has been archived.");
HttpException.abortUnless(user.canManage(team), 403, "Team admin role required.");
```
:::

## Standard HTTP Status Mapping

| Exception / Condition | HTTP Status | Default Response Behavior |
|---|---|---|
| `HttpException.badRequest(...)` / malformed JSON | `400` | `{"message": "..."}` or HTML error page |
| `HttpException.unauthorized()` / unauthenticated | `401` | JSON `401` (or redirect to `login` via `Authenticate` on HTML routes) |
| `HttpException.forbidden()` / denied `authorize()` or `Gate` | `403` | Shows exception message in both JSON and HTML |
| `HttpException.notFound()` / missing route / `findOrFail` | `404` | `{"message": "Not Found"}` or HTML `404` |
| Unmatched HTTP verb on existing URI | `405` | `405 Method Not Allowed` with `Allow` header |
| `OptimisticLockException` | `409` | Stale `@Version` / `versionColumn` conflict |
| `HttpException(412, ...)` | `412` | `If-Match` ETag precondition mismatch |
| `HttpException.payloadTooLarge()` / `maxBodyBytes` | `413` | `{"message": "Payload Too Large"}` |
| CSRF verification failure | `403` (Java) / `419` (TS) | `X-CSRF-Error: token-mismatch` |
| `ValidationException` | `422` | JSON `{ message, errors }` (or web redirect-with-errors in Java) |
| `TooManyAttemptsException` / `throttle` | `429` | `429 Too Many Requests` with `Retry-After` |
| Route `.timeout(Duration)` exceeded (Java) | `504` | `504 Gateway Timeout` |
| Any unhandled exception | `500` | Logged as error; hides internals when `APP_DEBUG=false` |

## Configuring Exception Handling (`withExceptions`)

Configure reporting, ignored exceptions, custom exception renderers, and (in Java) custom HTML error views inside `Application.configure(env).withExceptions(...)`:

:::tabs
```java Java 27
Application app = Application.configure(env)
    .withExceptions(e -> e
        // Skip logging & custom reporters for expected domain exceptions:
        .dontReport(ValidationException.class, OptimisticLockException.class)

        // Forward reportable exceptions to Sentry / OpenTelemetry / alerting:
        .reportable(Throwable.class, ex -> sentry.capture(ex))
        .reportable(PaymentGatewayException.class, ex -> pagerDuty.alert(ex))

        // Return a custom Response (return null to fall through to the default renderer):
        .renderable(DomainQuotaException.class, (req, ex) ->
            req.wantsJson()
                ? Response.json(402, Map.of("message", ex.getMessage(), "upgrade_url", "/billing"))
                : Redirect.to("/billing").with("error", ex.getMessage()))

        // Render named views for HTML error pages (when APP_DEBUG=false):
        .errorView(404, "errors.404")
        .errorView(500, "errors.500"))
    .withRouting(Web::routes)
    .build();
```
```ts TypeScript
import { Application, Redirect, TarvaResponse, ValidationException } from "@tarvajs/core";

const app = Application.configure(env)
  .withExceptions((e) => {
    // Skip custom reporters for expected exceptions:
    e.dontReport(ValidationException);

    // Register reporters (return false to stop subsequent reporters):
    e.reportable(PaymentGatewayError, async (err, req) => {
      await sentry.capture(err, { path: req?.path });
    });
    e.reportable((err, req) => {
      appLogger.error("unhandled exception", { err, path: req?.path });
    });

    // Register custom renderers (return undefined to fall through to default rendering):
    e.renderable(DomainQuotaError, (err, req) =>
      req.wantsJson()
        ? TarvaResponse.json({ message: err.message, upgrade_url: "/billing" }, 402)
        : Redirect.to("/billing").with("error", err.message),
    );
  })
  .withRouting(registerRoutes)
  .build();
```
:::

:::note Callback Parameter Order
In Java, `renderable(Class<E>, BiFunction<Request, E, Response>)` passes `(request, exception)` and `reportable` takes `(exception)`. In TypeScript, both `renderable` and `reportable` pass `(error, request)`.
:::

In Java, if you need complete control over reporting and rendering, you can also replace the entire `ExceptionHandler` via `.withExceptionHandler(customHandler)`.

### Default Reporting Rules

In Java's `DefaultExceptionHandler`, `HttpException` instances (such as `404`, `403`, `422`) are **not** logged as `ERROR` server faults unless you explicitly attach a `reportable(...)` callback for them — only unexpected non-`HttpException` throwables emit structured `"request failed"` error logs with `method`, `path`, `request_id`, and cause.

Exceptions thrown inside terminable middleware (`terminate(req, res)`) are also forwarded through the configured exception reporter so errors are never silently lost.

## JSON vs HTML Rendering & `APP_DEBUG`

### Production (`APP_DEBUG=false`)

When `APP_DEBUG` is `false` (the default in `production`), uncaught 500 errors **never** expose exception class names, messages, SQL queries, or stack traces:

- **JSON (`wantsJson() == true`):** `500` with `{"message": "Server Error"}`.
- **HTML (`wantsJson() == false`):** Clean minimal `500 Server Error` page (or your configured `errorView(500, ...)` in Java), with `X-Content-Type-Options: nosniff`.

### Local / Debug (`APP_DEBUG=true`)

When `APP_DEBUG=true`, uncaught 500 errors include diagnostic context to speed up debugging:

- **Java JSON:** Includes `message` (the exception's message), `error` (fully-qualified exception class name), and `trace` (first 30 stack frames).
- **Java HTML:** Renders the exception class, message, and first 30 stack frames inside a `<pre>` block (bypassing custom `errorView` so you see the stack trace immediately).
- **TypeScript JSON:** Includes `message: "Server Error"`, `error` (`error.message`), and `exception` (`error.name`).
- **TypeScript HTML:** Appends `<pre>${error.stack}</pre>` to the HTML 500 page.

:::warning Never Enable `APP_DEBUG` in Production
Always ensure `APP_DEBUG=false` in staging and production environments so internal database errors, file paths, and stack frames cannot leak to clients.
:::

## Testing Exceptions

By default, `TestClient` runs through the full exception handler so you can assert HTTP error statuses and JSON/HTML bodies cleanly. In both Java and TypeScript, call `.withoutExceptionHandling()` when you want the underlying exception to propagate directly to your test runner for stack-trace debugging (and `.withExceptionHandling()` to re-enable rendering):

:::tabs
```java Java 27
TestClient http = TestClient.of(app);

// Assert rendered HTTP error response:
http.getJson("/api/orders/99999")
    .assertNotFound()
    .assertJsonPath("message", "Not Found");

// Disable exception rendering to assert the raw exception directly:
assertThrows(DomainQuotaException.class, () ->
    http.withoutExceptionHandling().postJson("/api/exports", payload));

// Re-enable exception handling on a derived client:
http.withoutExceptionHandling().withExceptionHandling().getJson("/api/missing").assertNotFound();
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";

const client = TestClient.of(app);

(await client.getJson("/api/orders/99999"))
  .assertNotFound()
  .assertJsonPath("message", "Not Found");

// Disable exception rendering to assert the raw exception directly:
await expect(client.withoutExceptionHandling().postJson("/api/exports", payload))
  .rejects.toThrow(DomainQuotaException);

// Re-enable exception handling on a derived client:
(await client.withoutExceptionHandling().withExceptionHandling().getJson("/api/missing"))
  .assertNotFound();
```
:::
