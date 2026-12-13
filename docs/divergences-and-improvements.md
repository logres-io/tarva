# Seroni Divergences & Improvements Over Laravel

Seroni aims for faithful feature parity with Laravel PHP, Laravel Go, and Laravel Rust — while intentionally diverging wherever Java 27's type system, virtual threads, `ScopedValue`, built-in FIPS 203/204 post-quantum cryptography, or enterprise security lessons let us build something cleaner, faster, or safer.

This document tracks every deliberate divergence and improvement so contributors and adopters know **what differs and why**.

---

## 1. Architecture, Concurrency & Type Safety

| Area | Laravel (PHP / Go / Rust) | Seroni (Java 27) | Why Seroni diverges / improves |
|---|---|---|---|
| **Ambient request/service state** | PHP uses static Facades over a mutable DI container; Go passes `context.Context` everywhere | `ScopedValue` holds the `Application`, `Request`, `ServiceKey` services, `Session`, `Transaction`, `AuthContext`, `Context`, and `JobContext` | Facade-like ergonomics without a service container, without reflection, and with zero `ThreadLocal` leaks across virtual threads. Bindings automatically end when the scope exits. |
| **Immutable `@Model` records & compile-time processor** | PHP ActiveRecord mutates models in place; Go fills structs via reflection; Rust uses proc macros | Java `record`s annotated with `@Model` + `seroni-processor` generating `<Model>_` & `<Model>_Rows` as plain readable `.java` source | Zero runtime reflection, compile-time checked column names, debuggable generated code, and records annotated `@ValueBased` are ready for JEP 401 value classes without breaking user code. |
| **Mandatory `authorize()` on `@Input`** | Laravel Go makes `Authorize` optional; PHP defaults `authorize()` to `false` on generated FormRequests | `FormRequest.authorize()` has no default implementation, so omitting it is a compile error | Matches Laravel Rust's strictness: authorization can never be accidentally forgotten on a form request. |
| **No non-SARGable date helpers** | Laravel provides `whereDate`, `whereYear`, `whereMonth`, `whereDay`, `whereTime` | Deliberately omitted | Wrapping indexed columns in SQL functions disables B-tree indexes and causes silent full-table scans in production. Use index-friendly half-open range predicates (`>= start AND < end`) instead. |
| **Virtual-thread-native I/O & custom pool** | PHP uses Swoole/Octane workers; Go uses goroutines; Rust uses Tokio async | Vert.x 5 event loops for I/O + one JDK 27 virtual thread per request; custom zero-`ThreadLocal` `ConnectionPool` (no HikariCP) and custom virtual-thread RESP2 `RedisClient` | Eliminates hidden platform thread pools from third-party libraries, halves tail latency vs HikariCP on 4-CPU Linux benchmarks, and avoids reactive viral coloring in user handlers. |
| **Error handling** | Go returns `(T, error)` tuples; PHP throws exceptions | Unchecked exceptions (`HttpException`, `NotFoundException` → 404, `OptimisticLockException` → 409, `ValidationException` → 422, `TooManyAttemptsException` → 429) | Idiomatic Java keeping handlers concise while ensuring every error renders Laravel-shaped JSON or HTML responses consistently across every middleware layer. |
| **Root `fallback()` leaves `/api` untouched** | Root `route.Fallback` matches every unmatched path including `/api/*` | A root fallback skips `/api` and `/api/*` | Unknown API paths receive clean JSON `404` responses without starting a session or issuing cookies; apps can still declare an explicit fallback inside an `/api` group. |
| **Unattended migrations** | Laravel prompts interactively in production | `migrate` / `migrate:fresh` refuse in production unless `--force` is passed | Safe for CI/CD and containerized deploys where stdin is non-interactive. |

---

## 2. Database & Persistence Improvements

### Automated Optimistic Locking (`@Version`)
Laravel has no built-in optimistic concurrency control (teams hand-roll version checks or pull in third-party packages). Seroni builds it into the ORM and HTTP layer:
- `@Version` on a `long` / `int` model component + `Blueprint.version()` migration helper.
- `Models.update`, `Models.save`, `Models.increment`, `Models.decrement`, and `Models.delete` automatically emit `WHERE version = ?` and increment `version = version + 1` in a single atomic SQL statement.
- Stale writes throw `OptimisticLockException`, which Seroni's exception boundary renders as **HTTP `409 Conflict`** automatically.
- `Models.updateWithRetry(...)` and `Models.retryOnConflict(...)` handle bounded conflict retries cleanly.
- `Models.etag(model)`, `Models.withEtag(response, model)`, and `Models.checkIfMatch(request, model)` wire `@Version` straight into RFC 9110 `ETag` / `If-Match` preconditions (`412 Precondition Failed`).

### Compile-Time Verified Typed SQL (`@SqlQueries`)
While Laravel's query builder and Eloquent cover CRUD well, complex analytics, CTEs, window functions, and reporting queries often fall back to unchecked raw strings. Seroni adds sqlc/JDBI-style compile-time typed SQL without runtime reflection:
- Interfaces annotated with `@SqlQueries` containing `@Sql("...")` or `@SqlFile("sql/...")` methods.
- `seroni-processor` validates every `:param` against method parameters at `javac` time (safely ignoring PostgreSQL `::casts`, SQL comments, and string literals), auto-expands `IN (:ids)` for collections, and optionally validates referenced tables against a `schema = "..."` DDL file during compilation.
- Emits zero-reflection positional row mappers for DTO records, `@Model` records, and scalars, plus GraalVM `reflect-config.json` metadata.
- Complemented by compile-time typed joins (`ModelQuery.join`/`leftJoin`), typed projections (`selectInto`), and typed bulk updates (`TypedColumn.set`/`incrementBy`).

---

## 3. Identity, Enterprise OIDC & Post-Quantum Passport Improvements

### Sealed Principal Model: Splitting B2C, B2B Workforce, and M2M Application Identities
Standard Laravel uses a single flat `Authenticatable` / `users` table for consumers, enterprise SSO staff, and API service accounts. In real multi-tenant B2B/B2C systems this causes recurring flaws (dummy `User` rows for M2M services, password-reset flows accidentally exposed to federated SSO staff, and tenant boundary leaks).

Seroni introduces a **sealed `Principal` hierarchy** (`dev.seroni.identity`):
1. **`CustomerPrincipal` (B2C):** Local credentials (`PasswordHash`), email verification, self-signup, consumer social login (`dev.seroni.oauth`).
2. **`WorkforcePrincipal` (B2B):** Tenant-scoped (`tenantId`), linked to an external enterprise IdP (`identityProviderId`, `externalSubject`), with `managesCredentialsExternally() == true` so local password-reset/change UIs defer to Entra/Okta/FlowCatalyst.
3. **`ApplicationPrincipal` (M2M):** First-class machine-to-machine service identity — **no dummy `User` rows required**. Includes built-in **zero-downtime dual-secret rotation**:
   - `rotateSecret(id)` keeps the previous secret hash active alongside the new secret during partner migration.
   - **Safety guard:** Refuses a second rotation while a previous secret is still active, preventing an admin from silently cutting off a partner mid-migration.
   - `revokePreviousSecret(id)` explicitly ends the grace window once migration completes.
   - Only SHA-256 hashes are ever persisted; plaintext secrets are returned exactly once at creation/rotation.

Because `Principal` is a Java 27 `sealed interface`, handlers and policies can `switch` exhaustively over actor types with compiler guarantees.

### Enterprise OIDC (`dev.seroni.oidc`) Kept Strictly Separate from Consumer Socialite (`dev.seroni.oauth`)
Laravel bundles social logins under Socialite and leaves enterprise OIDC (Microsoft Entra ID multi-tenant `tid` enforcement, JWKS signature verification, nonce binding, group/role claim mapping) to community adapters.

Seroni keeps consumer OAuth (`dev.seroni.oauth`: GitHub, Google, etc.) strictly separate from **Enterprise OIDC (`dev.seroni.oidc`)**:
- Automatic OIDC Discovery (`/.well-known/openid-configuration`) + cached JWKS verification supporting `RS256`, `ES256`, `EdDSA`, and **post-quantum `ML-DSA-*`** ID tokens.
- Mandatory cryptographic `state`, `nonce`, and PKCE `S256`.
- First-class **Microsoft Entra ID** helpers (`OidcProviderConfig.entraSingleTenant(...)` and `entraMultiTenant(...)` with strict `allowedTenantIds` validation against the verified `tid` claim and `{tenantid}` issuer matching).
- Generic OIDC support (FlowCatalyst, Okta, Keycloak, Auth0, Ping) with configurable `roleMapping` and direct conversion to `WorkforcePrincipal`.
- Built-in `OidcFake` for deterministic offline testing.

### Post-Quantum Seroni Passport (`dev.seroni.passport`) & PQ Signed Exports (`dev.seroni.crypto.pq`)
Powered natively by **JDK 27's built-in NIST FIPS 203 & FIPS 204 JCA providers** (zero third-party crypto dependencies):
- **Signing algorithms:** `ED25519` (`EdDSA`), `ML_DSA_44`, `ML_DSA_65` (recommended PQ default), `ML_DSA_87`, and **`HYBRID_ED25519_ML_DSA_65`** (dual classical + post-quantum signature where *both* halves must verify).
- **Zero-downtime `SigningKeyRing`:** Active + grace-period keys with standard JWKS publication (`/.well-known/jwks.json`) and offline `SigningKeyRing.fromJwks(...)` verification.
- **Seroni Passport:** OAuth2 `client_credentials` (for `ApplicationPrincipal`), `authorization_code` with mandatory PKCE `S256`, rotating `refresh_token` with **automatic replay detection** (reusing a consumed refresh token revokes the entire token family), JTI access-token revocation, Sanctum-compatible Personal Access Tokens (`seroni_pat_...`), `PassportGuard`, and `RequireScopes` middleware.
- **Post-Quantum Signed Exports (`ExportSigner`):** Streaming SHA-256 + ML-DSA/hybrid/Ed25519 manifest signing (`ExportSignatureManifest`) for audit logs, compliance reports, and data exports verifiable offline from a public JWKS — without buffering large exports in memory.
- **Quantum-Resistant Envelopes (`PqEnvelope`):** `ML-KEM-768` / `ML-KEM-1024` key encapsulation + `AES-256-GCM` with AAD binding over format, key ID, algorithm, and sorted metadata.

---

## 4. UI & API Ergonomics Improvements

| Area | Laravel | Seroni | Why Seroni improves on it |
|---|---|---|---|
| **Datastar 1.0.5 Hypermedia UI & Component Kit (`seroni-ui`)** | Laravel ships Livewire (PHP-coupled) & Inertia | Ships **both** full Inertia v3 (React/Vue/Svelte + SSR) **and** a dedicated `seroni-ui` module with **Datastar 1.0.5 + 118 precompiled JTE components** (`seroni new --datastar`) + built-in `SeroniDashboard` | Zero-build hypermedia reactivity over SSE (`datastar-patch-elements`, `datastar-patch-signals`) running on JDK 27 virtual threads, with 118 precompiled JTE UI components, `kit.css`, Lucide icon sprite, CodeMirror & Mermaid islands (all pinned by SHA-256), per-tenant `ClientTheme` overrides, strict `ViewCsp`, 482 conformance/XSS tests, and a zero-JS-build operational dashboard (`SeroniDashboard`) for health, routes, queues, and OpenTelemetry traces. |
| **Signed Webhooks (HMAC + Post-Quantum)** | Community packages (`spatie/laravel-webhook-server`) | Built into `dev.seroni.webhook`: `WebhookSigner` & `VerifyWebhookSignature` middleware | Out-of-the-box replay-protected (`X-Seroni-Timestamp`) webhook signing and verification supporting HMAC-SHA256 (with dual-secret grace rotation), `Ed25519`, `ML-DSA-65`, and `Ed25519+ML-DSA-65` hybrid keys. |
| **Wayfinder & OpenAPI 3.1.0 built in** | Separate packages (`laravel/wayfinder`, Scramble/Scribe) | Built directly into `seroni-core` + `seroni-console` (`wayfinder:generate`, `openapi:generate`, `OpenApiGenerator.handler`) | Zero reflection — reads Seroni's compiled `RouteTable` and compile-time `InputMeta` directly to emit typed TypeScript route helpers and valid OpenAPI 3.1.0 specs. |
| **Production HTTP & 2FA built in** | Separate packages (Fortify for TOTP) or framework middleware | Built directly into `seroni-core` & `seroni-database`: `HandleCors`, `TrustProxies` (`ScopedValue`-scoped), `TrustHosts`, `SecurityHeaders`, `HealthCheck` (`/up`), `MaintenanceMode` (with secret cookie bypass), pure-Java RFC 6238 `Totp` + recovery codes, and `DatabasePasswordTokenStore` | Production-ready out of the box with zero extra dependencies. |
| **Deployment packaging (`seroni build`)** | Go/Rust compile single binaries; PHP deploys source + runtime | `seroni build --bundle [--aot]` builds self-contained `jlink` + JDK 27 AOT-cached bundles (~54 MB runtime, ~165 ms start-up); `seroni build --native [--pgo]` builds GraalVM native binaries (~7–9 MB idle RAM, ~28 ms start-up) | Bridges the Java deployment gap so Seroni ships as cleanly as Go and Rust while preserving JVM peak throughput when wanted. |
