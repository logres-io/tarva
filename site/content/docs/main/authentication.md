---
title: Authentication & Principals
lead: Separate B2C Customers, B2B Workforce (Entra ID / OIDC), and M2M Application Identities with compiler-checked sealed principals, session and stateless guards, remember-me cookies, password resets, and email verification.
---

## The Sealed `Principal` Hierarchy

Instead of cramming end-users, internal employees, and service-to-service API tokens into a single `users` table, Tarva models identity as a **sealed union** of three distinct principal types. Your authorization logic can pattern-match exhaustively without fabricating dummy user rows.

| Principal | Audience | Typical Source |
|---|---|---|
| `CustomerPrincipal` | B2C end-users | Local password, session cookie, social OAuth, or Personal Access Token |
| `WorkforcePrincipal` | B2B employees & admins | Enterprise OIDC (Microsoft Entra ID, Okta, etc.) carrying `tenantId`, `issuer` / `identityProviderId`, and `roles` |
| `ApplicationPrincipal` | M2M backend services | `ApplicationIdentityService` + Passport `client_credentials` grant |

In Java 27 (`dev.tarva.identity.Principal`), `Principal` is a `sealed interface` extending `Authenticatable` and permitting only `CustomerPrincipal`, `WorkforcePrincipal`, and `ApplicationPrincipal`, with helper methods `hasScope(String)` (honoring wildcard `*`) and `hasRole(String)`. In TypeScript (`@tarvajs/security`), `Principal` is a discriminated union keyed by `kind: "customer" | "workforce" | "application"`.

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.identity.ApplicationPrincipal;
import dev.tarva.identity.CustomerPrincipal;
import dev.tarva.identity.Principal;
import dev.tarva.identity.WorkforcePrincipal;

Principal principal = Auth.requireUser(Principal.class);

String label = switch (principal) {
    case CustomerPrincipal c -> "customer:" + c.email();
    case WorkforcePrincipal w -> "workforce:" + w.tenantId() + "/" + w.email();
    case ApplicationPrincipal a -> "app:" + a.clientId();
};
```
```ts TypeScript
import { Auth } from "@tarvajs/security";

const principal = Auth.require();

switch (principal.kind) {
  case "customer":    return `customer:${principal.email}`;
  case "workforce":   return `workforce:${principal.tenantId}/${principal.email}`;
  case "application": return `app:${principal.clientId}`;
}

// Or narrow directly (throws 401 if unauthenticated, 403 on wrong kind):
const customer = Auth.requireCustomer();
const workforce = Auth.requireWorkforce();
const appIdentity = Auth.requireApplication();
```
:::

## Session Authentication (`AuthSession`)

### Implementing `Authenticatable` & `UserProvider` (Java 27) / `AuthSession` Options (TypeScript)

In Java 27, any model implementing `dev.tarva.auth.Authenticatable` (including all three `Principal` records) can authenticate with `AuthSession`. Implement `UserProvider<U>` to load and update users from your database, then mount `AuthSession.of(userProvider)` in your `web` middleware group **after** `StartSession`.

In TypeScript, construct an `AuthSession` with `verifyCredentials` and an optional `retrieveById` loader. When `retrieveById` is supplied, only the principal's `id` is stored in the session and rehydrated on every request; otherwise the full `Principal` object is stored in the session.

:::tabs
```java Java 27
import dev.tarva.auth.AuthSession;
import dev.tarva.auth.Authenticatable;
import dev.tarva.auth.UserProvider;
import dev.tarva.session.StartSession;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record User(
    long id,
    String email,
    String passwordHash,
    @Nullable String rememberToken,
    @Nullable Instant emailVerifiedAt) implements Authenticatable {

    @Override public String authIdentifier() { return Long.toString(id); }
    @Override public String authPassword() { return passwordHash; }
    @Override public @Nullable String authRememberToken() { return rememberToken; }
}

// Register in your web middleware stack after StartSession:
router.middleware(
    StartSession.INSTANCE,
    AuthSession.of(userProvider).withUsernameField("email")
).group(web -> {
    // ...web routes
});
```
```ts TypeScript
import { AuthSession, Hasher, startSession, type CustomerPrincipal } from "@tarvajs/security";

const auth = new AuthSession<CustomerPrincipal, { email: string; password: string }>({
  loginUrl: "/login",
  homeUrl: "/dashboard",
  async verifyCredentials({ email, password }) {
    const row = await users.findByEmail(email);
    if (!row || !(await Hasher.verify(password, row.passwordHash))) {
      return undefined;
    }
    return { kind: "customer", id: row.id, email: row.email, name: row.name, scopes: [] };
  },
  async retrieveById(id) {
    const row = await users.findById(id);
    if (!row) return undefined;
    return { kind: "customer", id: row.id, email: row.email, name: row.name, scopes: [] };
  },
});

router.middleware(startSession({ store: sessionStore })).group((web) => {
  // ...web routes
});
```
:::

### Logging In, Logging Out & Intended Redirects

Both runtimes automatically **regenerate the session ID on `login()`** (preventing session fixation), **invalidate the session on `logout()`**, and sanitize `redirectIntended(...)` against open-redirect payloads (rejecting protocol-relative `//`, backslashes `\`, and control characters).

In Java 27, `Auth.attempt(login, password, remember)` performs constant-time verification, runs a dummy hash check when no user matches (preventing account-enumeration timing leaks), transparently upgrades password hashes when `HASH_DRIVER` or cost parameters change (`needsRehash`), and throws `ValidationException` on the configured username field when credentials fail.

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.foundation.Redirect;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

Response login(Request req) {
    LoginInput input = req.validate(LoginInput.class);

    // Throws ValidationException on "email" when credentials do not match:
    Auth.attempt(input.email(), input.password(), input.remember());

    // Redirect back to the URL saved by Authenticate, or "/dashboard":
    return Auth.redirectIntended("/dashboard");
}

Response logout(Request req) {
    Auth.logout(); // clears remember_web cookie, remember token, and invalidates session
    return Redirect.to("/login");
}

// Inspect current auth state anywhere in a request:
boolean signedIn = Auth.check();
boolean isGuest  = Auth.guest();
String userId    = Auth.id();
User current     = Auth.requireUser(User.class); // throws 401 if guest
```
```ts TypeScript
import { Redirect, type TarvaRequest } from "@tarvajs/core";

async function login(req: TarvaRequest) {
  const { email, password } = req.form();
  const ok = await auth.attempt({ email: String(email), password: String(password) });
  if (!ok) {
    return Redirect.to("/login").withErrors({ email: "These credentials do not match our records." });
  }
  return auth.redirectIntended(req, "/dashboard");
}

async function logout() {
  await auth.logout();
  return Redirect.to("/login");
}

// Inspect current auth state inside a request:
const signedIn = await auth.check();
const isGuest  = await auth.guest();
const userId   = await auth.id();
const current  = await auth.user();
```
:::

### Remember-Me Cookies & Cross-Device Session Invalidation

Both runtimes support persistent `remember_web` cookies and cross-device session invalidation:

- **Java 27:** Passing `remember = true` to `Auth.attempt(...)` or `Auth.login(...)` generates a high-entropy remember token, stores it via `UserProvider.updateRememberToken(...)`, and sets an encrypted `remember_web` cookie containing `id|token|passwordFingerprint`. Later logins use the same token, so a user is remembered on several devices until they log out on one of them. Every session also stores an HMAC password fingerprint (`_auth_pwd_fp`), and `Auth.updatePassword(newPassword)` updates the hash, clears the remember token, updates the active session's fingerprint, and calls `SessionStore.destroyOthers(...)` to sign out other devices.
- **TypeScript (`@tarvajs/security`):** Configure `rememberStore` (e.g. `MemoryRememberTokenStore` or a DB-backed `RememberTokenStore`) on `AuthSession`, pass `{ remember: true }` to `auth.attempt(...)` / `auth.login(...)`, and call `sessionStore.destroyOthers(...)` on password changes to invalidate other devices. A store with a `findByToken` method, such as `MemoryRememberTokenStore`, remembers a user on several devices; one without it only on the last. `logout()` ends the remember-me cookies of all devices.

## Protecting Routes (`Authenticate` & `RedirectIfAuthenticated`)

Use `Authenticate` to require a logged-in user and `RedirectIfAuthenticated` to keep logged-in users out of guest-only routes like `/login` and `/register`.

- For **JSON / API requests** (`req.wantsJson()`), `Authenticate` throws `401 Unauthorized`.
- For **HTML browser requests**, `Authenticate` saves the requested `GET` path and query string as the intended URL in the session and redirects to the `login` route (Java) or `loginUrl` (TypeScript, default `"/login"`).
- `RedirectIfAuthenticated` redirects signed-in users to `dashboard` → `home` → `/` in Java, or `redirectTo` / `homeUrl` (default `"/"`) in TypeScript.

:::tabs
```java Java 27
import dev.tarva.auth.Authenticate;
import dev.tarva.auth.RedirectIfAuthenticated;

router.middleware(RedirectIfAuthenticated.INSTANCE).group(guest -> {
    guest.get("/login", LoginController::show).name("login");
    guest.post("/login", LoginController::store);
});

router.middleware(Authenticate.INSTANCE).group(app -> {
    app.get("/dashboard", DashboardController::index).name("dashboard");
    app.post("/logout", LoginController::destroy);
});
```
```ts TypeScript
import { authenticate, redirectIfAuthenticated } from "@tarvajs/security";

router.middleware(redirectIfAuthenticated(auth, { redirectTo: "/dashboard" })).group((guest) => {
  guest.get("/login", LoginController.show);
  guest.post("/login", LoginController.store);
});

router.middleware(authenticate(auth, { loginUrl: "/login" })).group((protectedRoutes) => {
  protectedRoutes.get("/dashboard", DashboardController.index);
  protectedRoutes.post("/logout", LoginController.destroy);
});
```
:::

## Stateless Request Guards (`AuthVia` / Custom Middleware)

For stateless API authentication (custom API keys, signed headers, or legacy bearer tokens outside [Tarva Passport](../passport/)), use `AuthVia.of(RequestGuard)` in Java 27 or a lightweight middleware calling `Auth.set(principal)` in TypeScript.

:::tabs
```java Java 27
import dev.tarva.auth.AuthVia;
import dev.tarva.auth.RequestGuard;

RequestGuard<ApiClient> apiKeyGuard = request -> {
    String key = request.header("X-API-Key");
    return key != null ? apiKeys.findActive(key) : null;
};

router.middleware(AuthVia.of(apiKeyGuard)).group(api -> {
    api.get("/api/v1/status", StatusController::show);
});
```
```ts TypeScript
import { HttpException, type Middleware } from "@tarvajs/core";
import { Auth } from "@tarvajs/security";

const apiKeyGuard: Middleware = async (req, next) => {
  const key = req.header("x-api-key");
  const client = key ? await apiKeys.findActive(key) : undefined;
  if (!client) {
    throw HttpException.unauthorized("Invalid API key.");
  }
  Auth.set(client);
  return next(req);
};

router.get("/api/v1/status", StatusController.show).middleware(apiKeyGuard);
```
:::

Java's `AuthVia` automatically honors `TestClient.actingAs(...)` without executing the underlying guard during tests.

## Login Throttling

Rate-limit login and password-reset endpoints to block credential stuffing and brute-force attacks. Both runtimes return `429 Too Many Requests` along with `X-RateLimit-Limit` and `X-RateLimit-Remaining` headers (and `Retry-After` on TypeScript).

:::tabs
```java Java 27
import dev.tarva.rate.Limit;
import dev.tarva.rate.Throttle;

router.post("/login", LoginController::store)
    .middleware(
        Throttle.perMinute(5)
            .and(Limit.perHour(20))
            .bucket("login"));
```
```ts TypeScript
import { throttle } from "@tarvajs/async";

router.post("/login", LoginController.store).middleware(
  throttle({
    cache,
    maxAttempts: 5,
    decaySeconds: 60,
    keyGenerator: (ip) => `login:${ip}`,
  }),
);
```
:::

## Password Hashing

Password verification is integrated directly with authentication. See [Encryption & Hashing](../encryption/#password-hashing) for full configuration details:

- **Java 27 (`dev.tarva.hash.Hash` / `Hasher`):** Supports both **bcrypt** (default, `$2b$`) and pure-Java RFC 9106 **Argon2id** (`HASH_DRIVER=argon2id`), automatically offloaded to `Threads.compute(...)` so virtual-thread carriers never block. `Auth.validate(...)` and `Auth.currentPasswordRule()` verify either format seamlessly and auto-rehash on login when parameters change.
- **TypeScript (`Hasher` in `@tarvajs/security`):** Uses native `Bun.password` (`argon2id`) on Bun and `node:crypto.scrypt` on Node.js, verifying both formats on either runtime. Node.js needs 24.7 or later to verify `argon2id`.

## Password Resets

Tarva stores password-reset tokens as **SHA-256 hashes** at rest and enforces single-use consumption and expiration in both runtimes via `PasswordBroker` (backed by `MemoryPasswordTokenStore` or `DatabasePasswordTokenStore`):

- **Java 27 (`PasswordBroker`):** Default 60-minute lifetime and 60-second per-email throttle. `createResetUrl(...)` generates a URL for the named route `password.reset` (`{token}` + `?email=...`) and returns `null` if the email does not exist or was recently throttled—preventing account enumeration. `resetPassword(...)` validates, consumes the token, updates the hashed password, and clears the user's remember token.
- **TypeScript (`PasswordBroker` + `DatabasePasswordTokenStore` / `MemoryPasswordTokenStore`):** Manages single-use SHA-256 token creation (`sendResetLink(email)`), verification, and atomic reset (`reset({ email, token, password })`), returning Laravel-compatible statuses (`PasswordBroker.RESET_LINK_SENT`, `PASSWORD_RESET`, `INVALID_USER`, `INVALID_TOKEN`).

:::warning
In Java, `PasswordBroker` keeps its tokens in memory by default: reset links stop working after a restart, and on another server. In production, keep them in the database, in the table that `DatabasePasswordTokenStore.createTable()` makes in a migration:

```java Java 27
builder.withServices(PasswordBroker.KEY, ctx -> PasswordBroker.of(
    new DatabasePasswordTokenStore(),
    ctx.service(Hasher.KEY),
    ctx.clock(),
    Duration.ofMinutes(60),    // lifetime of a link
    Duration.ofSeconds(60)));  // wait between two links
```
:::

:::tabs
```java Java 27
import dev.tarva.auth.PasswordBroker;
import dev.tarva.foundation.Redirect;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

// 1. Send reset link (route named "password.reset" accepts {token}):
Response sendResetLink(Request req) {
    ForgotPasswordInput input = req.validate(ForgotPasswordInput.class);
    PasswordBroker broker = PasswordBroker.KEY.get();
    String resetUrl = broker.createResetUrl(userProvider, input.email());
    if (resetUrl != null) {
        mailer.sendPasswordReset(input.email(), resetUrl);
    }
    // Always return the same message to avoid leaking account existence:
    return Redirect.back().with("status", "If that email exists, a reset link has been sent.");
}

// 2. Consume token and update password:
Response performReset(Request req) {
    ResetPasswordInput input = req.validate(ResetPasswordInput.class);
    PasswordBroker.KEY.get().resetPassword(
        userProvider,
        input.email(),
        input.token(),
        input.password());
    return Redirect.route("login").with("status", "Your password has been reset.");
}
```
```ts TypeScript
import { DatabasePasswordTokenStore, Hasher, PasswordBroker } from "@tarvajs/security";

const resetStore = new DatabasePasswordTokenStore(db);
await resetStore.ensureTable();

const broker = new PasswordBroker({
  store: resetStore,
  findUserByEmail: (email) => users.findByEmail(email),
  sendResetLink: async (_user, token, email) => {
    const url = `https://app.example.com/reset-password/${token}?email=${encodeURIComponent(email)}`;
    await mailer.sendPasswordReset(email, url);
  },
  resetPassword: async (user, newPassword) => {
    await users.updatePassword(user.id, await Hasher.hash(newPassword));
  },
});

// 1. Send reset link:
await broker.sendResetLink(email);

// 2. Verify, consume token atomically, and update password:
const status = await broker.reset({ email, token: submittedToken, password: newPassword });
if (status !== PasswordBroker.PASSWORD_RESET) {
  throw HttpException.unprocessable("This password reset token is invalid or expired.");
}
```
:::

## Email Verification

Both runtimes provide signed-URL email verification (`EmailVerification`) and route protection (`RequireVerifiedEmail` / `requireVerifiedEmail`):

- **Java 27:** Implement `MustVerifyEmail` on your user record and protect routes with `RequireVerifiedEmail.INSTANCE`. `EmailVerification.verificationUrl(user)` creates a 60-minute temporary signed URL pointing to `verification.verify` (`{id}` and `{hash}`), and `EmailVerification.verify(request, userProvider, User.class)` verifies the signature, user ID, and email hash before marking the user verified.
- **TypeScript (`@tarvajs/security`):** Protect routes with `requireVerifiedEmail(...)`, generate 60-minute signed URLs with `emailVerification.generateUrl(userId, email)`, and verify callbacks with `emailVerification.assertValidRequest(req, userId, email)`.

:::tabs
```java Java 27
import dev.tarva.auth.Authenticate;
import dev.tarva.auth.EmailVerification;
import dev.tarva.auth.MustVerifyEmail;
import dev.tarva.auth.RequireVerifiedEmail;
import dev.tarva.foundation.Redirect;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

// Protect routes requiring a verified email (redirects to "verification.notice" or 403 JSON):
router.get("/billing", BillingController::index)
    .middleware(Authenticate.INSTANCE, RequireVerifiedEmail.INSTANCE);

// Verification notice & callback routes:
router.get("/email/verify", EmailController::notice)
    .middleware(Authenticate.INSTANCE)
    .name("verification.notice");

router.get("/email/verify/{id}/{hash}", (Request req) -> {
    EmailVerification.verify(req, userProvider, User.class);
    return Redirect.to("/dashboard");
}).middleware(Authenticate.INSTANCE).name("verification.verify");

// Generating a verification link (default 60-minute lifetime):
String verifyLink = EmailVerification.verificationUrl(user);
```
```ts TypeScript
import { Redirect } from "@tarvajs/core";
import { Auth, EmailVerification, authenticate, requireVerifiedEmail } from "@tarvajs/security";

const verification = new EmailVerification({
  baseUrl: "https://app.example.com",
  ttlSeconds: 3600,
});

// Protect routes requiring a verified email (redirects to "/email/verify" or 403 JSON):
router
  .get("/billing", BillingController.index)
  .middleware(authenticate(auth), requireVerifiedEmail({ auth }));

// Generate a 60-minute signed verification link:
const verifyLink = verification.generateUrl(user.id, user.email);

// Verify on callback:
router
  .get("/email/verify/{id}/{hash}", async (req) => {
    const current = Auth.requireCustomer();
    verification.assertValidRequest(req, current.id, current.email);
    await users.markEmailVerified(current.id);
    return Redirect.to("/dashboard");
  })
  .middleware(authenticate(auth));
```
:::

## M2M Application Identities & Dual-Secret Rotation

`ApplicationIdentityService` (backed by `DatabaseApplicationIdentityStore` or `MemoryApplicationIdentityStore`) manages first-class `ApplicationPrincipal`s with **zero-downtime dual-secret rotation**:

1. `create(...)` generates a `clientId` and high-entropy `clientSecret` returned once in plaintext while persisting only its hash.
2. `rotateSecret(...)` issues a new primary secret while retaining the previous secret hash so running services stay authenticated during rollout.
3. **Safety guard:** attempting a second rotation while a previous secret is still active is rejected (`IllegalStateException` in Java, HTTP `409 Conflict` in TypeScript) until the operator explicitly revokes the old secret via `revokePreviousSecret(...)`.

:::tabs
```java Java 27
import dev.tarva.database.auth.DatabaseApplicationIdentityStore;
import dev.tarva.identity.ApplicationIdentityService;
import dev.tarva.identity.ApplicationPrincipal;
import dev.tarva.identity.IssuedApplicationIdentity;
import dev.tarva.identity.RotatedClientSecret;
import java.util.Set;

DatabaseApplicationIdentityStore.createTable();
var appIds = new ApplicationIdentityService(new DatabaseApplicationIdentityStore(), clock);

IssuedApplicationIdentity issued = appIds.create(
    "Billing Sync Worker",
    "tenant-acme",
    Set.of("invoices:read", "invoices:write"),
    Set.of("service"),
    "Ed25519+ML-DSA-65",
    null);

String clientId = issued.principal().clientId();
String secret1  = issued.plainClientSecret();

// Rotate without downtime (note: Java rotates by principalId()):
RotatedClientSecret rotated = appIds.rotateSecret(issued.principal().principalId());
String secret2 = rotated.plainClientSecret();

// Both secret1 and secret2 authenticate during rollout:
ApplicationPrincipal p1 = appIds.authenticate(clientId, secret1);
ApplicationPrincipal p2 = appIds.authenticate(clientId, secret2);

// Complete rollout by revoking the previous secret:
appIds.revokePreviousSecret(issued.principal().principalId());
```
```ts TypeScript
import { ApplicationIdentityService, DatabaseApplicationIdentityStore } from "@tarvajs/security";

const store = new DatabaseApplicationIdentityStore(db);
await store.ensureTable();
const appIds = new ApplicationIdentityService(store);

const { identity, clientSecret: s1 } = await appIds.create({
  name: "Billing Sync Worker",
  tenantId: "tenant-acme",
  scopes: ["invoices:read", "invoices:write"],
});

// Rotate with a 24-hour grace window (TS rotates by clientId):
const { newClientSecret: s2 } = await appIds.rotateSecret(identity.clientId, 86_400);

// Both s1 and s2 authenticate cleanly during rollout:
const p1 = await appIds.authenticate(identity.clientId, s1);
const p2 = await appIds.authenticate(identity.clientId, s2);

// Complete rollout by revoking the previous secret (s1 is now rejected):
await appIds.revokePreviousSecret(identity.clientId);
```
:::

## Testing Authentication (`actingAs`)

Use `TestClient.actingAs(...)` to authenticate requests in feature tests without submitting login forms or running stateless guards. Each `TestClient` acts as an isolated browser with its own cookie jar; call `newBrowser()` to test multi-user or multi-device flows.

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.identity.CustomerPrincipal;
import dev.tarva.testing.TestClient;
import java.util.Set;

var customer = new CustomerPrincipal(
    "cus_1", "ada@example.com", "Ada Lovelace", true, Set.of(), Set.of(), null, null);

TestClient http = TestClient.of(app);

// Unauthenticated request is rejected:
http.getJson("/api/profile").assertUnauthorized();

// Authenticated request via actingAs:
http.actingAs(customer)
    .getJson("/api/profile")
    .assertOk()
    .assertJsonPath("email", "ada@example.com");

// Or run background jobs / services directly with a scoped user:
Auth.withUser(customer, () -> billingService.syncCurrentUser());
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";
import type { CustomerPrincipal } from "@tarvajs/security";

const customer: CustomerPrincipal = {
  kind: "customer",
  id: "cus_1",
  email: "ada@example.com",
  name: "Ada Lovelace",
  scopes: [],
};

const http = TestClient.of(app);

// Unauthenticated request is rejected:
(await http.getJson("/api/profile")).assertUnauthorized();

// Authenticated request via actingAs:
(await http.actingAs(customer).getJson("/api/profile"))
  .assertOk()
  .assertJsonPath("email", "ada@example.com");
```
:::
