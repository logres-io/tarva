---
title: Error Handling
lead: Consistent JSON and HTML exception rendering for 404, 409 optimistic lock conflicts, 412 preconditions, 422 validation, and 500 errors.
---

## Standard HTTP Status Mapping

| Exception | HTTP Status | Behavior |
|---|---|---|
| `HttpException.badRequest(...)` | `400` | JSON `{ message }` or HTML error view |
| `HttpException.unauthorized(...)` | `401` | Includes optional `WWW-Authenticate` header |
| `HttpException.forbidden(...)` | `403` | Returned when `authorize()` or `Gate` denies |
| `HttpException.notFound(...)` | `404` | Missing route or `findOrFail` miss |
| `OptimisticLockException` | `409` | Stale `@Version` / `versionColumn` write conflict |
| `HttpException(412, ...)` | `412` | `If-Match` ETag precondition mismatch |
| `HttpException(419, ...)` | `419` | CSRF token mismatch |
| `ValidationException` | `422` | Laravel `{ message, errors }` map |
| `HttpException(429, ...)` | `429` | Rate limit exceeded with `Retry-After` |

## Custom Exception Hooks (Java)

Customize reporting and rendering in `Application.configure(...).withExceptions(...)`:

```java
.withExceptions(e -> e
    .dontReport(ValidationException.class, OptimisticLockException.class)
    .reportable((ex, req) -> sentry.capture(ex))
    .renderable(DomainQuotaException.class, (ex, req) ->
        Response.json(402, Map.of("message", ex.getMessage()))))
```

:::note Debug Mode Safety
When `APP_DEBUG=false` (default in `production`), uncaught 500 errors return only `{"message": "Server Error"}` and never leak stack traces or internal SQL details.
:::
