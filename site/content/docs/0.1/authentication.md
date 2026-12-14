---
title: Authentication & Principals
lead: Separate B2C Customers, B2B Workforce (Entra ID / OIDC), and M2M Application Identities with compiler-checked sealed principals.
---

## The Sealed `Principal` Hierarchy

Instead of cramming end-users, internal employees, and service-to-service API tokens into a single `users` table, Seroni models identity as a **sealed union** of three distinct principal types:

| Principal | Audience | Typical Source |
|---|---|---|
| `CustomerPrincipal` | B2C end-users | Password / Session / Social OAuth / PAT |
| `WorkforcePrincipal` | B2B employees & admins | Enterprise OIDC (Microsoft Entra ID) with `tenantId` & `roles` |
| `ApplicationPrincipal` | M2M backend services | `ApplicationIdentityService` + Passport `client_credentials` |

:::tabs
```java Java 27
Principal principal = Auth.require();
String label = switch (principal) {
    case CustomerPrincipal c -> "customer:" + c.email();
    case WorkforcePrincipal w -> "workforce:" + w.tenantId() + "/" + w.email();
    case ApplicationPrincipal a -> "app:" + a.clientId();
};
```
```ts TypeScript
const principal = Auth.require();
switch (principal.kind) {
  case "customer":    return `customer:${principal.email}`;
  case "workforce":   return `workforce:${principal.tenantId}/${principal.email}`;
  case "application": return `app:${principal.clientId}`;
}
```
:::

## M2M Application Identities & Dual-Secret Rotation

`ApplicationIdentityService` (persisted via `DatabaseApplicationIdentityStore`) supports **zero-downtime dual-secret rotation**: rotating creates a new primary secret while preserving the previous secret for a configurable grace window, and **refuses a second rotation with HTTP `409` until the operator explicitly revokes the old secret**.

```ts
const { identity, clientSecret: s1 } = await appIds.create({
  name: "Billing Sync Worker",
  scopes: ["invoices:read", "invoices:write"],
});
const { newClientSecret: s2 } = await appIds.rotateSecret(identity.clientId, 86_400);
// Both s1 and s2 authenticate cleanly during rollout
await appIds.revokePreviousSecret(identity.clientId); // s1 now rejected
```
