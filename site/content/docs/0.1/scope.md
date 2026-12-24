---
title: Service Scope & Context
lead: Zero reflection, zero DI container — bind strongly typed services with ServiceKey on Java 27 ScopedValue and TypeScript AsyncLocalStorage, and propagate structured Context across logs, queues, HTTP calls, and async tasks.
---

## Why `ServiceKey` Instead of a DI Container?

Reflection-based dependency injection containers slow cold starts, obscure dependency graphs until runtime, and complicate GraalVM native images and AOT bundles. Tarva binds services explicitly in `bootstrap/App` using strongly typed `ServiceKey<T>` handles backed by:

- **Java 27:** Immutable `ScopedValue` bindings assembled into a `ScopedValue.Carrier` on `Application` (zero `ThreadLocal` leaks on virtual threads, constant-time reads).
- **TypeScript:** A `ScopeFrame` stored in Node.js / Bun `AsyncLocalStorage` (`SCOPE`), preserving bindings cleanly across every `await`, `Promise.all`, and stream callback.

:::tabs
```java Java 27
import dev.tarva.foundation.Application;
import dev.tarva.foundation.Current;
import dev.tarva.foundation.ServiceKey;

public static final ServiceKey<BillingService> BILLING = ServiceKey.create("app.billing");

var app = Application.configure(env)
    .withServices(Database.KEY, Database::boot)
    .withServices(BILLING, ctx -> new BillingService(ctx.config().require("STRIPE_KEY")))
    .build();

// Anywhere inside a request, console command, queue job, or app.call(...):
BillingService billing = BILLING.get();
boolean bound = BILLING.isBound();

// Inspect the active application and request:
String appName = Current.app().name();
String requestId = Current.requestId();
Request req = Current.request();
```
```ts TypeScript
import { Application, Current, ServiceKey } from "@tarvajs/core";

export const BILLING = ServiceKey.create<BillingService>("app.billing");

const app = Application.configure(env)
  .withServices(DB_KEY, () => new DatabaseManager(db))
  .withServices(BILLING, (ctx) => new BillingService(ctx.config.require("STRIPE_KEY")))
  .build();

// Anywhere inside a request, queue job, or app.call(...):
const billing = BILLING.get(); // or Current.service(BILLING)
const bound = BILLING.isBound();

// Inspect the active application and request:
const appName = Current.app().name;
const requestId = Current.requestId();
const req = Current.request();
```
:::

### Request Attributes & Manual Scopes

Both runtimes expose per-request attribute storage via `Current.requestAttribute(key)` and `Current.setRequestAttribute(key, value)` (automatically discarded when the request finishes). Outside an HTTP request (such as in tests, workers, or standalone scripts), enter the application's service scope explicitly with `app.call(...)` (or `app.run(...)` in Java):

:::tabs
```java Java 27
int total = app.call(() -> BILLING.get().syncInvoices());
app.run(() -> BILLING.get().pruneExpired());
```
```ts TypeScript
const total = await app.call(() => BILLING.get().syncInvoices());
```
:::

## Ambient `Context` (Visible & Hidden)

`Context` stores request- and job-scoped key-value pairs (plus append-only stacks via `push`) in a per-scope `ContextStore` (Java) or `ContextBag` (TypeScript):

- **Visible entries** (`add`, `push`) are readable anywhere in the scope and **automatically attached to every structured log line**.
- **Hidden entries** (`addHidden`) stay **out of logs** while remaining accessible via `getHidden(...)` and still propagating into dispatched queue jobs (ideal for sensitive audit IDs, internal routing metadata, or impersonation actors).

:::tabs
```java Java 27
import dev.tarva.context.Context;

// Inside a request or Context.scope(...):
Context.add("tenant_id", principal.tenantId());
Context.add(Map.of("region", "eu-west", "plan", "enterprise"));
Context.addIf("correlation_id", incomingId);   // only sets if key is absent
Context.push("breadcrumbs", "checkout.started", "payment.authorized");

// Sensitive metadata — propagates to jobs, omitted from structured logs:
Context.addHidden("impersonator_id", adminId);
Context.addHiddenIf("actor_ip", req.ip());

// Reading & filtering:
String tenantId = Context.get("tenant_id", String.class);
Object admin = Context.getHidden("impersonator_id");
Map<String, Object> subset = Context.only("tenant_id", "region");
Map<String, Object> filtered = Context.except("breadcrumbs");

// Removing keys:
Context.forget("breadcrumbs");
Context.forgetHidden("impersonator_id");
```
```ts TypeScript
import { Context } from "@tarvajs/core";

// Inside a request or app.call(...):
Context.add("tenant_id", principal.tenantId);
Context.add("region", "eu-west");
Context.push("breadcrumbs", "checkout.started", "payment.authorized");

// Sensitive metadata — propagates to jobs, omitted from structured logs:
Context.addHidden("impersonator_id", adminId);

// Reading:
const tenantId = Context.get<string>("tenant_id");
const admin = Context.getHidden<string>("impersonator_id");
const visible = Context.all();       // includes stacks as arrays
const hidden = Context.allHidden();

// Removing a key (clears from visible, hidden, and stacks):
Context.forget("breadcrumbs");
```
:::

Outside an HTTP request on Java, wrap commands, background scripts, or unit tests in `Context.scope(() -> ...)` to bind a fresh isolated `ContextStore` via `ScopedValue` (you can also pre-seed visible and hidden maps with `Context.scope(visible, hidden, () -> ...)`). On TypeScript, `app.call(...)` creates a fresh `ContextBag` automatically inside `SCOPE`.

## Automatic Propagation Across Subsystems

Because `Context` and `ServiceKey` bindings live in `ScopedValue` / `AsyncLocalStorage`, Tarva propagates them automatically across the entire stack without passing context parameters through every method signature:

### 1. Structured Logs

- **Java (`tarva-logging`):** `LogWriter` reads `Context.all()` on every SLF4J log event and emits all visible keys alongside event key-value pairs. Hidden entries are never written.
- **TypeScript (`@tarvajs/core`):** `Logger` merges `{ ...Context.all(), ...fields }` into every structured log entry, omitting `ContextBag.hidden`.

### 2. Queued Jobs

- **Java (`dev.tarva.queue`):** When a job is dispatched, `JobEnvelope` snapshots both `Context.all()` and `Context.allHidden()` (along with the active W3C `traceparent`). When `QueueWorker` executes the job, it opens `Context.scope(visible, hidden, ...)` and updates `trace_id` / `span_id` for the child span.
- **TypeScript (`@tarvajs/async`):** `Queue` captures `{ visible: Context.all(), hidden: Context.allHidden() }` on enqueue and rehydrates both visible and hidden entries into the worker's `ContextBag` before invoking the job handler.

### 3. Outbound HTTP Client

- **Java (`dev.tarva.httpclient`):** `PendingRequest` and `HttpPool` read `Tracer.currentContext()` and inject a W3C `traceparent` header automatically unless you explicitly provide one. `Http.pool(...)` also re-binds the caller's `Application`, `HttpFake`, and `TraceContext` on every pooled virtual thread.
- **TypeScript (`@tarvajs/core`):** `PendingRequest` reads `Context.get("trace_id")` and `Context.get("span_id")` to inject `traceparent` automatically on every outbound `fetch` call.

### 4. Async Tasks & Concurrency

In TypeScript, `Promise.all`, `async`/`await`, `Datastar.stream`, and `Http.pool` inherit the active `SCOPE` (`AsyncLocalStorage`) automatically.

In Java 27, plain `Thread` / `ExecutorService` submissions do not inherit `ScopedValue` bindings automatically—use `dev.tarva.foundation.Tasks` or `ScopeSnapshot` so child threads inherit your `Application`, `ServiceKey` bindings, and `RequestScope` / `Context` cleanly:

```java Java 27
import dev.tarva.foundation.ScopeSnapshot;
import dev.tarva.foundation.Tasks;

// 1. Virtual-thread I/O fan-out (inherits app, services, request, and Context; fails fast):
List<String> results = Tasks.all(
    () -> Http.get("https://api.example.com/a").text(),
    () -> Http.get("https://api.example.com/b").text());

// 2. CPU-heavy work on the bounded platform CPU pool (inherits app, services, request):
byte[] pdf = Tasks.compute(() -> renderPdfReport(invoice));

// 3. Fire-and-forget post-response task (inherits app & services, drops request body):
Tasks.background(() -> auditService.recordAsync(eventId));

// 4. Manual propagation into a custom executor via ScopeSnapshot:
ScopeSnapshot snapshot = ScopeSnapshot.capture(true); // true = include RequestScope & Context
customExecutor.submit(() -> snapshot.call(() -> BILLING.get().reconcile()));
```

`ContextStore` uses thread-safe collections internally so concurrent virtual threads inside `Tasks.all(...)` can safely read and append context entries.

## Swapping Services in Tests (`app.swap`)

Replace any bound service inside a test without restarting the application or leaking fakes to other tests. In Java, `app.swap(key, fake)` returns an `AutoCloseable` `ServiceSwap`; in TypeScript, `app.swap(key, fake)` returns a restore function:

:::tabs
```java Java 27
import dev.tarva.foundation.ServiceSwap;

@Test
void chargesCustomerUsingFakeBilling() {
    FakeBillingService fake = new FakeBillingService();

    try (ServiceSwap _ = app.swap(BILLING, fake)) {
        TestClient.of(app)
            .post("/checkout", Map.of("plan", "pro"))
            .assertOk();
    } // Original BILLING binding is restored automatically here.

    assertThat(fake.chargedPlans()).containsExactly("pro");
}
```
```ts TypeScript
import { expect, test } from "bun:test";

test("charges customer using fake billing", async () => {
  const fake = new FakeBillingService();
  const restore = app.swap(BILLING, fake);
  try {
    (await TestClient.of(app).postJson("/checkout", { plan: "pro" })).assertOk();
  } finally {
    restore(); // Original BILLING binding is restored automatically.
  }

  expect(fake.chargedPlans).toEqual(["pro"]);
});
```
:::
