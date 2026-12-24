---
title: Tarva Passport
lead: Batteries-included OAuth 2.0 + Post-Quantum JWT/JWS server with mandatory PKCE S256, rotating refresh tokens with reuse detection, Personal Access Tokens, and JWKS.
---

## Overview

Tarva Passport (`dev.tarva.passport.PassportManager` in Java 27, `PassportServer` in `@tarvajs/security`) is a first-party OAuth 2.0 authorization server and Personal Access Token system that natively understands Tarva's sealed `Principal` hierarchy and signs access tokens with classical (`Ed25519`), NIST FIPS 204 post-quantum (`ML-DSA-44`/`65`/`87`), or hybrid (`Ed25519+ML-DSA-65`) keys:

- **`client_credentials` grant** integrated directly with first-class M2M `ApplicationIdentityService` (supporting dual-secret rotation)
- **`authorization_code` grant with mandatory PKCE S256** (authorization codes are single-use and SHA-256 hashed at rest in Java)
- **Rotating `refresh_token` grant with replay detection:** presenting any previously rotated refresh token immediately revokes the **entire token family**
- **JTI revocation** for immediate access-token invalidation before natural expiry
- **Personal Access Tokens** (`tarva_pat_...`, SHA-256 hashed at rest) accepted by the same bearer guard
- **JWKS endpoint** (`/.well-known/jwks.json`) publishing `OKP`, `AKP`, and `HYBRID` public keys with strict `alg`/`kid` pinning to prevent algorithm-confusion attacks

## Setup, Signing Keys & Stores

Configure Passport with an issuer URL, a `SigningKeyRing` (see [Post-Quantum & Signed Exports](../post-quantum/)), a `PassportStore` (`DatabasePassportStore` for production, `MemoryPassportStore` for tests), and an optional `ApplicationIdentityService` for M2M `client_credentials`.

:::tabs
```java Java 27
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.crypto.pq.SigningKeyRing;
import dev.tarva.database.auth.DatabaseApplicationIdentityStore;
import dev.tarva.database.auth.DatabasePassportStore;
import dev.tarva.identity.ApplicationIdentityService;
import dev.tarva.passport.PassportManager;
import java.time.Duration;

// Create tables once during migration / boot:
DatabaseApplicationIdentityStore.createTable();
DatabasePassportStore.createTables();

SigningKeyPair signingKey = SigningKeyPair.generate(
    "passport-2026-01", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, clock);
SigningKeyRing keyRing = SigningKeyRing.of(signingKey);

var appIdentities = new ApplicationIdentityService(new DatabaseApplicationIdentityStore(), clock);
var passport = new PassportManager(
    "https://auth.tarva.dev",
    keyRing,
    new DatabasePassportStore(),
    appIdentities,
    clock,
    Duration.ofMinutes(15), // access token TTL
    Duration.ofDays(30));   // refresh token TTL

// Mount GET /.well-known/jwks.json and POST /oauth/token automatically:
passport.routes(router);
```
```ts TypeScript
import {
  ApplicationIdentityService,
  DatabaseApplicationIdentityStore,
  DatabasePassportStore,
  PassportServer,
  SigningKeyPair,
  SigningKeyRing,
} from "@tarvajs/security";

const appStore = new DatabaseApplicationIdentityStore(db);
await appStore.ensureTable();
const passportStore = new DatabasePassportStore(db);
await passportStore.ensureTables();

const keyRing = new SigningKeyRing(
  SigningKeyPair.generate("Ed25519+ML-DSA-65", "passport-2026-01"),
);

const passport = new PassportServer({
  issuer: "https://auth.tarva.dev",
  keys: keyRing,
  store: passportStore,
  appIdentities: new ApplicationIdentityService(appStore),
  accessTokenTtlSeconds: 900,       // 15 minutes (default)
  refreshTokenTtlSeconds: 2_592_000, // 30 days (default)
});

// Expose JWKS endpoint for downstream verifiers:
router.get("/.well-known/jwks.json", () => TarvaResponse.json(passport.jwks()));
```
:::

### Database Tables

| Store Implementation | Tables Created |
|---|---|
| Java `DatabasePassportStore.createTables()` | `oauth_auth_codes`, `oauth_refresh_tokens`, `oauth_revoked_jtis`, `personal_access_tokens` |
| TypeScript `new DatabasePassportStore(db).ensureTables()` | `passport_auth_codes`, `passport_refresh_tokens`, `passport_revoked_jtis`, `passport_personal_access_tokens` |

In Java 27, call `databasePassportStore.pruneExpiredRevokedJtis(clock.instant())` on a scheduled job to clean up expired revocation rows.

## OAuth 2.0 `client_credentials` Grant (M2M)

Machine-to-machine services authenticate with their `ApplicationPrincipal` `client_id` and `client_secret` (including grace-period rotated secrets) to obtain a short-lived signed access token scoped to the intersection of their authorized scopes and the requested scopes.

:::tabs
```java Java 27
import dev.tarva.passport.IssuedToken;
import java.util.Set;

// Programmatically (or via POST /oauth/token with grant_type=client_credentials):
IssuedToken token = passport.issueClientCredentialsToken(
    clientId,
    clientSecret,
    Set.of("invoices:read"));

String bearer = token.accessToken(); // compact JWS signed with Ed25519+ML-DSA-65
long ttl      = token.expiresIn();   // 900
String alg    = token.algorithm();   // "Ed25519+ML-DSA-65"
```
```ts TypeScript
const token = await passport.grantClientCredentials(
  clientId,
  clientSecret,
  ["invoices:read"],
);

// Returns { accessToken, tokenType: "Bearer", expiresIn, scopes }
const bearer = token.accessToken;
```
:::

In Java 27, `passport.routes(router)` wires `POST /oauth/token` accepting both `application/x-www-form-urlencoded` and `application/json` bodies for `client_credentials`, `authorization_code`, and `refresh_token`, returning `Cache-Control: no-store`.

## Authorization Code + Mandatory PKCE S256

Tarva Passport enforces **PKCE S256** on every `authorization_code` exchange—plain challenges and empty challenges are rejected. Authorization codes are single-use (default 5-minute TTL) and verified against `clientId`, `redirectUri`, and `SHA-256(codeVerifier)` in constant time.

:::tabs
```java Java 27
import dev.tarva.passport.IssuedToken;
import dev.tarva.passport.PassportManager;
import java.util.Set;

// Client computes PKCE S256 challenge from a high-entropy verifier:
String codeVerifier  = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
String codeChallenge = PassportManager.pkceS256(codeVerifier);

// 1. After user consents on your /oauth/authorize handler, issue the single-use code:
String code = passport.createAuthorizationCode(
    "spa-web-client",
    "https://app.example.com/callback",
    authenticatedPrincipal,
    Set.of("orders:read", "orders:write"),
    codeChallenge);

// 2. Client exchanges code + code_verifier for access + refresh tokens:
IssuedToken issued = passport.exchangeAuthorizationCode(
    "spa-web-client",
    "https://app.example.com/callback",
    code,
    codeVerifier);

String accessToken  = issued.accessToken();
String refreshToken = issued.refreshToken(); // tarva_rt_...
```
```ts TypeScript
import { createHash } from "node:crypto";

const codeVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
const codeChallenge = createHash("sha256").update(codeVerifier).digest("base64url");

// 1. Issue a single-use authorization code bound to the PKCE S256 challenge:
const code = await passport.createAuthorizationCode({
  clientId: "spa-web-client",
  redirectUri: "https://app.example.com/callback",
  principal: authenticatedPrincipal,
  scopes: ["orders:read", "orders:write"],
  codeChallenge,
  ttlSeconds: 300,
});

// 2. Exchange code + codeVerifier for access + rotating refresh tokens:
const { accessToken, refreshToken, expiresIn } = await passport.exchangeAuthorizationCode({
  code,
  clientId: "spa-web-client",
  redirectUri: "https://app.example.com/callback",
  codeVerifier,
});
```
:::

## Refresh Token Rotation & Replay Detection

Every refresh token belongs to a **token family** (`familyId`) and is stored as a SHA-256 hash. Each refresh marks the presented token as used/rotated and issues a brand-new refresh token in the same family.

If an attacker (or compromised device) replays an **already-used** refresh token, Passport immediately **revokes the entire token family** and rejects the request with `401 Unauthorized`—forcing the legitimate user to re-authenticate and terminating the attacker's session.

:::tabs
```java Java 27
// Normal rotation yields a fresh access token and a new refresh token:
IssuedToken rotated = passport.refresh(refreshToken1);
String refreshToken2 = rotated.refreshToken();

// Replaying refreshToken1 throws PassportException(401) AND revokes refreshToken2's family!
passport.refresh(refreshToken1); // -> 401 "refresh token reuse detected; token family revoked"
passport.refresh(refreshToken2); // -> 401 "invalid or revoked refresh token"
```
```ts TypeScript
// Normal rotation yields a fresh accessToken and new refreshToken:
const rotated = await passport.rotateRefreshToken(refreshToken1);
const refreshToken2 = rotated.refreshToken;

// Replaying refreshToken1 throws 401 AND revokes the entire token family (including refreshToken2):
await passport.rotateRefreshToken(refreshToken1); // -> 401 "Refresh token reuse detected..."
await passport.rotateRefreshToken(refreshToken2); // -> 401 "Refresh token revoked or expired."
```
:::

## Personal Access Tokens (PATs)

Issue long-lived, scoped Personal Access Tokens for CLI tools, scripts, and user integrations. Tokens carry the `tarva_pat_` prefix so `PassportGuard` recognizes them automatically alongside JWS access tokens, while only their SHA-256 hash is persisted.

:::tabs
```java Java 27
import dev.tarva.passport.IssuedPersonalAccessToken;
import java.time.Duration;
import java.util.Set;

// Plaintext format: tarva_pat_<ulid>_<secret> (returned once!)
IssuedPersonalAccessToken pat = passport.createPersonalAccessToken(
    customerPrincipal,
    "CI Deploy Token",
    Set.of("deployments:write"),
    Duration.ofDays(90)); // pass null for non-expiring

String plainToken = pat.plainTextToken();
String tokenId    = pat.token().id();

// Verify directly (also updates lastUsedAt) or let PassportGuard verify Bearer headers:
var record = passport.verifyPersonalAccessToken(plainToken);

// Revoke immediately by ID:
passport.revokePersonalAccessToken(tokenId);
```
```ts TypeScript
// Plaintext format: tarva_pat_<random> (returned once!)
const { id, plainTextToken } = await passport.createPersonalAccessToken(
  customerPrincipal,
  "CI Deploy Token",
  ["deployments:write"],
  90 * 86_400, // optional ttlSeconds; omit for non-expiring
);

// Verify via passport.verifyAccessToken(...) or passportGuard(passport):
const verified = await passport.verifyAccessToken(plainTextToken);

// Revoke immediately by ID:
await passport.revokePersonalAccessToken(id);
```
:::

## Protecting Routes with `PassportGuard` & `RequireScopes`

Mount `PassportGuard` to authenticate `Authorization: Bearer <token>` headers (accepting both signed Passport JWS tokens and `tarva_pat_...` Personal Access Tokens) and bind the resolved `Principal` to `Auth`. Combine with `RequireScopes` / `requireScopes(...)` to enforce fine-grained scopes.

:::tabs
```java Java 27
import dev.tarva.auth.AuthVia;
import dev.tarva.passport.PassportGuard;
import dev.tarva.passport.RequireScopes;

var passportAuth = AuthVia.of(new PassportGuard(passport));

router.middleware(passportAuth).group(api -> {
    api.get("/api/orders", Orders::index)
        .middleware(RequireScopes.any("orders:read", "orders:admin"));

    api.post("/api/orders", Orders::store)
        .middleware(RequireScopes.all("orders:write"));
});
```
```ts TypeScript
import { passportGuard, requireScopes } from "@tarvajs/security";

router.middleware(passportGuard(passport)).group((api) => {
  api.get("/api/orders", Orders.index)
    .middleware(requireScopes("orders:read"));

  api.post("/api/orders", Orders.store)
    .middleware(requireScopes("orders:write"));
});
```
:::

## Key Rotation & Access Token Revocation

Rotate signing keys without invalidating in-flight access tokens: new tokens are signed with the newly promoted active key, while existing tokens continue verifying against previous keys retained in `SigningKeyRing` and published in JWKS. To invalidate a specific access token immediately before its `exp`, revoke its `jti`:

:::tabs
```java Java 27
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.passport.PassportClaims;

// Promote a fresh key (previous keys stay in JWKS for verification):
SigningKeyPair nextKey = SigningKeyPair.generate(
    "passport-2026-07", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, clock);
passport.rotateSigningKey(nextKey);

// Immediately revoke a specific access token by its jti:
PassportClaims claims = passport.verifyAccessToken(bearerToken);
passport.revokeAccessToken(claims);
```
```ts TypeScript
import { SigningKeyPair } from "@tarvajs/security";

// SigningKeyRing.rotate() returns a new immutable ring keeping old keys for verification:
const nextKey = SigningKeyPair.generate("Ed25519+ML-DSA-65", "passport-2026-07");
const rotatedRing = keyRing.rotate(nextKey);
const rotatedPassport = new PassportServer({
  issuer: "https://auth.tarva.dev",
  keys: rotatedRing,
  store: passportStore,
  appIdentities,
});

// Immediately revoke a specific access token by jti until its natural expiry:
const verified = await passport.verifyAccessToken(bearerToken);
if (verified) {
  await passport.revokeToken(verified.claims.jti, verified.claims.exp);
}
```
:::

## Testing Passport Endpoints

Use `MemoryPassportStore` and `MemoryApplicationIdentityStore` with `TestClient.withToken(...)` to test full OAuth 2.0 grants, PKCE verification, scope rejections, and PAT revocation in milliseconds with zero network calls.

:::tabs
```java Java 27
import dev.tarva.passport.MemoryPassportStore;
import dev.tarva.testing.TestClient;
import java.util.Map;

TestClient http = TestClient.of(app);

// 1. Exchange client credentials at POST /oauth/token:
var tokenRes = http.postJson("/oauth/token", Map.of(
    "grant_type", "client_credentials",
    "client_id", issuedApp.principal().clientId(),
    "client_secret", issuedApp.plainClientSecret(),
    "scope", "orders:read"))
    .assertOk()
    .assertJsonPath("alg", "Ed25519+ML-DSA-65");

String bearer = tokenRes.json().path("access_token").asString("");

// 2. Authorized scope passes; missing scope returns 403:
http.withToken(bearer).getJson("/api/orders").assertOk();
http.withToken(bearer).postJson("/api/orders", Map.of("item", "sku_1")).assertForbidden();

// 3. Revoked PAT returns 401:
var pat = passport.createPersonalAccessToken(customer, "test", Set.of("orders:read"), null);
http.withToken(pat.plainTextToken()).getJson("/api/orders").assertOk();
passport.revokePersonalAccessToken(pat.token().id());
http.withToken(pat.plainTextToken()).getJson("/api/orders").assertUnauthorized();
```
```ts TypeScript
import { MemoryPassportStore } from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

const http = TestClient.of(app);

// 1. Mint a client_credentials token:
const { accessToken } = await passport.grantClientCredentials(
  identity.clientId,
  clientSecret,
  ["orders:read"],
);

// 2. Authorized scope passes; missing scope returns 403:
(await http.withToken(accessToken).getJson("/api/orders")).assertOk();
(await http.withToken(accessToken).postJson("/api/orders", { item: "sku_1" })).assertForbidden();

// 3. Revoked PAT returns 401:
const pat = await passport.createPersonalAccessToken(customer, "test", ["orders:read"]);
(await http.withToken(pat.plainTextToken).getJson("/api/orders")).assertOk();
await passport.revokePersonalAccessToken(pat.id);
(await http.withToken(pat.plainTextToken).getJson("/api/orders")).assertUnauthorized();
```
:::
