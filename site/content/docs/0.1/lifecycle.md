---
title: Request Lifecycle
lead: Trace how an incoming HTTP request travels from the network socket through middleware, route dispatch, and response serialization.
---

## Lifecycle Stages

1. **Socket Accept:** Vert.x 5 Netty event loop (Java), `uWebSockets.js` C++ event loop (Node.js), or Zig `Bun.serve()` (Bun/Bun AOT) parses the HTTP request.
2. **Scope Binding:** Seroni creates an immutable per-request scope (`ScopedValue` on a fresh virtual thread in Java 27; `AsyncLocalStorage` frame in TypeScript) containing the `Application`, all registered `ServiceKey` services, a fresh `Context` bag, and a unique `request_id`.
3. **Global Middleware:** Production middleware runs in registration order (`TrustProxies`, `TrustHosts`, `HandleCors`, `MaintenanceMode`, `SecurityHeaders`, `TracingMiddleware`).
4. **Route Matching:** The precompiled `RouteTable` matches method + URI + parameter constraints (`whereNumber`, `whereUuid`, etc.), returning `405 Method Not Allowed` with an `Allow` header if the path matches another method, or falling back to a registered fallback handler (root fallbacks never swallow `/api/*`).
5. **Route Middleware & Handler:** Route-group and per-route middleware (`web`, `api`, `passport`, `throttle:60,1`, `scopes:...`) wrap the handler.
6. **Exception Rendering:** Any `ValidationException` renders HTTP `422` (`{ message, errors }`), `OptimisticLockException` renders HTTP `409`, and `HttpException` renders its exact status and headers — in JSON when `wantsJson()` is true, or HTML otherwise.
7. **Structured Access Log & Cleanup:** Request duration and `Context` fields are emitted once, and the scope exits cleanly with zero thread-local leakage.
