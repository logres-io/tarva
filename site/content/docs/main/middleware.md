---
title: Middleware
lead: Filter and transform HTTP requests with global, group, alias, and parameterized middleware.
---

## Registering Middleware

Configure global middleware, named aliases, parameterized factories (`throttle:60,1`), and groups (`web`, `api`) in `Application.configure(...).withMiddleware(...)`:

:::tabs
```java Java 27
Application.configure(env)
    .withMiddleware(m -> {
        m.append(HandleCors.permissive());
        m.append(SecurityHeaders.defaults());
        m.alias("auth", new RequireAuth());
        m.parameterized("scopes", RequireScopes::of);
        m.group("web", StartSession.of(sessions), PreventRequestForgery.defaults());
    });
```
```ts TypeScript
Application.configure(env)
  .withMiddleware((m) => {
    m.append(handleCors({ allowedOrigins: ["https://app.seroni.dev"] }));
    m.append(securityHeaders());
    m.alias("passport", passportGuard(passport));
    m.parameterized("scopes", (arg) => requireScopes(...arg.split(",")));
    m.group("web", startSession({ store }), preventRequestForgery());
  });
```
:::

## Built-In Production Middleware

- **`handleCors` / `HandleCors`**: Preflight `OPTIONS` handling, origin allowlists, credentials, and `Vary: Origin`.
- **`TrustProxies` & `trustHosts`**: Strict `X-Forwarded-*` proxy allowlists and `Host` header validation.
- **`securityHeaders` / `SecurityHeaders`**: `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, HSTS, and CSP.
- **`MaintenanceMode`**: Returns `503` with `Retry-After` while allowing signed bypass cookies.
- **`throttle` / `Throttle`**: Atomic rate limiting with `X-RateLimit-*` and `Retry-After` headers.
