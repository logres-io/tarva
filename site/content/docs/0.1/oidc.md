---
title: Enterprise OIDC (Entra ID)
lead: Dedicated B2B OpenID Connect authentication for Microsoft Entra ID single-tenant, multi-tenant allowlists, and generic enterprise IdPs.
---

## Deliberately Separate from Social Login

Consumer OAuth (`GitHub`, `Google`) issues `CustomerPrincipal`s. Enterprise SSO (`dev.seroni.oidc` / `OidcProvider`) is intentionally separate and produces strongly typed **`WorkforcePrincipal`**s carrying verified `tenantId`, `issuer`, and `roles` claims.

## Microsoft Entra ID Single-Tenant & Multi-Tenant

In multi-tenant mode, Seroni **requires** an explicit `allowedTenantIds` allowlist and verifies both the cryptographic JWKS signature (`RS256`, `ES256`, `EdDSA`, or `ML-DSA-*`) and the `tid` claim:

:::tabs
```java Java 27
OidcProvider entra = OidcProvider.entraMultiTenant(
    clientId, redirectUri, Set.of("tenant-acme-001", "tenant-globex-002"));

WorkforcePrincipal user = entra.verifyIdToken(idToken, expectedNonce);
```
```ts TypeScript
const entra = OidcProvider.entraMultiTenant({
  clientId: "seroni-b2b-client",
  redirectUri: "https://app.seroni.dev/oidc/callback",
  allowedTenantIds: ["tenant-acme-001", "tenant-globex-002"],
});

const workforce = entra.verifyIdToken(idToken, expectedNonce);
```
:::

## Zero-Network Testing with `OidcFake`

Use `OidcFake` to register deterministic authorization codes mapped directly to `WorkforcePrincipal` fixtures in integration tests.
