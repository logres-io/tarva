---
title: Authorization & Gates
lead: Express clean, testable authorization checks using Gates, Policies, and route-level scope middleware.
---

## Defining Gates

:::tabs
```java Java 27
Gate.before((principal, ability) ->
    principal instanceof WorkforcePrincipal w && w.roles().contains("SuperAdmin") ? true : null);

Gate.define("approve-invoice", (principal, Invoice inv) ->
    principal instanceof WorkforcePrincipal w && w.tenantId().equals(inv.tenantId()));

Gate.authorize("approve-invoice", invoice); // throws 403 Forbidden on deny
```
```ts TypeScript
const gate = new Gate()
  .before((p) => (p.kind === "workforce" && p.roles.includes("SuperAdmin") ? true : undefined))
  .define("approve-invoice", (p, inv) => p.kind === "workforce" && p.tenantId === (inv as Invoice).tenantId);

await gate.authorize("approve-invoice", invoice); // throws 403 Forbidden on deny
```
:::

## Scope Enforcement

Enforce OAuth / PAT scopes directly on routes with `RequireScopes` (Java) or `requireScopes("invoices:write")` (TypeScript).
