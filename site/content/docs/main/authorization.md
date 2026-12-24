---
title: Authorization, Gates & Policies
lead: Express clean, type-safe authorization checks with Abilities, Policies, Gates, custom denial responses, FormRequest authorization, and route-level scope middleware.
---

## Authorization Architecture

Tarva provides idiomatic authorization tailored to each language's type system while sharing the same HTTP semantics (`401 Unauthorized` when unauthenticated, `403 Forbidden` or `404 Not Found` when denied):

- **Java 27 (`dev.tarva.auth`):** Uses **compile-time typed `Ability<U>` and `GuestAbility<U>` functional interfaces**, rich **`AuthResponse`** decisions (custom messages, `404` masking via `denyAsNotFound()`, custom HTTP status codes), and static **Policy classes** evaluated via `Auth.authorize(...)`, `Auth.can(...)`, and `Auth.cannot(...)`.
- **TypeScript (`@tarvajs/security`):** Uses a fluent **`Gate`** registry supporting named abilities, **`before(...)` / `after(...)` hooks**, and async checks evaluated via `gate.authorize(...)`, `gate.allows(...)`, `gate.denies(...)`, `gate.any(...)`, and `gate.none(...)`.

## Defining Abilities & Gates

In Java 27, an `Ability<U>` is a functional interface `(U user) -> AuthResponse`. Guests are denied automatically with `403` before the lambda runs, so `user` is guaranteed non-null. Use `GuestAbility<U>` when unauthenticated callers may also be permitted (for example, viewing public records).

In TypeScript, register named abilities on a `Gate` instance. Each ability callback receives the active `Principal` (from `Auth.principal()`) followed by any resource arguments and may be synchronous or `async`.

:::tabs
```java Java 27
import dev.tarva.auth.Ability;
import dev.tarva.auth.Auth;
import dev.tarva.auth.AuthResponse;
import dev.tarva.auth.GuestAbility;
import dev.tarva.identity.Principal;
import dev.tarva.identity.WorkforcePrincipal;

Ability<Principal> approveInvoice = principal ->
    principal instanceof WorkforcePrincipal w
        && w.tenantId().equals(invoice.tenantId())
        && w.hasRole("Approver")
        ? AuthResponse.allow()
        : AuthResponse.deny("Only approvers in the invoice's tenant may approve it.");

// Throws HttpException (403) when denied:
Auth.authorize(Principal.class, approveInvoice);

// Boolean checks without throwing:
if (Auth.can(Principal.class, approveInvoice)) {
    // ...
}
if (Auth.cannot(Principal.class, approveInvoice)) {
    // ...
}

// Guest-aware ability (receives null when unauthenticated):
GuestAbility<Principal> viewArticle = principal ->
    article.published() || (principal != null && principal.principalId().equals(article.authorId()))
        ? AuthResponse.allow()
        : AuthResponse.denyAsNotFound();

Auth.authorizeGuest(Principal.class, viewArticle);
```
```ts TypeScript
import { Gate, type Principal } from "@tarvajs/security";

const gate = new Gate()
  .define("approve-invoice", (principal: Principal, invoice: unknown) => {
    const inv = invoice as Invoice;
    return (
      principal.kind === "workforce" &&
      principal.tenantId === inv.tenantId &&
      principal.roles.includes("Approver")
    );
  })
  .define("view-invoice", async (principal: Principal, invoice: unknown) => {
    const inv = invoice as Invoice;
    return principal.kind === "workforce" && principal.tenantId === inv.tenantId;
  });

// Throws 403 Forbidden on deny:
await gate.authorize("approve-invoice", invoice);

// Boolean checks:
const canApprove   = await gate.allows("approve-invoice", invoice);
const isDenied     = await gate.denies("approve-invoice", invoice);
const isAlsoDenied = await gate.cannot("approve-invoice", invoice);

// Multi-ability checks:
const canTouch = await gate.any(["approve-invoice", "view-invoice"], invoice);
const noAccess = await gate.none(["approve-invoice", "view-invoice"], invoice);
```
:::

## `before` & `after` Hooks (Super-Admin Overrides & Auditing)

In TypeScript, `Gate.before(...)` runs before any ability check: returning `true` or `false` short-circuits the ability, while returning `undefined` falls through to the defined ability. `Gate.after(...)` runs after every check (receiving the computed boolean result) and can audit decisions or override the final verdict.

In Java 27, compose reusable super-admin checks directly in your policy base helper so every ability benefits from compile-time type safety with zero stringly-typed ability names.

:::tabs
```java Java 27
import dev.tarva.auth.Ability;
import dev.tarva.auth.AuthResponse;
import dev.tarva.identity.Principal;
import dev.tarva.identity.WorkforcePrincipal;

public final class Policies {
    private Policies() {}

    /// Grants SuperAdmins unconditional access before delegating to the specific check.
    public static Ability<Principal> withSuperAdmin(Ability<Principal> check) {
        return principal -> {
            if (principal instanceof WorkforcePrincipal w && w.hasRole("SuperAdmin")) {
                return AuthResponse.allow();
            }
            return check.decide(principal);
        };
    }
}
```
```ts TypeScript
import { Gate } from "@tarvajs/security";

const gate = new Gate()
  // Runs before every ability; return true/false to short-circuit, undefined to fall through:
  .before((principal, ability) => {
    if (principal.kind === "workforce" && principal.roles.includes("SuperAdmin")) {
      return true;
    }
    return undefined;
  })
  // Runs after every ability; great for audit logging or final overrides:
  .after((principal, ability, allowed) => {
    if (!allowed) {
      auditLog.recordDenial(principal.id, ability);
    }
    return undefined;
  })
  .define("delete-tenant", (principal) =>
    principal.kind === "workforce" && principal.roles.includes("Owner"),
  );
```
:::

## Policies

Organize resource-specific authorization rules into dedicated Policy classes. In Java 27, scaffold a policy with the CLI:

```bash
tarva make:policy InvoicePolicy --model=Invoice
```

Each policy method takes the domain model and returns a typed `Ability<Principal>` (Java) or evaluates against `Principal` (TypeScript):

:::tabs
```java Java 27
import dev.tarva.auth.Ability;
import dev.tarva.auth.Auth;
import dev.tarva.auth.AuthResponse;
import dev.tarva.identity.ApplicationPrincipal;
import dev.tarva.identity.CustomerPrincipal;
import dev.tarva.identity.Principal;
import dev.tarva.identity.WorkforcePrincipal;

public final class InvoicePolicy {
    private InvoicePolicy() {}

    public static Ability<Principal> view(Invoice invoice) {
        return Policies.withSuperAdmin(principal -> switch (principal) {
            case CustomerPrincipal c -> c.principalId().equals(invoice.customerId())
                ? AuthResponse.allow()
                : AuthResponse.denyAsNotFound();
            case WorkforcePrincipal w -> w.tenantId().equals(invoice.tenantId())
                ? AuthResponse.allow()
                : AuthResponse.denyAsNotFound();
            case ApplicationPrincipal a -> a.hasScope("invoices:read")
                ? AuthResponse.allow()
                : AuthResponse.deny("Missing invoices:read scope.");
        });
    }

    public static Ability<Principal> approve(Invoice invoice) {
        return Policies.withSuperAdmin(principal -> {
            if (invoice.isLocked()) {
                return AuthResponse.deny("Locked invoices cannot be approved.");
            }
            return principal instanceof WorkforcePrincipal w
                && w.tenantId().equals(invoice.tenantId())
                && w.hasRole("FinanceApprover")
                ? AuthResponse.allow()
                : AuthResponse.deny("FinanceApprover role required.");
        });
    }
}

// Usage in a controller:
Invoice invoice = invoices.findOrFail(req.param("id"));
Auth.authorize(Principal.class, InvoicePolicy.approve(invoice));
```
```ts TypeScript
import { HttpException } from "@tarvajs/core";
import { Auth, type Principal } from "@tarvajs/security";

export const InvoicePolicy = {
  canView(principal: Principal, invoice: Invoice): boolean {
    switch (principal.kind) {
      case "customer":
        return principal.id === invoice.customerId;
      case "workforce":
        return principal.tenantId === invoice.tenantId;
      case "application":
        return principal.scopes.includes("invoices:read") || principal.scopes.includes("*");
    }
  },

  canApprove(principal: Principal, invoice: Invoice): boolean {
    if (invoice.locked) return false;
    return (
      principal.kind === "workforce" &&
      principal.tenantId === invoice.tenantId &&
      principal.roles.includes("FinanceApprover")
    );
  },
};

// Register policy methods on a Gate or invoke directly:
gate
  .define("invoice:view", (p, inv) => InvoicePolicy.canView(p, inv as Invoice))
  .define("invoice:approve", (p, inv) => InvoicePolicy.canApprove(p, inv as Invoice));

// Usage in a handler:
const invoice = await invoices.findOrFail(req.param("id"));
if (!InvoicePolicy.canView(Auth.require(), invoice)) {
  throw HttpException.notFound();
}
```
:::

## Custom Denial Responses (`AuthResponse`)

In Java 27, `AuthResponse` gives you fine-grained control over both the HTTP status code and the error message returned when authorization fails:

| Factory Method | HTTP Status | Default Message | Use Case |
|---|---|---|---|
| `AuthResponse.allow()` | `200` | — | Permit the action |
| `AuthResponse.allow(boolean)` | `200` / `403` | `"This action is unauthorized."` | Concise boolean condition |
| `AuthResponse.deny()` | `403` | `"This action is unauthorized."` | Standard denial |
| `AuthResponse.deny(String)` | `403` | Custom message | Explain why access was denied |
| `AuthResponse.denyAsNotFound()` | `404` | `"Not Found"` | Prevent existence probing across tenants |
| `AuthResponse.denyWithStatus(int)` | Custom | Status default | Custom status (e.g. `401`, `404`) |
| `AuthResponse.denyWithStatus(int, String)` | Custom | Custom message | Custom status + custom message |

```java
// Mask cross-tenant records as 404 Not Found so attackers cannot enumerate IDs:
Ability<Principal> viewSecret = principal ->
    principal.tenantId() != null && principal.tenantId().equals(secret.tenantId())
        ? AuthResponse.allow()
        : AuthResponse.denyAsNotFound();

// Inspect the full AuthResponse before throwing:
AuthResponse decision = Auth.checkAbility(Principal.class, viewSecret);
if (!decision.allowed()) {
    LOG.info("Denied with status {}: {}", decision.status(), decision.message());
}
decision.ensureAllowed(); // throws HttpException(decision.status(), decision.message())
```

:::note TypeScript Custom Status & Messages
In TypeScript, `gate.authorize(ability, ...args)` always throws `403 Forbidden` with ``Not authorized for ability "${ability}".`` When you need a custom status code (such as `404` for cross-tenant masking) or custom denial message, check `await gate.denies(...)` and throw `HttpException.notFound()` or `HttpException.forbidden("custom message")`.
:::

## FormRequest Authorization

Both runtimes let you pair authorization directly with input validation so unauthorized payloads are rejected **before** validation rules run:

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.identity.Principal;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rules;

import static dev.tarva.validation.Rule.*;

@Input
public record ApproveInvoiceRequest(String invoiceId, String note) implements FormRequest {
    @Override
    public Authorization authorize() {
        Invoice invoice = InvoiceRepo.KEY.get().findOrFail(invoiceId);
        // Bridges AuthResponse directly to FormRequest's Authorization:
        return Auth.checkAbility(Principal.class, InvoicePolicy.approve(invoice))
            .toValidationAuthorization();
    }

    @Override
    public Rules rules() {
        return Rules.of(
            field(ApproveInvoiceRequest_.INVOICE_ID, required()),
            field(ApproveInvoiceRequest_.NOTE, max(500)));
    }
}
```
```ts TypeScript
import { defineFormRequest, Rules } from "@tarvajs/security";

const ApproveInvoiceRequest = defineFormRequest({
  async authorize(req) {
    const invoice = await invoices.findOrFail(req.param("id"));
    return gate.allows("invoice:approve", invoice);
  },
  rules: {
    note: Rules.string({ max: 500 }),
  },
});

router.post("/invoices/:id/approve", async (req) => {
  const data = await ApproveInvoiceRequest.validate(req); // 403 if authorize() returns false
  return approveInvoice(req.param("id"), data.note);
});
```
:::

## Route Middleware Authorization & Scope Enforcement

Enforce OAuth / Personal Access Token scopes directly on routes with `RequireScopes` (Java) or `requireScopes(...)` (TypeScript). Both return `401 Unauthorized` when unauthenticated and `403 Forbidden` when scopes are missing, and both treat the wildcard scope `"*"` as matching any scope.

- **Java 27 (`dev.tarva.passport.RequireScopes`):** Provides both `RequireScopes.all("a", "b")` (caller must hold *every* listed scope) and `RequireScopes.any("a", "b")` (caller must hold *at least one*).
- **TypeScript (`requireScopes` in `@tarvajs/security`):** Requires the caller to hold *every* listed scope.

:::tabs
```java Java 27
import dev.tarva.http.Middleware;
import dev.tarva.identity.Principal;
import dev.tarva.passport.PassportGuard;
import dev.tarva.passport.RequireScopes;

// Enforce ALL listed scopes:
router.post("/api/invoices", Invoices::store)
    .middleware(PassportGuard.of(passport), RequireScopes.all("invoices:write"));

// Enforce ANY of the listed scopes:
router.get("/api/invoices", Invoices::index)
    .middleware(PassportGuard.of(passport), RequireScopes.any("invoices:read", "invoices:admin"));

// Custom route middleware wrapping a policy check:
Middleware requireFinanceRole = (req, next) -> {
    Auth.authorize(Principal.class, p ->
        p.hasRole("Finance") ? AuthResponse.allow() : AuthResponse.deny("Finance role required."));
    return next.handle(req);
};
```
```ts TypeScript
import type { Middleware } from "@tarvajs/core";
import { passportGuard, requireScopes } from "@tarvajs/security";

// Enforce all listed scopes:
router.post("/api/invoices", Invoices.store)
  .middleware(passportGuard(passport), requireScopes("invoices:write"));

// Reusable middleware wrapping a Gate check:
function can(ability: string): Middleware {
  return async (req, next) => {
    await gate.authorize(ability);
    return next(req);
  };
}

router.delete("/api/tenants/:id", Tenants.destroy)
  .middleware(passportGuard(passport), can("delete-tenant"));
```
:::

## Testing Gates & Policies

Test authorization at two layers: fast unit tests directly against your Policy or Gate, and HTTP integration tests using `TestClient.actingAs(...)`.

:::tabs
```java Java 27
import dev.tarva.auth.AuthResponse;
import dev.tarva.identity.WorkforcePrincipal;
import dev.tarva.testing.TestClient;
import java.util.Map;
import java.util.Set;

var acmeApprover = new WorkforcePrincipal(
    "wf_1", "tenant-acme", "entra", "oid-1", "sara@acme.com", "Sara",
    true, Set.of(), Set.of("FinanceApprover"), Map.of());

var otherTenant = new WorkforcePrincipal(
    "wf_2", "tenant-globex", "entra", "oid-2", "bob@globex.com", "Bob",
    true, Set.of(), Set.of("FinanceApprover"), Map.of());

// 1. Direct policy unit tests:
assertTrue(InvoicePolicy.approve(acmeInvoice).decide(acmeApprover).allowed());
AuthResponse denied = InvoicePolicy.view(acmeInvoice).decide(otherTenant);
assertFalse(denied.allowed());
assertEquals(404, denied.status());

// 2. End-to-end HTTP assertions:
TestClient http = TestClient.of(app);
http.actingAs(acmeApprover).postJson("/api/invoices/" + acmeInvoice.id() + "/approve", Map.of())
    .assertOk();
http.actingAs(otherTenant).getJson("/api/invoices/" + acmeInvoice.id())
    .assertNotFound();
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";
import type { WorkforcePrincipal } from "@tarvajs/security";

const acmeApprover: WorkforcePrincipal = {
  kind: "workforce",
  id: "wf_1",
  email: "sara@acme.com",
  tenantId: "tenant-acme",
  issuer: "https://login.microsoftonline.com/tenant-acme/v2.0",
  roles: ["FinanceApprover"],
  scopes: [],
};

const otherTenant: WorkforcePrincipal = {
  ...acmeApprover,
  id: "wf_2",
  email: "bob@globex.com",
  tenantId: "tenant-globex",
};

// 1. Direct policy / gate tests:
expect(InvoicePolicy.canApprove(acmeApprover, acmeInvoice)).toBe(true);
expect(InvoicePolicy.canView(otherTenant, acmeInvoice)).toBe(false);

// 2. End-to-end HTTP assertions:
const http = TestClient.of(app);
(await http.actingAs(acmeApprover).postJson(`/api/invoices/${acmeInvoice.id}/approve`, {}))
  .assertOk();
(await http.actingAs(otherTenant).getJson(`/api/invoices/${acmeInvoice.id}`))
  .assertNotFound();
```
:::
