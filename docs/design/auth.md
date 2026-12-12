# Design: hashing, signed URLs, authentication, authorization, password resets & email verification (phase 3b)

Reference: Laravel Go & Laravel Rust (`hashing`, `urls`, `authentication`, `authorization`,
`passwords`, `verification`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked` on every package; `@ValueBased` on records; `ScopedValue` (no `ThreadLocal`);
time from `InstantSource`; CPU-heavy hashing runs on `Threads.compute(...)` so virtual-thread carriers
never block; SLF4J key-value logging (never log passwords, hashes, tokens or secrets).

## 1. Hashing (`io.belac.larajava.hash`, in `larajava-core`)

- `Bcrypt` (package-private pure Java OpenBSD `$2b$` / `$2a$` / `$2y$` EksBlowfish):
  - Enforces bcrypt's 72-byte UTF-8 password limit (throws `PasswordTooLongException` on `make`,
    constant-time comparison via `MessageDigest.isEqual` on `check`).
  - Verified against official OpenBSD bcrypt test vectors.
- `Password` (`@ValueBased` record `(String value)` — from Laravel Rust):
  - `toString()` always returns `"Password([redacted])"`.
  - Refuses JSON serialization via `HashJsonModule` (registered in `Json`).
- `PasswordHash` (`@ValueBased` record `(String value)` — from Laravel Rust):
  - `toString()` always returns `"PasswordHash([redacted])"`.
  - Refuses JSON serialization via `HashJsonModule` (so a `User` record with a `PasswordHash`
    field can never accidentally leak a hash in JSON responses).
- `Hasher` (`ServiceKey<Hasher> KEY`):
  - `BCRYPT_ROUNDS` (default 12; default 4 when `APP_ENV=testing` so tests stay fast!).
  - `make(String password)` / `make(Password)` -> `PasswordHash` (runs on `Threads.compute(...)`!).
  - `check(String password, String hash)` / `check(String password, PasswordHash hash)` -> `boolean`
    (runs on `Threads.compute(...)`, returns `false` on wrong password, >72 bytes, or malformed hash).
  - `needsRehash(String hash)` / `needsRehash(PasswordHash)` -> `boolean` (compares cost rounds).
  - Constant-time dummy check (`checkDummy()`) used by `Auth.attempt` / `Auth.validate` when a user
    is not found, so login failure takes the same time whether or not the account exists!
- `Hash` static facade (`Hash.make`, `Hash.check`, `Hash.needsRehash`, `Hash.passwordRule()`):
  - `Hash.passwordRule()` returns a `Rule` checking UTF-8 byte length <= 72 with message
    `"The :attribute field must not be greater than 72 bytes."`.

## 2. Signed URLs (`io.belac.larajava.routing`, in `larajava-core`)

- `UrlGenerator` / `Urls` static facade:
  - `Urls.to(String path)` — absolute URL using current request's scheme+host or `APP_URL`.
  - `Urls.route(String name, Object... namesAndValues)` — absolute URL for named route.
  - `Urls.signedRoute(String name, Object... namesAndValues)` — appends HMAC-SHA256 `signature`
    query param signed with `Encrypter` (supports `APP_PREVIOUS_KEYS` rotation!).
  - `Urls.temporarySignedRoute(String name, Duration lifetime, Object... namesAndValues)` and
    `Urls.temporarySignedRouteUntil(String name, Instant expiresAt, Object... namesAndValues)` —
    appends `expires=<epochSeconds>&signature=<hex>`.
  - `Urls.hasValidSignature(Request)` (checks expiration against `InstantSource`, verifies HMAC
    in constant time with current or previous keys).
- `Request.hasValidSignature()`, `Request.bearerToken()`, `Request.fullUrl()`.
- `ValidateSignature` middleware (`io.belac.larajava.http.ValidateSignature`): rejects requests
  without a valid signature with `403 Forbidden` (`"Invalid signature."`).

## 3. Authentication (`io.belac.larajava.auth` in `larajava-core`, model provider in `larajava-database`)

- `Authenticatable` interface:
  - `String authIdentifier()`
  - `String authPassword()`
  - `default @Nullable String authRememberToken() { return null; }`
- `MustVerifyEmail` interface extends `Authenticatable`:
  - `boolean hasVerifiedEmail()`
  - `String emailForVerification()`
- `UserProvider<U extends Authenticatable>` interface:
  - `@Nullable U findById(String id)`
  - `@Nullable U findByCredentials(String login)` (email or configured username column)
  - `void updatePassword(U user, String hashedPassword)`
  - `void updateRememberToken(U user, @Nullable String token)`
  - `default void markEmailAsVerified(U user, Instant verifiedAt) {}`
- `ModelUserProvider<U extends Record & Authenticatable>` in `larajava-database`:
  - Works with any `@Model` record implementing `Authenticatable` (configurable username column,
    default `"email"`).
- `AuthContext` (per-request mutable auth state bound via `ScopedValue` by `AuthSession` or
  `AuthVia`, and also bindable via `Auth.withUser(user, body)` in jobs/commands!):
  - Holds current `@Nullable Authenticatable user`, `@Nullable UserProvider<?> provider`,
    pending remember-cookie action (set or forget), username field name.
- `AuthSession<U extends Authenticatable>` middleware (appended to `web` after `StartSession`):
  - Loads logged-in user from session (`_auth_id` + `_auth_pwd_hash` password fingerprint!) or
    from encrypted `remember_web` cookie (`id|token|pwdFingerprint`, 400-day cookie).
  - Password fingerprint (`HMAC(APP_KEY, user.authPassword())`) checked on every request:
    changing a user's password automatically logs out all other sessions and remember cookies!
  - Binds `AuthContext` in `ScopedValue`.
  - Attaches or expires `remember_web` cookie on outgoing response when `login(..., remember)` or
    `logout()` ran.
- `AuthVia<U extends Authenticatable>` stateless request-guard middleware (for API bearer tokens):
  - Takes a `RequestGuard<U>` (`@Nullable U authenticate(Request)`), binds user on hit or answers
    `401` on miss.
- `Authenticate` middleware:
  - Passes if authenticated; otherwise for JSON requests (or if no `login` route exists) answers
    `401 Unauthenticated.`, and for HTML `GET` requests stores intended URL in session
    (`_url.intended`) and redirects to the `login` route!
- `RedirectIfAuthenticated` middleware:
  - Sends authenticated users to `dashboard`, or `home`, or `/`.
- `RequireVerifiedEmail` middleware:
  - Ensures authenticated user implements `MustVerifyEmail` and `hasVerifiedEmail()`; otherwise
    answers `403` for JSON or redirects to `verification.notice`.
- `Auth` static facade:
  - `Auth.user(Class<U>)` (`@Nullable U`), `Auth.requireUser(Class<U>)` (`U` or 401), `Auth.check()`,
    `Auth.guest()`, `Auth.id()` (`@Nullable String`).
  - `Auth.validate(Class<U>, String login, String password)` -> `@Nullable U` (constant-time dummy
    bcrypt check when user not found; automatically rehashes if `Hasher.needsRehash`).
  - `Auth.attempt(String login, String password, boolean remember)` -> throws `ValidationException`
    on username field (`"These credentials do not match our records."`) on failure; regenerates
    session, stores user + password fingerprint, optionally sets remember token + cookie.
  - `Auth.login(Authenticatable user, boolean remember)`
  - `Auth.logout()` — clears remember token, invalidates session, expires `remember_web` cookie.
  - `Auth.updatePassword(String newPassword)` — hashes new password, updates user, updates current
    session's password fingerprint (logging out all other devices/cookies!), destroys other sessions
    in `SessionStore`.
  - `Auth.redirectIntended(String fallback)` / `Auth.redirectIntendedRoute(String routeName, Object... params)`.
  - `Auth.withUser(Authenticatable user, Callable<T> / Runnable)` — runs job/command code with user bound.
  - `Auth.currentPasswordRule()` — `Rule` checking against the logged-in user's password hash.
- `Request.user(Class<U>)` convenience method.

## 4. Authorization (`io.belac.larajava.auth`, in `larajava-core`)

Following Laravel Go's compile-time typed `Ability` / `GuestAbility` functions + Laravel's
`Authorization` outcomes:
- `AuthResponse` (`@ValueBased` record `(boolean allowed, int status, String message)`):
  - `AuthResponse.allow()`, `AuthResponse.allow(boolean condition)`, `AuthResponse.deny()`,
    `AuthResponse.deny(String message)`, `AuthResponse.denyAsNotFound()`,
    `AuthResponse.denyWithStatus(int status)`.
  - Converts cleanly to `io.belac.larajava.validation.Authorization` via `.toValidationAuthorization()`
    so forms can return `Auth.authorize(PostPolicies.update(post))` or `Auth.check(PostPolicies.update(post))`!
- `Ability<U extends Authenticatable>` functional interface: `AuthResponse decide(U user)`
  (guests are automatically denied before `decide` runs, so `user` is guaranteed non-null!).
- `GuestAbility<U extends Authenticatable>` functional interface:
  `AuthResponse decide(@Nullable U user)` (receives `null` for guests!).
- `Auth.authorize(Class<U>, Ability<U>)` / `Auth.authorize(Class<U>, GuestAbility<U>)`:
  throws `HttpException(status, message)` (403, 404, or custom status) when denied.
- `Auth.can(Class<U>, Ability<U>)` / `Auth.can(Class<U>, GuestAbility<U>)` -> `boolean`.
- `Auth.cannot(...)` -> `!can(...)`.

## 5. Password Resets & Email Verification (`io.belac.larajava.auth`)

- `PasswordBroker` (`ServiceKey<PasswordBroker> KEY`, backed by `InstantSource` + `Hasher` +
  in-memory/pluggable `PasswordTokenStore` with 60-min TTL & 60-sec throttle):
  - `createResetUrl(UserProvider<U>, String email)` -> `@Nullable String` (builds `password.reset`
    URL with `{token}` + `?email=...`; returns `null` when user doesn't exist or throttled within
    60s, never leaking account existence).
  - `validateToken(UserProvider<U>, String email, String token)` -> `@Nullable U` (non-consuming).
  - `resetPassword(UserProvider<U>, String email, String token, String newPassword)` -> `U`
    (verifies single-use hashed token, consumes it, updates password hash, throws
    `ValidationException` on `email`: `"This password reset token is invalid."` on failure).
- Email verification (`EmailVerification` in `io.belac.larajava.auth`):
  - `verificationUrl(MustVerifyEmail user, Duration lifetime)` -> temporary signed URL to
    `verification.verify` with `id = user.authIdentifier()` and `hash = sha1Hex(user.emailForVerification())`.
  - `verify(Request, UserProvider<U>, Class<U>)` -> checks valid signature, checks `{id}` matches
    logged-in user, checks `{hash}` matches email in constant time, calls `markEmailAsVerified`
    (idempotent if already verified!).

## 6. Testing (`larajava-testing`)

- `TestClient.actingAs(Authenticatable user)` (sets test user override header/context so both
  session routes and stateless `AuthVia` guards authenticate as `user` without needing login!).
- `TestResponse.assertAuthenticated()`, `assertAuthenticatedAs(Authenticatable user)`,
  `assertGuest()`.
