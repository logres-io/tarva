package dev.seroni.console;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Embedded Seroni quick-reference documentation and coding-agent skill content shipped inside
/// `seroni-console` for offline lookup (`docs`) and agent installation (`skills:install`).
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
        name: seroni
        description: Build, test, and operate Seroni (Java 27 Laravel port) applications following framework conventions.
        ---

        # Seroni Framework Guide

        ## Core Architecture
        - Java 27 (no preview features), Vert.x 5 HTTP server (1 virtual thread per request), Jackson 3 (`Json`), JTE 3 views, Inertia v3 + Vite.
        - Ambient state uses `ScopedValue` (never `ThreadLocal`): `Current`, `DB`, `Auth`, `Session`, `Context`, `Tracer`, `Lang`.
        - Time always comes from injected `InstantSource` (never `Instant.now()`).
        - Every package carries `package-info.java` with `@NullMarked`; records use `@ValueBased`.
        - No nested, inner, local, or anonymous classes — one top-level type per file.

        ## Models & Database
        - Annotate records with `@Model` (`long id`, `UUID id`, or `@UlidKey String id`). `seroni-processor` generates `<Model>_` with typed column descriptors and `<Model>_Rows` mappers + GraalVM `reflect-config.json`.
        - Query via `Models.query(Post.class)` (supports `@SoftDeletes`, `with(...)`, `withCount`, `withSum`/`Avg`/`Min`/`Max`/`Exists`, `has`/`whereHas`/`whereRelation`, `paginate`, `cursorPaginate`).
        - Write via `Models.create`, `update`, `delete`, `forceDelete`, `restore`, `upsert`, `insertMany`, `createRelated`, `associate`, `morphMany`, `morphTo`, `hasManyThrough`, `latestOfMany`.

        ## Routing, Validation & HTTP
        - `Router`: `get`/`post`/`put`/`patch`/`delete`, `resource`/`apiResource`/`singleton`, `route.ref()`, `maxBodyBytes`, `timeout`, `MiddlewareRegistry.parameterized(...)`.
        - Validation: `@Input` records implementing `FormRequest` (`authorize()`, `rules()`, optional `messages()`, `attributes()`, `errorBag()`), `FileRules` for `UploadedFile`, `Validate.input(MyInput.class)`.
        - Responses: `Response.json/text/html/file/download/stream/streamEvents`, `Inertia.render(...)` (`defer`, `merge`, `once`, `scroll`, `live`, typed `InertiaPageRecord`).

        ## Async, Realtime & Observability
        - Queues: `Queue.dispatch`, `Queue.chain(...)`, `Queue.batch(...)` (sync, memory, database, Redis, SQS) with automatic `Context` propagation.
        - Durable workflows: `Workflows.register`, `start`, `signal`, `resumeDueTimers` (`ctx.step`, `ctx.sleep`, `ctx.awaitSignal`).
        - Broadcasting: `Broadcast` + Reverb/Pusher v7 WebSockets (`/app/{appKey}`) + `RedisBroadcaster`.
        - Feature flags: `Feature.define/active/forScope/when`; OAuth: `OAuth.driver("github"|"google")`; Tracing: `TracingMiddleware` + `Tracer` (W3C `traceparent` + OTLP/HTTP JSON); Localisation: `Lang.get/choice` + `SetLocale`.

        ## CLI & Testing
        - `seroni new <app> [--vue|--svelte]`, `seroni dev`, `seroni test`, `seroni build`, `./artisan migrate`, `./artisan make:*`, `./artisan docs <topic>`.
        - Tests use JUnit 6 + AssertJ + `TestClient`, `DatabaseAssertions`, `Factory<T>`, `Application.swap(...)`, and fakes (`HttpFake`, `QueueFake`, `MailFake`, `EventFake`, `StorageFake`, `BroadcastFake`, `FeatureFake`, `OAuthFake`).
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
        - Context: `Context.add("tenant", id)` (auto-emitted by `seroni-logging` and propagated into queued jobs)
        - Logging: `LOG_CHANNEL=stderr|stdout|file|daily|stack|null`, `LOG_FORMAT=text|json`
        - Tracing: `TracingMiddleware.INSTANCE` (W3C `traceparent` + OTLP/HTTP JSON via `OTEL_EXPORTER_OTLP_ENDPOINT`)
        - Features & OAuth: `Feature.define/active/forScope`, `OAuth.driver("github"|"google").redirect()/user(req)`
        - Hashing: `HASH_DRIVER=bcrypt|argon2id`, `Hash.make/check/needsRehash`
        - Localisation: `Lang.get/choice` + `SetLocale` middleware
        """);
    map.put(
        "testing",
        """
        # Testing
        - `TestClient.of(app)`: `get`/`post`/`postForm`/`postMultipart`, `actingAs`, `asInertia`, `assertInertia`
        - `DatabaseAssertions`: `assertDatabaseHas`, `assertSoftDeleted`, `assertModelExists`
        - `Application.swap(ServiceKey, replacement)` for scoped service replacement
        - Built-in fakes: `HttpFake`, `QueueFake`, `MailFake`, `EventFake`, `StorageFake`, `BroadcastFake`, `FeatureFake`, `OAuthFake`, `ProcessFake`
        """);
    return Collections.unmodifiableMap(map);
  }
}
