---
title: Routing
lead: Declare HTTP endpoints, typed parameters, regex constraints, named URLs, route groups, RESTful resources, fallbacks, signed URLs, Wayfinder helpers, and OpenAPI 3.1.0 specs.
---

## Basic Routing

Routes are registered inside `Application.configure(env).withRouting(...)`. You may call `withRouting(...)` multiple times to split routes cleanly across `Web` and `Api` modules.

:::tabs
```java Java 27
public final class Web {
    public static void routes(Router router) {
        router.get("/", req -> Response.html("<h1>Welcome to Tarva</h1>")).name("home");
        router.post("/orders", Orders::store).name("orders.store");
        router.put("/orders/{order}", Orders::update).name("orders.update");
        router.patch("/orders/{order}", Orders::patch);
        router.delete("/orders/{order}", Orders::destroy).name("orders.destroy");
        router.options("/orders", req -> Response.noContent());

        // Match multiple verbs or every verb:
        router.match(Set.of(Method.GET, Method.POST), "/webhook", Webhooks::receive);
        router.any("/debug/echo", req -> Response.text(req.method() + " " + req.path()));

        // Shorthand routes for static views and Inertia pages:
        router.view("/about", "about", Map.of("team", "Tarva"));
        router.inertia("/pricing", "Pricing", Map.of("currency", "USD"));
    }
}
```
```ts TypeScript
import { TarvaResponse, type Router } from "@tarvajs/core";

export function registerWebRoutes(router: Router): void {
  router.get("/", () => TarvaResponse.html("<h1>Welcome to Tarva</h1>")).name("home");
  router.post("/orders", storeOrder).name("orders.store");
  router.put("/orders/{order}", updateOrder).name("orders.update");
  router.patch("/orders/{order}", patchOrder);
  router.delete("/orders/{order}", destroyOrder).name("orders.destroy");
  router.options("/orders", () => TarvaResponse.noContent());
  router.any("/debug/echo", (req) => TarvaResponse.text(`${req.method} ${req.path}`));

  // Shorthand routes for static views, Inertia pages, and redirects:
  router.view("/about", "<h1>About {{team}}</h1>", { team: "Tarva" });
  router.inertia("/pricing", "Pricing", { currency: "USD" });
  router.redirect("/old-docs", "/docs");            // 302 Found
  router.permanentRedirect("/legacy", "/v2");       // 301 Moved Permanently
}
```
:::

### Matching Rules & `HEAD` / `405` Behavior

- **Automatic `HEAD` support:** Every `GET` route automatically answers `HEAD` requests (Tarva strips the response body at finalization while preserving headers and `Content-Length`).
- **405 Method Not Allowed:** If a path matches a route for a different HTTP verb, Tarva returns HTTP `405` with an `Allow` header listing every valid method for that path.
- **Literal vs Dynamic Precedence:** In Java, `RouteTable` indexes literal routes in an `O(1)` map per method so `/posts/create` always beats `/posts/{post}` regardless of declaration order, and duplicate route shapes or duplicate route names fail fast at boot. In TypeScript, routes are matched in declaration order — declare static paths such as `/posts/create` before parameterized paths such as `/posts/{post}`.

## Route Parameters

Capture dynamic path segments using `{name}` placeholders. Parameter values are automatically percent-decoded and accessible on the incoming request.

:::tabs
```java Java 27
router.get("/orgs/{org}/posts/{post}", req -> {
    String org = req.param("org");
    long postId = req.paramLong("post"); // throws 400 if not a valid long
    return Response.json(Map.of("org", org, "post", postId));
});
```
```ts TypeScript
router.get("/orgs/{org}/posts/{post}", (req) => {
  const org = req.param("org");
  const postId = req.paramInt("post");
  return TarvaResponse.json({ org, post: postId });
});
```
:::

:::note Segment & Optional Parameter Rules
Each path segment is either a literal or a `{name}` placeholder (partial segments like `file-{id}.json` are rejected in Java). Neither runtime uses `{param?}` optional path syntax — when a trailing segment is optional, declare two explicit routes pointing at the same handler (for example `/archive` and `/archive/{year}`) or accept an optional query parameter (`req.query("year")`).
:::

## Regular Expression Constraints

Constrain route parameters with `.where(param, regex)` or built-in helper methods. Unmatched constraints continue route lookup and ultimately produce `404 Not Found`.

:::tabs
```java Java 27
router.get("/posts/{id}", Posts::show).whereNumber("id");
router.get("/users/{username}", Users::show).whereAlphaNumeric("username");
router.get("/tags/{slug}", Tags::show).where("slug", "[a-z0-9-]+");
router.get("/invoices/{uuid}", Invoices::show).whereUuid("uuid");
router.get("/locale/{lang}", Home::index).whereAlpha("lang");
```
```ts TypeScript
router.get("/posts/{id}", showPost).whereNumber("id");
router.get("/users/{username}", showUser).whereAlphaNumeric("username");
router.get("/tags/{slug}", showTag).where("slug", "[a-z0-9-]+");
router.get("/invoices/{uuid}", showInvoice).whereUuid("uuid");
router.get("/events/{id}", showEvent).whereUlid("id");
router.get("/status/{state}", listByState).whereIn("state", ["open", "closed", "draft"]);
```
:::

| Helper | Pattern | Java 27 | TypeScript |
|---|---|---|---|
| `where(param, regex)` | Custom regex over full decoded segment | Yes | Yes |
| `whereNumber(param)` | `[0-9]+` / `\d+` | Yes | Yes |
| `whereAlpha(param)` | `[A-Za-z]+` | Yes | Yes |
| `whereAlphaNumeric(param)` | `[A-Za-z0-9]+` | Yes | Yes |
| `whereUuid(param)` | Canonical 36-char UUID | Yes | Yes |
| `whereUlid(param)` | 26-char Crockford Base32 ULID | Via `where(...)` | Yes |
| `whereIn(param, values)` | Escaped exact alternation | Via `where(...)` | Yes |

## Named Routes, `Urls` & `RouteRef`

Name routes with `.name("...")` so links, redirects, and Wayfinder exports survive URI refactors without string duplication.

:::tabs
```java Java 27
// Define a named route and optionally capture a typed RouteRef:
RouteRef POSTS_SHOW = router.get("/posts/{post}", Posts::show)
    .name("posts.show")
    .whereNumber("post")
    .ref();

// Relative path via UrlGenerator (extra keys become query params):
String path = Current.urls().route("posts.show", "post", 42, "tab", "comments");
// "/posts/42?tab=comments"

// Absolute URL using request Host/X-Forwarded-Proto or APP_URL:
String abs = Urls.route("posts.show", "post", 42);
// "https://app.example.com/posts/42"

// Positional, parameter-count-checked URL via RouteRef:
String refUrl = POSTS_SHOW.url(42);
```
```ts TypeScript
router.get("/posts/{post}", showPost)
  .name("posts.show")
  .whereNumber("post");

// Generate URL from the compiled RouteTable (or Current.app().routes()):
const path = Current.app().routes().url("posts.show", { post: 42 });
// "/posts/42"
```
:::

In Java, `UrlGenerator.route(...)` also validates parameter values against each route's `where(...)` constraints and throws `IllegalArgumentException` if a value violates them or a required parameter is missing.

## Route Groups

Share path prefixes, middleware, and (in Java) route-name prefixes across related routes. Groups may be nested arbitrarily deep — prefixes concatenate cleanly and middleware stacks inherit outer-to-inner.

:::tabs
```java Java 27
router.prefix("/api/v1")
    .name("api.")
    .middleware("api", "throttle:120,1")
    .group(api -> {
        api.get("/orders", Orders::index).name("orders.index"); // GET /api/v1/orders, name "api.orders.index"

        api.prefix("/admin")
            .name("admin.")
            .middleware("scopes:admin")
            .group(admin -> {
                admin.get("/audit", Audit::index).name("audit"); // GET /api/v1/admin/audit, name "api.admin.audit"
            });
    });
```
```ts TypeScript
router
  .prefix("/api/v1")
  .middleware("api", "throttle:120,1")
  .group((api) => {
    api.get("/orders", listOrders).name("api.orders.index");

    api
      .prefix("/admin")
      .middleware("scopes:admin")
      .group((admin) => {
        admin.get("/audit", listAudit).name("api.admin.audit");
      });
  });
```
:::

:::note Restricting Routes by Host / Domain
Neither router exposes a separate `.domain(...)` group builder. To restrict an application to approved hostnames (such as `app.example.com` and `*.example.com`), attach `TrustHosts.of(...)` / `trustHosts(...)` as global middleware, or inspect `TrustProxies.host(req)` inside a dedicated route-group middleware.
:::

## Resource & Singleton Routes

Declare full RESTful CRUD endpoints in a single call with `resource` and `apiResource`. Dot-nested names such as `"photos.comments"` automatically expand into nested URIs (`/photos/{photo}/comments/{comment}`).

:::tabs
```java Java 27
// Full web resource (index, create, store, show, edit, update, destroy)
router.resource("posts", r -> r
    .index(Posts::index)
    .create(Posts::create)
    .store(Posts::store)
    .show(Posts::show)
    .edit(Posts::edit)
    .update(Posts::update)
    .destroy(Posts::destroy)
    .middleware("web", "auth"));

// API resource (omits create & edit) with dot-nesting and custom parameter name
router.apiResource("orgs.members", r -> r
    .index(Members::index)
    .store(Members::store)
    .show(Members::show)
    .destroy(Members::destroy)
    .parameter("orgs", "org")
    .only(ResourceAction.INDEX, ResourceAction.STORE, ResourceAction.SHOW, ResourceAction.DESTROY));

// Singleton resource (no ID parameter: /profile, /profile/edit)
router.singleton("profile", r -> r
    .show(Profile::show)
    .edit(Profile::edit)
    .update(Profile::update)
    .destroyable()
    .destroy(Profile::destroy));

// API singleton (show & update; optionally creatable() / destroyable())
router.apiSingleton("billing.settings", r -> r
    .show(BillingSettings::show)
    .update(BillingSettings::update));
```
```ts TypeScript
// Full web resource
router.resource(
  "posts",
  {
    index: listPosts,
    create: createPostForm,
    store: storePost,
    show: showPost,
    edit: editPostForm,
    update: updatePost,
    destroy: destroyPost,
  },
  { middleware: ["web", "auth"] },
);

// API resource (omits create & edit) with dot-nesting & action filters
router.apiResource(
  "photos.comments",
  {
    index: listComments,
    store: storeComment,
    show: showComment,
    destroy: destroyComment,
  },
  {
    only: ["index", "store", "show", "destroy"],
    param: "commentId",
    names: { index: "comments.list" },
  },
);

// Singleton resource (no ID parameter: /profile, /profile/edit)
router.singleton(
  "profile",
  { show: showProfile, edit: editProfile, update: updateProfile, destroy: destroyProfile },
  { destroyable: true },
);

// API singleton (show & update; optionally creatable / destroyable)
router.apiSingleton("billing.settings", {
  show: showBillingSettings,
  update: updateBillingSettings,
});
```
:::

| Action | HTTP Method | Standard Resource URI | Singleton URI | Default Route Name |
|---|---|---|---|---|
| `index` | `GET` / `HEAD` | `/photos` | — | `photos.index` |
| `create` | `GET` / `HEAD` | `/photos/create` | `/profile/create` (if `creatable()`) | `photos.create` |
| `store` | `POST` | `/photos` | `/profile` (if `creatable()`) | `photos.store` |
| `show` | `GET` / `HEAD` | `/photos/{photo}` | `/profile` | `photos.show` |
| `edit` | `GET` / `HEAD` | `/photos/{photo}/edit` | `/profile/edit` | `photos.edit` |
| `update` | `PUT`, `PATCH` | `/photos/{photo}` | `/profile` | `photos.update` |
| `destroy` | `DELETE` | `/photos/{photo}` | `/profile` (if `destroyable()`) | `photos.destroy` |

## Fallback Routes

Register a fallback handler with `router.fallback(...)` to handle unmatched `GET` and `HEAD` requests (for example, custom 404 pages or SPA catch-alls).

- **Longest prefix wins:** A fallback declared inside `router.prefix("/admin").group(...)` handles `/admin/*` before a root fallback.
- **API safety by design:** A root fallback (`/` prefix) **never swallows `/api` or `/api/*`**, so unknown API endpoints always return a clean JSON `404` unless you explicitly declare a fallback inside `prefix("/api")`.
- **Safe methods only:** Non-`GET`/`HEAD` requests (such as `POST` to a typo'd URL) bypass fallbacks and return `404`, avoiding confusing `419` CSRF errors on nonexistent routes.
- **Public files first:** Static files served by `PublicFiles` / `publicFiles` are checked before any fallback runs.

:::tabs
```java Java 27
router.middleware("web").group(web -> {
    web.fallback(req -> Inertia.render("Errors/NotFound").withStatus(404));
});

router.prefix("/api").group(api -> {
    api.fallback(req -> Response.json(404, Map.of("message", "API endpoint not found.")));
});
```
```ts TypeScript
router.middleware("web").group((web) => {
  web.fallback(() => TarvaResponse.html("<h1>Page not found</h1>", 404));
});

router.prefix("/api").group((api) => {
  api.fallback(() => TarvaResponse.json({ message: "API endpoint not found." }, 404));
});
```
:::

## Signed URLs & `ValidateSignature`

Tarva Java includes built-in HMAC-SHA256 signed URLs powered by `APP_KEY` (and verified seamlessly across `APP_PREVIOUS_KEYS` during key rotation). Protect signed endpoints with `ValidateSignature.INSTANCE`, which returns `403 Forbidden` if a URL is tampered with or expired.

```java
// 1. Protect the route with ValidateSignature middleware:
router.get("/unsubscribe/{user}", Unsubscribe::handle)
    .name("unsubscribe")
    .middleware(ValidateSignature.INSTANCE);

// 2. Generate permanent or expiring signed URLs:
String permanent = Urls.signedRoute("unsubscribe", "user", user.id());
String expiring  = Urls.temporarySignedRoute("unsubscribe", Duration.ofMinutes(30), "user", user.id());
String until     = Urls.temporarySignedRouteUntil("unsubscribe", deadline, Map.of("user", user.id()));

// Or via a typed RouteRef:
RouteRef UNSUBSCRIBE = RouteRef.of("unsubscribe", "user");
String url = UNSUBSCRIBE.temporarySignedUrl(Duration.ofHours(24), user.id());

// Manual verification inside a handler:
if (!Urls.hasValidSignature(request)) {
    throw new HttpException(403, "Link expired.");
}
```

:::note Signed URLs in TypeScript
In TypeScript, use `@tarvajs/security`'s `SignedUrl` helper (bound to `APP_KEY`) to sign permanent or expiring URLs and verify incoming requests with constant-time HMAC-SHA256 checks (`SignedUrl.sign(...)`, `SignedUrl.temporarySign(...)`, `SignedUrl.verify(...)`).
:::

## Rate Limiting, Payload Limits & Timeouts

Attach rate limits, per-route body caps (`413 Payload Too Large`), and (in Java) per-route execution timeouts (`504 Gateway Timeout`) directly on routes or groups:

:::tabs
```java Java 27
router.post("/api/exports", Exports::create)
    .middleware(Throttle.perMinute(10).and(Limit.perDay(100)).bucket("exports"))
    .middleware(ConcurrencyLimit.max(2).bucket("exports"))
    .maxBodyBytes(512 * 1024)         // 512 KB cap -> 413 if exceeded
    .timeout(Duration.ofSeconds(15)); // 15s cap -> 504 if exceeded
```
```ts TypeScript
import { concurrencyLimit, throttle } from "@tarvajs/async";

router
  .post("/api/exports", createExport)
  .middleware(
    throttle({ cache, maxAttempts: 10, decaySeconds: 60 }),
    concurrencyLimit({ cache, maxConcurrent: 2, bucket: "exports" }),
  )
  .maxBodyBytes(512 * 1024); // 512 KB cap -> 413 if exceeded
```
:::

See [Rate Limiting](../rate-limiting/) for named limiters, Redis/database stores, and concurrency semaphores.

## Wayfinder TypeScript Helpers & OpenAPI 3.1.0

Both runtimes can compile your `RouteTable` directly into strongly-typed frontend route helpers (Wayfinder) and an **OpenAPI 3.1.0** specification with zero runtime reflection.

:::tabs
```java Java 27
// CLI commands (Java tarva-console):
// ./tarva wayfinder:generate --out resources/js/wayfinder/routes.ts
// ./tarva openapi:generate --out openapi.json --version 1.0.0

// Programmatic Wayfinder generation:
String ts = WayfinderGenerator.generateTypeScript(app.routes());

// Programmatic OpenAPI 3.1.0 with @Input component schemas, served live on a route:
OpenApiGenerator spec = OpenApiGenerator.create("Billing API", "1.0.0")
    .withInputSchema(StorePost_.META);
router.get("/openapi.json", spec.handler(app));
```
```ts TypeScript
import { OpenApiGenerator, WayfinderGenerator } from "@tarvajs/async";
import { TarvaResponse } from "@tarvajs/core";

// Generate typed TypeScript route helpers from the compiled RouteTable:
const tsHelpers = WayfinderGenerator.generate(app.routes());

// Generate or serve an OpenAPI 3.1.0 spec:
const spec = OpenApiGenerator.generate(app.routes(), {
  title: "Billing API",
  version: "1.0.0",
});

router.get("/openapi.json", () => TarvaResponse.json(spec));
```
:::

## Inspecting Registered Routes (`route:list`)

Inspect every compiled route's HTTP methods, URI, name, and middleware stack in both Java (`tarva-console`) and TypeScript (`@tarvajs/console`):

```sh
./tarva route:list
```

```text
METHOD    URI                  NAME           MIDDLEWARE
GET|HEAD  /                    home           web
GET|HEAD  /api/v1/orders       api.orders     api, throttle:120,1
POST      /api/v1/orders       orders.store   api, throttle:120,1

Showing [3] routes
```

In TypeScript (or inside tests in either language), call `app.routes().routes()` to inspect the compiled route list programmatically.
