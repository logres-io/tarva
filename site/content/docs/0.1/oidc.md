---
title: Enterprise OIDC (Entra ID)
lead: Dedicated B2B OpenID Connect authentication for Microsoft Entra ID single-tenant, multi-tenant allowlists, and generic enterprise IdPs.
---

## Deliberately Separate from Social Login

Consumer OAuth (`GitHub`, `Google`) issues `CustomerPrincipal`s. Enterprise SSO (`dev.tarva.oidc` / `OidcProvider`) is intentionally separate and produces strongly typed **`WorkforcePrincipal`**s carrying verified `tenantId`, `issuer`, and `roles` claims.

## Microsoft Entra ID Single-Tenant & Multi-Tenant

In multi-tenant mode, Tarva **requires** an explicit `allowedTenantIds` allowlist and verifies both the cryptographic JWKS signature (`RS256`, `ES256`, `EdDSA`, or `ML-DSA-*`) and the `tid` claim:

:::tabs
```java Java 27
var entra = OidcProvider.entraMultiTenant(
    clientId, redirectUri, Set.of("tenant-acme-001", "tenant-globex-002"));

WorkforcePrincipal user = entra.verifyIdToken(idToken, expectedNonce);
```
```ts TypeScript
const entra = OidcProvider.entraMultiTenant({
  clientId: "tarva-b2b-client",
  redirectUri: "https://app.tarva.dev/oidc/callback",
  allowedTenantIds: ["tenant-acme-001", "tenant-globex-002"],
});

const workforce = entra.verifyIdToken(idToken, expectedNonce);
```
:::

## Login State & Multi-Domain Resilience

Both `dev.tarva.oidc.OidcManager` and `dev.tarva.oauth.OAuthDriver` guard browser sign-in callbacks against multi-domain host mismatches and multi-tab races:

- **Canonical callback-host redirect:** if `redirect()` is called on a request whose host (`X-Forwarded-Host` or `Host`) differs from the provider's configured `redirectUri` host, Tarva returns a `302` (`Cache-Control: no-store`) to the same path and query on the callback host before creating or storing state, so the session cookie is always written on the host that receives the callback.
- **Per-attempt state map with TTL:** states are stored per attempt in a capped session map (`_tarva_oidc_states` / `_oauth_states`, max 10 concurrent attempts, 15-minute TTL) instead of a single session slot.
- **Non-destructive mismatch & machine-readable error codes:** stale or foreign callbacks leave other in-flight attempts intact, log host and session-authentication context without raw state values, and expose `errorCode()` on `OidcException` / `OAuthException` (`state_mismatch`, `session_expired`, `provider_error`).

## Zero-Network Testing with `OidcFake`

Use `OidcFake` to register deterministic authorization codes mapped directly to `WorkforcePrincipal` fixtures in integration tests.
