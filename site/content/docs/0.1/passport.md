---
title: Seroni Passport
lead: Full OAuth 2.0 + Post-Quantum JWT/JWS server with PKCE S256, rotating refresh token reuse detection, PATs, and JWKS.
---

## Capabilities

Seroni Passport (`dev.seroni.passport` / `@seroni/security`) ships batteries-included OAuth 2.0 with post-quantum signing (`Ed25519+ML-DSA-65`, `ML-DSA-65`, or `Ed25519`) backed by `DatabasePassportStore`:
- **`client_credentials` grant** integrated directly with M2M `ApplicationIdentityService`
- **`authorization_code` + mandatory PKCE S256**
- **Rotating `refresh_token` grant** with automatic **reuse detection**: replaying any previously rotated refresh token revokes the entire token family immediately
- **JTI revocation** & **Personal Access Tokens** (`seroni_pat_...`, SHA-256 hashed at rest)
- **JWKS endpoint** publishing classical (`OKP`), post-quantum (`AKP`), and `HYBRID` public keys

:::tabs
```java Java 27
PassportServer passport = new PassportServer(
    "https://auth.seroni.dev", keyRing, new DatabasePassportStore(), appIdentityService);

router.get("/api/orders", Orders::index)
    .middleware(PassportGuard.of(passport), RequireScopes.of("orders:read"));
```
```ts TypeScript
const passport = new PassportServer({
  issuer: "https://auth.seroni.dev",
  keys: keyRing,
  store: new DatabasePassportStore(db),
  appIdentities,
});

router.get("/api/orders", Orders.index)
  .middleware(passportGuard(passport), requireScopes("orders:read"));
```
:::
