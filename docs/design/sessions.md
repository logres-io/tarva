# Design: encryption, cookies, sessions and CSRF (phase 3a)

Reference: Laravel Go (`encryption`, `cookies`, `session`, `csrf`, `responses`, `testing`) and
Laravel Rust (`encryption`, `cookies`, `session`, `csrf`, `errors`) documentation.

All repo house rules apply (see `docs/design/database.md`): Java 27 no preview; one top-level
type per file, **no nested, inner, local or anonymous classes**; `@NullMarked` on every package;
`@ValueBased` on value records; no `ThreadLocal` (use `ScopedValue`); time from `InstantSource`;
SLF4J key-value logging (never log secrets, keys, cookie values or session payloads); `///`
Markdown Javadoc; zero compiler warnings; real tests, no mocks.

## 1. Encryption (`io.belac.larajava.crypt`, in `larajava-core`)

- `Cipher` enum: `AES_256_CBC` (default, 32-byte key), `AES_128_CBC` (16-byte key),
  `AES_256_GCM` (32-byte key), `AES_128_GCM` (16-byte key). `Cipher.parse(String)` accepts
  `AES-256-CBC` etc. (case-insensitive).
- `EncryptionConfig` (`@ValueBased` record):
  - `APP_KEY` (required when `Encrypter.boot` runs; `base64:<b64>` or raw UTF-8 of exact key length)
  - `APP_PREVIOUS_KEYS` (optional comma-separated list of previous keys in the same format)
  - `APP_CIPHER` (default `AES-256-CBC`)
  - Key byte arrays are cloned defensively and redacted in `toString()`.
- `Encrypter` (implements `ServiceKey` pattern: `public static final ServiceKey<Encrypter> KEY`):
  - `boot(BootContext)`, `of(EncryptionConfig)`, `generateKey(Cipher)` (`"base64:" + ...`).
  - Envelope format: base64 of JSON `{"iv":"...","value":"...","mac":"...","tag":"..."}`:
    - CBC: 16-byte random IV (`SecureRandom`), `AES/CBC/PKCS5Padding`, HMAC-SHA256 over
      `ivBase64 + valueBase64` checked in constant time (`MessageDigest.isEqual`), empty `tag`.
    - GCM: 12-byte random IV, `AES/GCM/NoPadding` (128-bit tag split into `value` and `tag`,
      empty `mac`).
  - `encryptString(String)`, `decryptString(String)`, `encrypt(Object)`, `decrypt(String, Class<T>)`.
  - `decryptStringResult(String)` returning `@ValueBased` record `Decrypted(String value, boolean usesPreviousKey)`.
  - Key rotation: always encrypts with the current key; decryption tries the current key then
    each previous key in order. Failure throws `DecryptException` (unchecked).
- `Crypt` final static facade delegating to `Encrypter.KEY.get()`:
  `encryptString`, `decryptString`, `encrypt`, `decrypt`, `generateKey`.
- `Encrypted<T>` (`@ValueBased` record `(T value, boolean usesPreviousKey)`):
  - `Encrypted.of(T value)`
  - `toString()` ALWAYS returns `"Encrypted([redacted])"`.
  - Registered with `Json` via `CryptJsonModule`: serializing an `Encrypted<?>` to JSON throws
    an exception so secrets never leak onto JSON responses by accident (matching Go & Rust).
- `KeyGenerateCommand` (`larajava-console`): `key:generate [--force] [--show]` generates an
  `APP_KEY` for `APP_CIPHER` and prints or writes `.env`.

## 2. Cookies (`io.belac.larajava.http` & `io.belac.larajava.cookie`, in `larajava-core`)

- `SameSite` enum (`io.belac.larajava.http`): `LAX` (`Lax`), `STRICT` (`Strict`), `NONE` (`None`).
- `Cookie` (`@ValueBased` record in `io.belac.larajava.http`):
  `(String name, String value, @Nullable Duration maxAge, @Nullable Instant expires,
  @Nullable String path, @Nullable String domain, boolean secure, boolean httpOnly,
  @Nullable SameSite sameSite)`.
  - Factories: `Cookie.of(name, value, lifetime)`, `Cookie.session(name, value)`,
    `Cookie.forever(name, value)` (400 days), `Cookie.forget(name)` (`maxAge = Duration.ZERO`,
    `expires = Instant.EPOCH`). Defaults: `path = "/"`, `httpOnly = true`, `sameSite = LAX`.
  - Fluent copy methods: `withValue`, `withMaxAge`, `withExpires`, `withPath`, `withDomain`,
    `withSecure`, `withHttpOnly`, `withSameSite`, `isExpired()`.
  - `CookieCodec`: parses RFC 6265 `Cookie` request headers and formats/parses `Set-Cookie`
    response headers without allocating maps until asked.
- `Request` additions (zero overhead when unused):
  - `cookie(String name)` -> `@Nullable String` (lazily parsed from `Cookie` header, or
    overridden by `EncryptCookies`).
  - `cookies()` -> `Map<String, String>`.
  - `withCookies(Map<String, String>)` -> copy carrying decrypted cookies.
  - `hasSession()`, `session()` -> delegates to `Current.hasSession()` / `Current.session()`.
- `Response` additions (keeps 3-field `@ValueBased` record so plain-route allocation stays flat):
  - `withAddedHeader(String name, String value)`
  - `withCookie(Cookie)`, `withCookie(String name, String value)` (replaces any existing
    `Set-Cookie` matching `(name, path, domain)`)
  - `withoutCookie(String name)`, `withoutCookie(Cookie)`
  - `cookies()` -> `List<Cookie>`
  - `with(String key, @Nullable Object value)`, `withInput()`, `withError(String field, String message)`,
    `withErrors(ValidationErrors)` (flash directly onto `Current.session()`).
- `EncryptCookies` (`io.belac.larajava.cookie.EncryptCookies`, implements `Middleware`):
  - `EncryptCookies.defaults()`, `EncryptCookies.except(String... names)`.
  - Name-bound value prefix: `hex(HMAC-SHA256(key, name)) + "|" + value` before encrypting, so
    a cookie copied from one name to another is rejected (cookie-swapping protection).
  - Incoming: decrypts non-excluded cookies; discards tampered/invalid cookies silently so
    `request.cookie(name)` returns `null`.
  - Outgoing: encrypts non-excluded, non-expired `Set-Cookie` values.

## 3. Lottery (`io.belac.larajava.foundation.Lottery`)

- `Lottery` (`@ValueBased` record `(int chances, int outOf)`):
  `Lottery.odds(int chances, int outOf)`, `boolean wins()`. Used for session GC (default 2/100).

## 4. Sessions (`io.belac.larajava.session` in `larajava-core`, DB store in `larajava-database`)

- `SessionConfig` (`@ValueBased` record):
  - `SESSION_DRIVER`: `cookie` (default when unset), `memory`, `file`, `database`
  - `SESSION_LIFETIME`: minutes (default 120)
  - `SESSION_ENCRYPT`: boolean (default false; `cookie` always encrypts)
  - `SESSION_COOKIE`: default `<slug(APP_NAME)>_session`
  - `SESSION_PATH`: default `/`
  - `SESSION_DOMAIN`: `@Nullable String`
  - `SESSION_SECURE_COOKIE`: `@Nullable Boolean` (null = auto from `APP_URL` / request scheme)
  - `SESSION_SAME_SITE`: default `lax`
  - `SESSION_EXPIRE_ON_CLOSE`: default `false`
  - `SESSION_TABLE`: default `sessions`
  - `SESSION_FILES`: default `storage/framework/sessions`
  - `lottery`: default `Lottery.odds(2, 100)`
- `SessionIdentity` (`@ValueBased` record `(@Nullable String userId, @Nullable String ipAddress, @Nullable String userAgent)`).
- `SessionStore` interface:
  - `@Nullable String read(String id, Duration lifetime)`
  - `void write(String id, String payload, Duration lifetime, SessionIdentity identity, boolean existing)`
  - `void destroy(String id)`
  - `default void collectGarbage(Duration lifetime) {}`
  - `default void destroyOthers(String userId, String keepSessionId) {}`
- Built-in stores:
  - `MemorySessionStore` (in-memory, `InstantSource` expiration, GC, `destroyOthers`)
  - `FileSessionStore` (atomic temp-file + rename in `filesDir`, `InstantSource` expiration, GC)
  - `CookieSessionStore` (stores payload in cookie via `StartSession`; enforces 4 KB limit,
    throwing in debug mode / tests when exceeded)
  - `DatabaseSessionStore` + `SessionSchema.createTable()` in `larajava-database` (`sessions`
    table: `id`, `user_id`, `ip_address`, `user_agent`, `payload`, `last_activity`; respects
    `existing` on update; GC + `destroyOthers`).
- `Session` (per-request state, bound via `ScopedValue` inside `StartSession`):
  - `id()`, `token()`, `regenerateToken()`
  - `get(key)`, `get(key, Class<T>)`, `string(key)`, `has(key)`, `exists(key)`, `pull(key, Class<T>)`, `all()` — all support dot notation (`settings.theme`).
  - `put(key, value)` (dot notation)
  - `flash(key, value)`, `now(key, value)`, `reflash()`, `keep(keys...)`
  - `forget(keys...)`, `flush()` (preserves `_token`)
  - `regenerate()` (new ID + new CSRF token + preserves data + destroys old ID)
  - `invalidate()` (clears data + new ID + new CSRF token + destroys old ID)
  - `previousUrl()`, `errors()` (`ValidationErrors`), `old(key)` (`@Nullable String`)
- `SessionManager` (`ServiceKey<SessionManager> KEY`):
  - `boot(BootContext)`, `of(SessionConfig, SessionStore, @Nullable Encrypter, InstantSource)`
  - Supports custom stores via `extend(String name, SessionStore store)` or factory.
- `StartSession` middleware:
  - Loads session from request cookie, binds `Session` in `ScopedValue`, invokes `next`,
    updates `_previous.url` on non-JSON GETs, ages flash data, persists session (encrypting
    when `SESSION_ENCRYPT=true` or `cookie` driver), sets session cookie, runs GC lottery.
- Validation redirect-back (`DefaultExceptionHandler`):
  - When `ValidationException` is thrown on a request where `!request.wantsJson()` and
    `Current.hasSession()`: flashes `_errors` and sanitized `_old_input` (excluding
    `password`, `password_confirmation`, `current_password`, `_token`), and redirects back
    to `Referer` / `session.previousUrl()` / `/` (302).

## 5. CSRF Protection (`io.belac.larajava.http.PreventRequestForgery`)

- Safe methods (`GET`, `HEAD`, `OPTIONS`) pass without verification.
- `PreventRequestForgery.defaults()`, `.except(String... uris)` (glob `*`), `.allowSameSite()`.
- Verification order:
  1. `Sec-Fetch-Site`: `same-origin` passes (`same-site` also passes when `allowSameSite` is on).
  2. Otherwise constant-time comparison against `session.token()` from `_token` input field,
     `X-CSRF-TOKEN` header, or `X-XSRF-TOKEN` header (plain or decrypted cookie value).
  3. Failure throws `HttpException(403, "CSRF token mismatch.", List.of(new Header("X-CSRF-Error", "token-mismatch")))`.
- Response attaches `XSRF-TOKEN` cookie (`HttpOnly = false`, inheriting session cookie defaults).
- Routing & middleware enhancements:
  - `RouteBuilder.withoutMiddleware(String...)` and `withoutMiddleware(Class<? extends Middleware>...)`
  - `MiddlewareRegistry.replace(String alias, Middleware)` and `replace(Class<? extends Middleware>, Middleware)`
  - `HttpException.abortIf`, `HttpException.abortUnless`, `HttpException.withHeader`

## 6. Testing (`larajava-testing`)

- `TestClient`:
  - Maintains a shared cookie jar across requests (`newBrowser()` creates a separate jar).
  - Sends `Sec-Fetch-Site: same-origin` by default (can be overridden/cleared with `withHeader` / `withoutHeader`).
  - `withCookie(name, value)`, `withRawCookie(name, value)`, `withSession(Map<String, Object>)`,
    `from(String referer)`, `postForm(target, Map<String, String>)`, `putForm`, `patchForm`,
    `withoutHeader(String name)`.
- `TestResponse`:
  - `assertCookie(name, expectedValue)` (auto-decrypts if encrypted), `assertCookiePresent(name)`,
    `assertCookieMissing(name)`, `assertCookieExpired(name)`
  - `assertSessionHas(key)`, `assertSessionHas(key, expected)`, `assertSessionMissing(key)`,
    `assertSessionHasErrors(fields...)`
