---
title: Enterprise OIDC (Entra ID) & Social OAuth
lead: Dedicated B2B OpenID Connect authentication for Microsoft Entra ID single-tenant, multi-tenant allowlists, and generic enterprise IdPs—strictly separate from consumer social OAuth.
---

## Deliberately Separate from Consumer Social Login

Consumer social login (`GitHub`, `Google`) serves B2C end-users (`CustomerPrincipal`). Enterprise SSO (`dev.tarva.oidc` in Java 27, `OidcProvider` in `@tarvajs/security`) is intentionally separate and produces strongly typed **`WorkforcePrincipal`**s carrying verified `tenantId`, `issuer`, `roles`, and raw IdP claims.

| Capability | Consumer OAuth (`dev.tarva.oauth` / `OAuthManager`) | Enterprise OIDC (`dev.tarva.oidc` / `OidcProvider`) |
|---|---|---|
| Target Principal | `CustomerPrincipal` (B2C) | `WorkforcePrincipal` (B2B) |
| Cryptographic Verification | Access token exchange + profile API | Signed ID token verified against JWKS (`RS256`/`ES256`/`EdDSA`/`ML-DSA-*`) |
| Tenant Isolation | None | Mandatory `allowedTenantIds` check on `tid` + issuer template verification |
| Role Mapping | None | Built-in `roles` / `groups` claim extraction & role mapping |
| PKCE & Nonce | PKCE S256 + `state` | Mandatory PKCE S256 + `state` + `nonce` |

## Microsoft Entra ID (Single-Tenant & Multi-Tenant)

Tarva ships first-class presets for Microsoft Entra ID v2.0 in both single-tenant and multi-tenant modes:

- **Single-tenant:** pins both the issuer (`https://login.microsoftonline.com/{tenantId}/v2.0`) and `allowedTenantIds` to one Azure AD tenant.
- **Multi-tenant:** uses the `organizations` endpoint and **enforces an explicit `allowedTenantIds` allowlist** against the verified ID token's `tid` claim and issuer template (`https://login.microsoftonline.com/{tenantid}/v2.0`). Any token from an unlisted tenant is rejected even if Microsoft signed it validly.

:::tabs
```java Java 27
import dev.tarva.oidc.OidcManager;
import dev.tarva.oidc.OidcProviderConfig;
import java.util.Map;
import java.util.Set;

OidcManager oidc = OidcManager.KEY.get();

// Single-tenant Microsoft Entra ID:
oidc.register(OidcProviderConfig.entraSingleTenant(
    "entra-corp",
    "00000000-0000-0000-0000-000000000001",
    env.require("ENTRA_CLIENT_ID"),
    env.require("ENTRA_CLIENT_SECRET"),
    "https://app.tarva.dev/oidc/entra-corp/callback"));

// Multi-tenant Entra ID with explicit tenant allowlist and IdP role mapping:
oidc.register(OidcProviderConfig.entraMultiTenant(
        "entra",
        Set.of("tenant-acme-001", "tenant-globex-002"),
        env.require("ENTRA_CLIENT_ID"),
        env.require("ENTRA_CLIENT_SECRET"),
        "https://app.tarva.dev/oidc/entra/callback")
    .withRoleMapping(Map.of(
        "App.FinanceAdmin", "FinanceApprover",
        "App.SuperAdmin", "SuperAdmin")));
```
```ts TypeScript
import { OidcProvider } from "@tarvajs/security";

// Single-tenant Microsoft Entra ID:
const entraSingle = OidcProvider.entraSingleTenant({
  tenantId: "00000000-0000-0000-0000-000000000001",
  clientId: process.env.ENTRA_CLIENT_ID!,
  redirectUri: "https://app.tarva.dev/oidc/entra/callback",
});

// Multi-tenant Entra ID (throws immediately if allowedTenantIds is empty):
const entraMulti = OidcProvider.entraMultiTenant({
  clientId: process.env.ENTRA_CLIENT_ID!,
  redirectUri: "https://app.tarva.dev/oidc/entra/callback",
  allowedTenantIds: ["tenant-acme-001", "tenant-globex-002"],
});
```
:::

## Generic Enterprise OIDC Providers

Connect any OpenID Connect-compliant IdP (Okta, Auth0, Keycloak, Ping, FlowCatalyst, or another Tarva Passport instance). In Java 27, `OidcManager.discover(...)` automatically fetches and caches `{issuer}/.well-known/openid-configuration` and `jwks_uri`—or you can pin endpoints explicitly with `withEndpoints(...)`.

:::tabs
```java Java 27
import dev.tarva.oidc.OidcProviderConfig;
import java.util.Map;

// Auto-discovers /.well-known/openid-configuration and caches JWKS:
oidc.register(OidcProviderConfig.generic(
        "okta",
        "https://acme.okta.com/oauth2/default",
        env.require("OKTA_CLIENT_ID"),
        env.require("OKTA_CLIENT_SECRET"),
        "https://app.tarva.dev/oidc/okta/callback")
    .withRoleMapping(Map.of("ok_admin", "SuperAdmin")));

// Or supply explicit endpoints (skips discovery HTTP call):
oidc.register(OidcProviderConfig.generic(
        "internal-idp",
        "https://idp.internal.example",
        clientId,
        clientSecret,
        "https://app.tarva.dev/oidc/internal/callback")
    .withEndpoints(
        "https://idp.internal.example/authorize",
        "https://idp.internal.example/token",
        "https://idp.internal.example/.well-known/jwks.json"));
```
```ts TypeScript
import { OidcProvider } from "@tarvajs/security";

const okta = OidcProvider.generic({
  name: "okta",
  issuer: "https://acme.okta.com/oauth2/default",
  clientId: process.env.OKTA_CLIENT_ID!,
  redirectUri: "https://app.tarva.dev/oidc/okta/callback",
  authorizationEndpoint: "https://acme.okta.com/oauth2/default/v1/authorize",
  tokenEndpoint: "https://acme.okta.com/oauth2/default/v1/token",
  jwksUri: "https://acme.okta.com/oauth2/default/v1/keys",
  scopes: ["openid", "profile", "email", "groups"],
  // Optional: supply a PQ SigningKeyRing or staticJwks for offline/PQ verification:
  keyRing: partnerSigningKeys,
});
```
:::

## Authorization Redirect, Callback & Claims Mapping

Every authorization flow binds a fresh random `state`, `nonce`, and PKCE S256 `code_verifier` to the user's session.

- **Java 27:** `oidc.redirect("entra")` generates the redirect response, and `oidc.handleCallback("entra", request)` validates `state`, exchanges `code` + `code_verifier`, fetches/caches JWKS, verifies the ID token signature and claims (`iss`, `aud`, `azp`, `exp`, `nbf`, `nonce`, `tid`), maps `roles`/`groups` via `roleMapping`, and returns an `OidcIdentity`. Call `identity.toWorkforcePrincipal(principalId, tenantId, scopes)` to materialize a federated `WorkforcePrincipal` (`managesCredentialsExternally() == true`).
- **TypeScript:** `provider.beginAuthorization()` returns `{ url, state, nonce, codeVerifier }` for you to persist in the session and redirect to `url`. After exchanging the code at the token endpoint, `provider.verifyIdToken(idToken, expectedNonce)` verifies the signature, `exp`, `aud`, `nonce`, `tid` allowlist, and `iss`, returning a `WorkforcePrincipal`.

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.foundation.Redirect;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.identity.WorkforcePrincipal;
import dev.tarva.oidc.OidcIdentity;
import dev.tarva.oidc.OidcManager;
import java.util.Set;

router.get("/oidc/{provider}/redirect", (Request req) ->
    OidcManager.KEY.get().redirect(req.param("provider")));

router.get("/oidc/{provider}/callback", (Request req) -> {
    OidcIdentity identity = OidcManager.KEY.get().handleCallback(req.param("provider"), req);

    // Upsert your local workforce record & map into a federated WorkforcePrincipal:
    String internalId = workforceRepo.upsertFromOidc(identity);
    String tenantId   = identity.tenantId() != null ? identity.tenantId() : "default";
    WorkforcePrincipal principal = identity.toWorkforcePrincipal(
        internalId, tenantId, Set.of("admin:read"));

    Auth.login(principal);
    return Auth.redirectIntended("/dashboard");
});
```
```ts TypeScript
import { Http, HttpException, Redirect, type TarvaRequest } from "@tarvajs/core";
import { Session } from "@tarvajs/security";

router.get("/oidc/entra/redirect", () => {
  const { url, state, nonce, codeVerifier } = entraMulti.beginAuthorization();
  Session.current().put("_oidc_attempt", { state, nonce, codeVerifier });
  return Redirect.to(url);
});

router.get("/oidc/entra/callback", async (req: TarvaRequest) => {
  const session = Session.current();
  const attempt = session.get<{ state: string; nonce: string; codeVerifier: string }>(
    "_oidc_attempt",
  );
  session.forget("_oidc_attempt");
  if (!attempt || attempt.state !== req.query("state")) {
    throw HttpException.unauthorized("OIDC state mismatch.");
  }

  const tokenRes = await Http.asForm()
    .postJson<{ id_token: string }>(entraMulti.config.tokenEndpoint, {
      grant_type: "authorization_code",
      code: req.query("code"),
      redirect_uri: entraMulti.config.redirectUri,
      client_id: entraMulti.config.clientId,
      client_secret: process.env.ENTRA_CLIENT_SECRET!,
      code_verifier: attempt.codeVerifier,
    });

  const workforce = entraMulti.verifyIdToken(tokenRes.id_token, attempt.nonce);
  await auth.login(workforce);
  return auth.redirectIntended(req, "/dashboard");
});
```
:::

## Cryptographic Verification & Post-Quantum JWKS

Both verifiers reject `alg: "none"`, enforce strict algorithm matching against the JWK (`alg` / `kty` / `use: "sig"`), and support both classical and post-quantum keys:

| Verification Feature | Java 27 (`OidcJwksVerifier`) | TypeScript (`OidcProvider.verifyIdToken`) |
|---|---|---|
| RSA (`RS256` / `RS384` / `RS512`) | `RS256`, `RS384`, `RS512` (pure JDK JCA) | `RS256` (via `staticJwks`) |
| ECDSA (`ES256` / `ES384` / `ES512`) | `ES256`, `ES384`, `ES512` (P-256/P-384/P-521) | `ES256` (via `staticJwks`) |
| EdDSA (RFC 8037 `OKP`) | `Ed25519` & `Ed448` | `Ed25519` (`EdDSA` via `keyRing`) |
| Post-Quantum & Hybrid JWKS | `ML-DSA-44`/`65`/`87` & `Ed25519+ML-DSA-65` (`spki` JWK) | `ML-DSA-44`/`65`/`87` & `Ed25519+ML-DSA-65` (via `keyRing`) |
| Discovery & JWKS Caching | Automatic per-provider in-memory cache in `OidcManager` | Static JWKS / `SigningKeyRing` on `OidcConfig` |
| OIDC Core §3.1.3.7 `azp` Check | Enforced on multi-audience tokens + any present `azp` | Single/array `aud` check |
| Clock Skew Tolerance | ±60 seconds on `exp` and `nbf` | Strict `now <= exp` |

## Login State & Multi-Domain Resilience (Java 27)

Both `dev.tarva.oidc.OidcManager` and `dev.tarva.oauth.OAuthDriver` harden browser sign-in callbacks against multi-domain host mismatches and multi-tab races:

- **Canonical callback-host redirect:** if `redirect()` is called on a request whose host (`X-Forwarded-Host` or `Host`) differs from the provider's configured `redirectUri` host (for example, `www.example.com` vs. `app.example.com`), Tarva returns a `302` (`Cache-Control: no-store`) to the exact same path and query on the callback host *before* creating state, ensuring the session cookie is written on the origin that receives the IdP callback.
- **Per-attempt state map with TTL:** states are stored per attempt in a capped session map (`_tarva_oidc_states` / `_oauth_states`, max 10 concurrent attempts, 15-minute TTL) instead of a single session slot—so opening two sign-in tabs does not clobber the first attempt.
- **Non-destructive mismatch & machine-readable error codes:** stale or foreign callbacks leave other in-flight attempts intact, emit structured warnings (host, provider, pending count, authentication flag—never raw state values), and expose `errorCode()` on `OidcException` / `OAuthException`:
  - `"state_mismatch"` — missing or unrecognized `state`
  - `"session_expired"` — attempt older than 15 minutes
  - `"provider_error"` — IdP redirected back with `?error=...`

## Consumer Social OAuth (GitHub, Google & Generic)

For B2C customer login, both Java (`dev.tarva.oauth`) and TypeScript (`@tarvajs/security` `OAuthManager`) include Socialite-style social OAuth with built-in `GitHubProvider` (which reads the verified address from `/user/emails`), `GoogleProvider`, and `GenericOAuthProvider`, using cryptographic `state` and PKCE S256 by default. Configure via `GITHUB_CLIENT_ID` / `GITHUB_CLIENT_SECRET` / `GITHUB_REDIRECT_URI` (or `GOOGLE_*`), or register providers programmatically:

:::tabs
```java Java 27
import dev.tarva.oauth.GitHubProvider;
import dev.tarva.oauth.OAuth;
import dev.tarva.oauth.OAuthConfig;
import dev.tarva.oauth.OAuthUser;

// Optional programmatic registration (auto-loaded from env vars when present):
OAuth.register(new GitHubProvider(
    OAuthConfig.of(githubClientId, githubClientSecret, "https://app.tarva.dev/auth/github/callback")));

// Redirect to GitHub (PKCE S256 enabled by default; chain .scopes(...), .with(...), or .stateless()):
router.get("/auth/github", req ->
    OAuth.driver("github").scopes("read:org").redirect());

// Handle callback and map to a B2C CustomerPrincipal:
router.get("/auth/github/callback", req -> {
    OAuthUser social = OAuth.driver("github").user(req);
    CustomerPrincipal customer = customers.findOrCreateFromSocial(
        social.provider(), social.id(), social.email(), social.name());
    Auth.login(customer);
    return Auth.redirectIntended("/dashboard");
});
```
```ts TypeScript
import { GitHubProvider, OAuthManager } from "@tarvajs/security";

// Auto-load from GITHUB_* / GOOGLE_* env vars or register providers explicitly:
const oauth = OAuthManager.fromConfig(app.config).register(
  new GitHubProvider({
    clientId: process.env.GITHUB_CLIENT_ID!,
    clientSecret: process.env.GITHUB_CLIENT_SECRET!,
    redirectUri: "https://app.tarva.dev/auth/github/callback",
  }),
);

// Redirect to GitHub (PKCE S256 + state stored in session by default):
router.get("/auth/github", () => oauth.driver("github").scopes("read:org").redirect());

// Handle callback and map to a B2C CustomerPrincipal:
router.get("/auth/github/callback", async (req) => {
  const social = await oauth.driver("github").user(req);
  const customer = await customers.findOrCreateFromSocial(social);
  await auth.login(customer);
  return auth.redirectIntended(req, "/dashboard");
});
```
:::

:::warning Matching users by address
`email` is only there when the provider says the address is verified, and may be missing. `raw` has everything the provider said. Find a returning user by the provider's name and `id`, which never change hands. Join a login to an existing user with the same address only if that user verified it in your app too: otherwise someone can register an address first, and share the account its owner then uses. A provider that does not send `email_verified`, such as Microsoft Entra ID, gives no `email`.
:::

## Zero-Network Testing with `OidcFake` & `OAuthFake`

Test enterprise SSO and social login flows deterministically without touching Microsoft Entra, Okta, or GitHub:

:::tabs
```java Java 27
import dev.tarva.oauth.OAuthFake;
import dev.tarva.oauth.OAuthUser;
import dev.tarva.oidc.OidcFake;
import dev.tarva.oidc.OidcIdentity;
import dev.tarva.testing.TestClient;
import java.util.Map;
import java.util.Set;

// Enterprise OIDC test with OidcFake (AutoCloseable):
var fakeIdentity = new OidcIdentity(
    "entra",
    "https://login.microsoftonline.com/tenant-acme-001/v2.0",
    "oid-991",
    "tenant-acme-001",
    "sara@acme.com",
    "Sara Lind",
    Set.of("App.FinanceAdmin"),
    Set.of("FinanceApprover"),
    Map.of("tid", "tenant-acme-001"),
    "fake-access-token",
    "fake-id-token");

try (OidcFake fake = OidcFake.on(app).respond("entra", fakeIdentity)) {
    TestClient http = TestClient.of(app);
    http.get("/oidc/entra/redirect").assertRedirect();
    http.get("/oidc/entra/callback?code=fake-oidc-code&state=fake-state")
        .assertRedirect("/dashboard");
}

// Consumer social login test with OAuthFake:
try (OAuthFake oauthFake = OAuthFake.on(app).user("github", new OAuthUser(
        "github", "42", "octocat", "The Octocat", "octo@github.com", null,
        "gho_test", null, null, Map.of()))) {
    TestClient.of(app).get("/auth/github/callback?code=any").assertRedirect("/dashboard");
}
```
```ts TypeScript
import { OAuthFake, OAuthManager, OidcFake, type WorkforcePrincipal } from "@tarvajs/security";

// Enterprise OIDC test with OidcFake:
const workforceFixture: WorkforcePrincipal = {
  kind: "workforce",
  id: "oid-991",
  email: "sara@acme.com",
  tenantId: "tenant-acme-001",
  issuer: "https://login.microsoftonline.com/tenant-acme-001/v2.0",
  roles: ["FinanceApprover"],
  scopes: ["openid"],
};

const fake = new OidcFake().registerCode("test-code-1", workforceFixture);
const resolved = fake.exchangeCode("test-code-1");
expect(resolved.tenantId).toBe("tenant-acme-001");

// Consumer social login test with OAuthFake:
const oauth = new OAuthManager();
OAuthFake.on(oauth).user("github", {
  id: "42",
  nickname: "octocat",
  name: "The Octocat",
  email: "octo@github.com",
  token: "gho_test",
  raw: {},
});
```
:::
