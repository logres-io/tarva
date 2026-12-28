package dev.tarva.console;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Embedded Tarva quick-reference documentation and coding-agent skill content shipped inside
/// `tarva-console` for offline lookup (`docs`) and agent installation (`skills:install`).
public final class EmbeddedDocs {

  private static final Map<String, String> TOPICS = buildTopics();

  private EmbeddedDocs() {}

  public static List<String> topicNames() {
    return List.copyOf(TOPICS.keySet());
  }

  public static @Nullable String topic(String name) {
    return TOPICS.get(name.trim().toLowerCase(Locale.ROOT));
  }

  public static List<String> search(String query) {
    String q = query.trim().toLowerCase(Locale.ROOT);
    if (q.isEmpty()) {
      return topicNames();
    }
    List<String> hits = new ArrayList<>();
    for (Map.Entry<String, String> entry : TOPICS.entrySet()) {
      if (entry.getKey().contains(q)
          || entry.getValue().toLowerCase(Locale.ROOT).contains(q)) {
        hits.add(entry.getKey());
      }
    }
    return List.copyOf(hits);
  }

  public static String agentSkillMarkdown() {
    return """
        ---
        name: tarva
        description: Build, test, and operate Tarva (Java 27 Laravel port) applications following framework conventions.
        ---

        # Tarva Framework Guide

        ## Core Architecture
        - Java 27 (no preview features), Vert.x 5 HTTP server (1 virtual thread per request), Jackson 3 (`Json`), JTE 3 views, Inertia v3 + Vite, and Datastar 1.0.5 + `tarva-ui` (118 precompiled JTE components).
        - Ambient state uses `ScopedValue` (never `ThreadLocal`): `Current`, `DB`, `Auth`, `Session`, `Context`, `Tracer`, `Lang`, `TrustProxies`.
        - Time always comes from injected `InstantSource` (never `Instant.now()`).
        - Every package carries `package-info.java` with `@NullMarked`; records use `@ValueBased`.
        - Dependencies come from Maven Central under `io.logres.tarva`, pinned by `tarva-bom`; Java packages stay `dev.tarva.*`.
        - No nested, inner, local, or anonymous classes — one top-level type per file.

        ## Models, Optimistic Locking & Typed SQL
        - Annotate records with `@Model` (`long id`, `UUID id`, or `@UlidKey String id`). `tarva-processor` generates `<Model>_` with typed column descriptors and `<Model>_Rows` mappers + GraalVM `reflect-config.json`.
        - Optimistic locking: annotate a `long`/`int` component with `@Version` and add `table.version()` in migrations; stale writes throw `OptimisticLockException` (HTTP `409`), with `Models.updateWithRetry`, `Models.etag`/`withEtag`/`checkIfMatch`.
        - Many databases (one per tenant): share a `SharedConnectionLimit` between pools with `Database.open(config, threads, clock, limit)`.
        - Typed SQL: annotate interfaces with `@SqlQueries` + `@Sql`/`@SqlFile` for compile-time `:param` validation, `IN (:ids)` expansion, optional `schema` table verification, and zero-reflection DTO mappers.
        - Query via `Models.query(Post.class)` (supports `@SoftDeletes`, typed `join`/`leftJoin`/`selectInto`, `set`/`incrementBy`, `with(...)`, `withCount`, `withSum`/`Avg`/`Min`/`Max`/`Exists`, `has`/`whereHas`/`whereRelation`, `paginate`, `cursorPaginate`).

        ## Identity, Post-Quantum Passport, Enterprise OIDC & Webhooks
        - Sealed `Principal` splits B2C (`CustomerPrincipal`), B2B federated (`WorkforcePrincipal`), and first-class M2M `ApplicationPrincipal` (zero-downtime dual-secret rotation via `ApplicationIdentityService` + `DatabaseApplicationIdentityStore`).
        - `PassportManager` + `DatabasePassportStore`: JDK 27 native `Ed25519`, `ML-DSA-44`/`65`/`87`, and `Ed25519+ML-DSA-65` hybrid JWS tokens, `client_credentials`, `authorization_code` + PKCE S256, rotating `refresh_token` with family-reuse revocation, PATs (`tarva_pat_...`), `PassportGuard`, `RequireScopes`.
        - `ExportSigner` & `PqEnvelope`: streaming PQ signed exports (`ExportSignatureManifest`) and `ML-KEM-768`/`1024` + `AES-256-GCM` envelopes.
        - Enterprise OIDC (`dev.tarva.oidc`, separate from consumer `dev.tarva.oauth`): `OidcProviderConfig.entraSingleTenant`/`entraMultiTenant` (`allowedTenantIds` `tid` checks) & `generic` (RS256/ES256/EdDSA/ML-DSA-* JWKS) + `OidcFake`.
        - Signed Webhooks (`dev.tarva.webhook`): `WebhookSigner` & `VerifyWebhookSignature` (HMAC-SHA256 dual-secret + Ed25519 + ML-DSA-65/Hybrid) and RFC 6238 `Totp` / `TwoFactor` / `RequireTwoFactor`.

        ## Routing, Validation, HTTP & UI
        - `Router`: `get`/`post`/`put`/`patch`/`delete`, `resource`/`apiResource`/`singleton`, `route.ref()`, `maxBodyBytes`, `timeout`, `MiddlewareRegistry.parameterized(...)`, `wayfinder:generate` (TypeScript routes), `openapi:generate` (OpenAPI 3.1.0).
        - CORS: `CorsConfig.fromConfig(config)` reads `CORS_*`, with glob and regex origins and Laravel-style `paths`.
        - Production middleware: `HandleCors`, `TrustProxies`, `TrustHosts`, `SecurityHeaders`, `HealthCheck` (`/up`), `MaintenanceMode`, `ByteRanges` (`206`/`416`).
        - Validation: `@Input` records implementing `FormRequest` (`authorize()`, `rules()`, optional `messages()`, `attributes()`, `errorBag()`), `FileRules` for `UploadedFile`, `Validate.input(MyInput.class)`.
        - UI: `Inertia.render(...)` (React/Vue/Svelte + SSR) OR `tarva-ui` Datastar 1.0.5 (`UiAssets`, `UiViews`, `Patches`, 118 `Kit` components, `ClientTheme`, `TarvaDashboard`).

        ## Async, Realtime & Observability
        - Queues: `Queue.dispatch`, `Queue.chain(...)`, `Queue.batch(...)` (sync, memory, database, Redis, SQS) with automatic `Context` propagation.
        - Durable workflows: `Workflows.register`, `start`, `signal`, `resumeDueTimers` (`ctx.step`, `ctx.sleep`, `ctx.awaitSignal`).
        - Scheduler: `ScheduleWorker.of(app).start()` runs it inside the app; add `lockAcrossInstances()` (or `schedule:work --lock`) when more than one instance runs. Register shutdown work with `Application.onClose(...)`.
        - Broadcasting: `Broadcast` + Reverb/Pusher v7 WebSockets (`/app/{appKey}`) + `RedisBroadcaster`.
        - Feature flags: `Feature.define/active/forScope/when`; Consumer OAuth: `OAuth.driver("github"|"google")`; Tracing: `TracingMiddleware` + `Tracer` (W3C `traceparent` + OTLP/HTTP JSON); Localisation: `Lang.get/choice` + `SetLocale`.

        ## CLI & Testing
        - `tarva new <app> [--vue|--svelte|--datastar] [--auth]`, `tarva dev`, `tarva test`, `tarva build [--bundle --aot | --native --pgo]`, `./tarva` / `./artisan migrate`, `make:*` (including `make:queries`, `make:provider`), `wayfinder:generate`, `openapi:generate`, `docs <topic>`.
        - Tests use JUnit 6 + AssertJ + `TestClient`, `DatabaseAssertions`, `Factory<T>`, `Application.swap(...)`, and fakes (`HttpFake`, `QueueFake`, `MailFake`, `EventFake`, `StorageFake`, `BroadcastFake`, `FeatureFake`, `OAuthFake`, `OidcFake`, `ProcessFake`).
        """;
  }

  private static Map<String, String> buildTopics() {
    Map<String, String> map = new LinkedHashMap<>();
    map.put(
        "routing",
        """
        # Routing & Middleware
        - Routes: `router.get("/posts/{id}", handler).name("posts.show")`
        - Resources: `router.resource("posts", handler)` / `apiResource` / `singleton` / `apiSingleton`
        - Typed links: `RouteRef ref = router.get("/posts/{id}", h).ref(); ref.url("id", 42);`
        - Limits: `.maxBodyBytes(1_048_576)` (413) and `.timeout(Duration.ofSeconds(5))` (504)
        - Parameterized middleware: `m.parameterized("role", arg -> new RequireRole(arg))` used as `"role:admin"`
        """);
    map.put(
        "models",
        """
        # Models & Eloquent
        - Define `@Model public record Post(long id, String title, @Nullable Instant deletedAt) {}` (`@SoftDeletes`, `@UlidKey`, `@JsonColumn`)
        - Queries: `Models.query(Post.class).where(Post_.TITLE_COL.eq("Hi")).with("user").cursorPaginate(page)`
        - Relations: `@BelongsTo`, `@HasOne`, `@HasMany`, `@BelongsToMany`, `Models.related`, `createRelated`, `associate`, `morphMany`/`morphTo`, `hasManyThrough`, `latestOfMany`, `pivots`
        - Lifecycle: `Models.observe(Post.class, observer)` and sealed `ModelEvent`s
        """);
    map.put(
        "validation",
        """
        # Validation & Uploads
        - Annotate `@Input public record StorePost(String title) implements FormRequest`
        - Implement `authorize()` and `rules()`; optionally override `messages()`, `attributes()`, and `errorBag()`
        - File uploads: `UploadedFile f = request.file("avatar"); FileRules.image().maxKb(2048).validateOrThrow("avatar", f);`
        """);
    map.put(
        "queues",
        """
        # Queues, Batches & Workflows
        - Dispatch: `Queue.dispatch(job)`, `Queue.of(job).onQueue("high").delay(Duration.ofMinutes(5)).dispatch()`
        - Chains & Batches: `Queue.chain(a, b).onFailure(...).dispatch()`, `Queue.batch(a, b).then(...).finallyDo(...).dispatch()`
        - Drivers: `sync`, `memory`, `database`, `redis`, `sqs`
        - Durable workflows: `Workflows.register`, `start`, `signal`, `resumeDueTimers` (`ctx.step`, `ctx.sleep`, `ctx.awaitSignal`)
        """);
    map.put(
        "inertia",
        """
        # Inertia v3 & Views
        - `Inertia.render("Posts/Index", "posts", Inertia.scroll(paginator), "feed", Inertia.live(channel, "Updated", supplier))`
        - Typed pages: implement `InertiaPageRecord` and pass to `Inertia.render(page)`
        - DevTools: mount `InertiaDevTools` middleware and expose `devTools.handler()`
        - Precompiled JTE views: `JteViewEngine.precompile(...)` and `JteViews.precompiledFromClasspath()`
        """);
    map.put(
        "observability",
        """
        # Observability, Context, Auth & Extras
        - Context: `Context.add("tenant", id)` (auto-emitted by `tarva-logging` and propagated into queued jobs)
        - Logging: `LOG_CHANNEL=stderr|stdout|file|daily|stack|null`, `LOG_FORMAT=text|json`
        - Tracing: `TracingMiddleware.INSTANCE` (W3C `traceparent` + OTLP/HTTP JSON via `OTEL_EXPORTER_OTLP_ENDPOINT`)
        - Features & OAuth: `Feature.define/active/forScope`, `OAuth.driver("github"|"google").redirect()/user(req)` (`email()` is null unless the provider verified it; find returning users by `provider()` + `id()`)
        - Hashing: `HASH_DRIVER=bcrypt|argon2id`, `Hash.make/check/needsRehash`
        - Localisation: `Lang.get/choice` + `SetLocale` middleware
        """);
    map.put(
        "datastar",
        """
        # Datastar 1.0.5, Tarva UI Kit & Dashboard
        - Zero-Node starter: `tarva new myapp --datastar` (uses `tarva-ui` + `tarva-bom`)
        - Core SSE: `Datastar.stream(req, sse -> { sse.patchElements(...); sse.patchSignals(...); })`
        - Component kit (`tarva-ui`): 118 precompiled JTE components (`Kit`, `Props`, `Markup`), `UiAssets.bundled()`, `UiViews.builder(assets)`, `Patches`, `ViewCsp`, per-tenant `ClientTheme`
        - Operational dashboard: `TarvaDashboard.builder().authorize(...).probe("db", ...).traces(exporter).build().routes(router)`
        """);
    map.put(
        "passport",
        """
        # Post-Quantum Passport, Sealed Principals, Enterprise OIDC & Signed Exports
        - Sealed `Principal`: `CustomerPrincipal` (B2C), `WorkforcePrincipal` (B2B federated), `ApplicationPrincipal` (M2M dual-secret rotation via `ApplicationIdentityService` + `DatabaseApplicationIdentityStore`)
        - `PassportManager` + `DatabasePassportStore`: `Ed25519`, `ML-DSA-44`/`65`/`87`, `Ed25519+ML-DSA-65` hybrid tokens, PKCE S256, rotating refresh tokens with family-reuse revocation, PATs (`tarva_pat_...`), `PassportGuard`, `RequireScopes`
        - `ExportSigner` & `PqEnvelope`: streaming PQ signed exports (`ExportSignatureManifest`) and `ML-KEM-768`/`1024` + `AES-256-GCM` envelopes
        - Enterprise OIDC (`dev.tarva.oidc`): `OidcProviderConfig.entraSingleTenant`/`entraMultiTenant` + `generic` + `OidcFake`
        - Signed Webhooks: `WebhookSigner` & `VerifyWebhookSignature` (HMAC-SHA256 dual-secret + Ed25519 + ML-DSA-65/Hybrid)
        - 2FA: `Totp` (RFC 6238), `TwoFactor`, `RequireTwoFactor` middleware
        """);
    map.put(
        "testing",
        """
        # Testing
        - `TestClient.of(app)`: `get`/`post`/`postForm`/`postMultipart`, `actingAs`, `asInertia`, `assertInertia`
        - `DatabaseAssertions`: `assertDatabaseHas`, `assertSoftDeleted`, `assertModelExists`, `assertMaxQueryCount`
        - `Application.swap(ServiceKey, replacement)` for scoped service replacement
        - Built-in fakes: `HttpFake`, `QueueFake`, `MailFake`, `EventFake`, `StorageFake`, `BroadcastFake`, `FeatureFake`, `OAuthFake`, `OidcFake`, `ProcessFake`
        """);
    return Collections.unmodifiableMap(map);
  }
}
