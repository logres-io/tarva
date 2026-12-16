---
title: Service Scope & Context
lead: Zero reflection, zero DI container — bind strongly typed services with ServiceKey and enrich every log and background job with Context.
---

## Why No Dependency Injection Container?

Reflection-based DI containers slow startup, break GraalVM native images, and hide dependency graphs until runtime. Tarva binds services explicitly in `bootstrap/App` using typed `ServiceKey<T>` handles backed by Java 27 `ScopedValue` and Node/Bun `AsyncLocalStorage`.

:::tabs
```java Java 27
public static final ServiceKey<BillingService> BILLING = ServiceKey.create("app.billing");

var app = Application.configure(env)
    .withServices(Database.KEY, Database::boot)
    .withServices(BILLING, ctx -> new BillingService(ctx.config().require("STRIPE_KEY")))
    .build();

// Anywhere inside a request, job, or app.call(...):
BillingService billing = BILLING.get();
```
```ts TypeScript
export const BILLING = ServiceKey.create<BillingService>("app.billing");

const app = Application.configure(env)
  .withServices(DB_KEY, () => new DatabaseManager(db))
  .withServices(BILLING, (ctx) => new BillingService(ctx.config.require("STRIPE_KEY")))
  .build();

// Anywhere inside a request, job, or app.call(...):
const billing = BILLING.get(); // or Current.service(BILLING)
```
:::

## Ambient Context

`Context` stores request-scoped key-value pairs that are **automatically included in every structured log line** and **automatically serialized into dispatched Queue jobs**. Use `addHidden()` for sensitive fields that should propagate to jobs without appearing in logs.

:::tabs
```java Java 27
Context.add("tenant_id", principal.tenantId());
Context.addHidden("impersonator_id", adminId);
Context.push("breadcrumbs", "checkout.started");
```
```ts TypeScript
Context.add("tenant_id", principal.tenantId);
Context.addHidden("impersonator_id", adminId);
Context.push("breadcrumbs", "checkout.started");
```
:::

## Swapping Services in Tests

Replace any service cleanly inside a test scope with `app.swap(key, fake)` — automatically restored when the scope finishes.
