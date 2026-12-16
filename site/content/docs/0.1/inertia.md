---
title: Inertia v3
lead: Build React, Vue 3, or Svelte 5 single-page applications backed by server routes and controllers, with full Inertia v3 deferred, merge, once, scroll, live props, SSR, and testing support.
---

## Middleware & Root Setup

Inertia lets you build modern React, Vue 3, or Svelte 5 frontends without writing a separate REST or GraphQL API. Both Tarva Java (`dev.tarva.inertia`) and Tarva TypeScript (`@tarva/ui`) implement the Inertia v3 server protocol:

- Initial HTML root document with `Vary: X-Inertia` and embedded page JSON
- `X-Inertia: true` JSON visits on client navigation
- `X-Inertia-Version` conflict reloads (`409` + `X-Inertia-Location`)
- Automatic `302` → `303` redirect conversion on `PUT`, `PATCH`, and `DELETE` visits
- Partial reloads (`X-Inertia-Partial-Data`, `X-Inertia-Partial-Component`, plus `X-Inertia-Partial-Except` and `X-Inertia-Except-Once-Props` in Java)

Register `InertiaMiddleware` (Java) or `inertiaMiddleware` (TypeScript) after session middleware so shared auth state, flash data, and validation errors flow to every page:

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.inertia.Inertia;
import dev.tarva.inertia.InertiaMiddleware;

var app = Application.configure(env)
    .withMiddleware(m -> m.webDefaults()
        .alias("inertia", InertiaMiddleware.builder()
            .rootView("app")            // resources/views/app.jte (default)
            .rootId("app")              // mount element id (default)
            .share(req -> Map.of(
                "auth", Map.of("user", Inertia.lazy(() -> Auth.user(User.class))),
                "appName", Current.app().name()))
            .errorPage("Error")         // renders 4xx/5xx via Inertia Error component
            .encryptHistory(false)      // set true to encrypt browser history globally
            .allErrors(false)           // set true to send all messages per field
            .build())
        .appendToGroup("web", "inertia"))
    .build();
```
```ts TypeScript
import { inertiaMiddleware, type InertiaPage } from "@tarva/ui";

router.use(
  inertiaMiddleware({
    version: () => process.env["ASSET_VERSION"] ?? "1",
    share: async (req) => ({
      auth: { user: req.header("x-user-id") ?? null },
      appName: "Acme Cloud",
    }),
    rootTemplate: (page: InertiaPage) => `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <script type="module" src="/assets/app.js"></script>
</head>
<body>
  <div id="app" data-page="${escapeHtml(JSON.stringify(page))}"></div>
</body>
</html>`,
  }),
);
```
:::

### Root JTE Template (Java)

On full-page visits, Java renders the configured `rootView` (default `resources/views/app.jte`) with an `InertiaRoot` record passed as `page` and `JteHelpers` passed as `lv`:

```java Java 27
@param dev.tarva.inertia.InertiaRoot page
@param dev.tarva.views.jte.JteHelpers lv
<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1" />
    ${lv.viteReactRefresh()}
    ${lv.vite("resources/js/app.tsx", "resources/js/pages/" + page.component() + ".tsx")}
    ${lv.raw(page.head())}
</head>
<body>
    ${lv.raw(page.body())}
</body>
</html>
```

`page.body()` contains the `<script data-page="app" type="application/json">...</script><div id="app"></div>` mount payload (or SSR-rendered HTML when SSR is active). Pass root-only values (such as a dark-mode class) via `Inertia.viewData("theme", "dark")` and read them in `app.jte` via `page.data().get("theme")` without exposing them to the client bundle.

## Rendering Pages & Typed Page Records

Return `Inertia.render(component, ...)` from any route handler. In Java, you can also implement `InertiaPageRecord` on a Java record so component names and prop keys are type-checked at compile time with zero reflection:

:::tabs
```java Java 27
import dev.tarva.inertia.Inertia;
import dev.tarva.inertia.InertiaPageRecord;

// Compile-time typed page record:
public record ShowProjectPage(Project project, List<Task> tasks) implements InertiaPageRecord {
    @Override public String component() { return "Projects/Show"; }
    @Override public Map<String, Object> toProps() {
        return Map.of("project", project, "tasks", tasks);
    }
}

router.get("/projects/{id}", req -> {
    Project p = projects.findOrFail(req.paramLong("id"));
    return Inertia.render(new ShowProjectPage(p, tasks.forProject(p.id())));
});

// Or render with key-value pairs or a Map:
router.get("/dashboard", req -> Inertia.render("Dashboard",
    "greeting", "Welcome back",
    "auth.canCreate", Auth.can(User.class, Abilities.CREATE_PROJECT)));
```
```ts TypeScript
import { Inertia } from "@tarva/ui";

router.get("/projects/{id}", async (req) => {
  const project = await projects.findOrFail(Number(req.param("id")));
  const projectTasks = await tasks.forProject(project.id);

  return Inertia.render(req, "Projects/Show", {
    project,
    tasks: projectTasks,
  });
});
```
:::

In Java, dotted prop keys such as `"auth.canCreate"` merge cleanly into an existing shared `"auth"` map rather than overwriting it. Note that `"head"` is reserved by Java's `InertiaMiddleware` for server-managed `Head.tags()` metadata.

## Prop Evaluation Strategies

Control exactly when props evaluate and how the Inertia client merges or caches them across visits:

| Helper | Behavior | Availability |
|---|---|---|
| `lazy(fn)` | Evaluated only when sent; skipped on partial reloads asking for other props | Java (`PropSupplier` / TS function prop) |
| `always(valOrFn)` | Sent on every visit, even partial reloads asking for other props | Java & TS |
| `optional(fn)` | Omitted on initial visits; sent only when explicitly requested in a partial reload | Java & TS |
| `defer(fn, group?)` | Omitted on initial visit and advertised in `deferredProps` so the client fetches each group asynchronously | Java & TS |
| `merge(val)` / `deepMerge(val)` | Appends or deep-merges reloaded items on the client (cleared when `X-Inertia-Reset` names the prop) | Java (`merge`, `deepMerge`, `prepend`, `appendAt`, `prependAt`, `matchOn`) & TS (`merge`) |
| `once(valOrFn)` | Cached by the client across visits; supports `.as(key)`, `.expiresAfter(Duration)`, `.until(Instant)`, `.fresh()` | Java |
| `scroll(val, meta?)` | Emits `scrollProps` metadata and append/prepend merge directives for infinite scroll (`Scrollable` paginators or explicit `ScrollMetadata`) | Java & TS |
| `live(channel, event, fn)` | Emits `liveProps` metadata so the client runs a targeted partial reload when a broadcast event arrives | Java & TS |

:::tabs
```java Java 27
import dev.tarva.inertia.Inertia;
import dev.tarva.inertia.ScrollMetadata;
import java.time.Duration;

router.get("/projects", req -> {
    int page = req.queryInt("page", 1);
    return Inertia.render("Projects/Index", Map.of(
        "title", "Projects",
        "items", Inertia.merge(projects.latest()).matchOn("id"),
        "feed", Inertia.scroll(activities.paginate(page)),
        "online", Inertia.live("workspace." + workspaceId, "presence.updated", presence::count),
        "stats", Inertia.defer(analytics::summary, "analytics").rescue(),
        "audit", Inertia.optional(auditLog::recent),
        "plans", Inertia.once(plans::all).expiresAfter(Duration.ofHours(1))));
});
```
```ts TypeScript
import { Inertia } from "@tarva/ui";

router.get("/projects", async (req) => {
  const page = Number(req.query("page") ?? 1);
  const feed = await activities.paginate(page);

  return Inertia.render(req, "Projects/Index", {
    title: "Projects",
    items: Inertia.merge(() => projects.latest()),
    feed: Inertia.scroll(feed, {
      pageName: "page",
      currentPage: page,
      previousPage: page > 1 ? page - 1 : null,
      nextPage: feed.hasMore ? page + 1 : null,
      wrapper: "data",
    }),
    online: Inertia.live(`workspace.${workspaceId}`, "presence.updated", () => presence.count()),
    stats: Inertia.defer(() => analytics.summary(), "analytics"),
    audit: Inertia.optional(() => auditLog.recent()),
    flash: Inertia.always(() => req.header("x-flash") ?? null),
  });
});
```
:::

On Java, `Prop` methods compose fluently: chain `.merge().matchOn("id")`, `.prepend()`, `.appendAt("data")`, `.prependAt("data")`, `.once().as("shared-plans").expiresAfter(Duration.ofHours(1))`, or `.rescue()` (which logs a failing prop supplier and omits the prop instead of failing the entire page).

## Shared Props, Flash, Validation Error Bags & Redirects

In Java, `InertiaMiddleware` automatically shares `errors` as an `always` prop backed by session-flashed `ValidationErrors`. When a client sends `X-Inertia-Error-Bag: createProject`, errors are nested under `{ "createProject": { ... } }`. Enable `.allErrors(true)` on `InertiaMiddlewareBuilder` to send all validation messages per field as arrays instead of only the first message.

Additional per-request Java helpers on `Inertia`:

- `Inertia.share(key, value)` — add a shared prop from middleware or a handler
- `Inertia.flash(key, value)` — flash one-time JSON data into the page's top-level `flash` object (survives redirects, excluded from browser history back/forward)
- `Inertia.location(url)` — force a full browser redirect (returns `409` with `X-Inertia-Location` for Inertia visits, `302` for regular requests)
- `Inertia.encryptHistory()` / `Inertia.clearHistory()` — encrypt browser history state per page or wipe it on sign-out
- `Inertia.preserveFragment()` — carry the `#fragment` across a redirect
- `Inertia.withoutSsr()` — opt an individual page out of SSR

## Asset Versioning & Server-Side Rendering (SSR)

By default on Java, `InertiaMiddleware` uses `Vite.current().version()` (the SHA hash of the Vite build manifest) as the asset version, or you can supply a custom `AssetVersion` lambda or fixed string via `.version(...)`. When an Inertia `GET` request sends a stale `X-Inertia-Version`, Tarva reflashes session data and responds with `409 Conflict` and `X-Inertia-Location`.

To enable SSR in Java, set `INERTIA_SSR=true` (and optionally `INERTIA_SSR_URL`, defaulting to `http://127.0.0.1:13714`):

- In production, `InertiaSsr` POSTs the encoded page JSON to `<INERTIA_SSR_URL>/render` with a 5-second timeout.
- While Vite's dev server is running (`public/hot`), `InertiaSsr` automatically posts to `<hotUrl>/__inertia_ssr`.
- If the SSR server is unreachable, times out, or returns a non-200 status, Tarva logs a single warning line and gracefully falls back to client-side rendering.

## Inertia DevTools (Java)

Attach `dev.tarva.inertia.InertiaDevTools` in development to record a bounded in-memory history (default 100 entries) of recent Inertia visits—capturing timestamp, method, URL, component, status, duration in microseconds, partial reload flag, and prop keys—and expose them as JSON via `.handler()`:

```java Java 27
InertiaDevTools devTools = new InertiaDevTools(200);
// Add `devTools` middleware in development and expose its JSON endpoint:
router.get("/_inertia/devtools", devTools.handler());
```

## Testing Inertia Responses

Both `tarva-testing` and `@tarva/testing` inspect Inertia pages seamlessly whether the response came from a full HTML initial visit or an `X-Inertia: true` JSON visit:

:::tabs
```java Java 27
TestResponse page = client.get("/projects")
    .assertOk()
    .assertInertia("Projects/Index")      // also verifies file exists in resources/js/pages/
    .assertProp("title", "Projects")
    .assertPropCount("items", 2)
    .assertPropMissing("audit")
    .assertDeferred("stats")
    .assertDeferredIn("analytics", "stats");

// Simulate Inertia client partial reload & deferred prop loading:
page.reloadOnly("audit")
    .assertOk()
    .assertPropCount("audit", 5);

page.loadDeferredGroups("analytics")
    .assertOk()
    .assertProp("stats.total", 42);

// Inspect flash data after a redirect:
client.asInertia("v1")
    .post("/projects", Map.of("name", "Apollo"))
    .assertRedirect("/projects");
```
```ts TypeScript
import { expect } from "bun:test";

const res = await client.get("/projects");
res
  .assertOk()
  .assertInertia("Projects/Index", (props, page) => {
    expect(props["title"]).toBe("Projects");
    expect(Array.isArray(props["items"])).toBe(true);
    expect(props["audit"]).toBeUndefined();
    expect(page["deferredProps"]).toEqual({ analytics: ["stats"] });
  });

// Simulate a partial reload for deferred/optional props:
const partial = await client
  .withHeader("X-Inertia", "true")
  .withHeader("X-Inertia-Partial-Component", "Projects/Index")
  .withHeader("X-Inertia-Partial-Data", "stats,audit")
  .get("/projects");

partial.assertOk().assertInertia("Projects/Index", (props) => {
  expect(props["stats"]).toBeDefined();
  expect(props["audit"]).toBeDefined();
});
```
:::
