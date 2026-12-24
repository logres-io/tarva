---
title: Views, Assets & Datastar SSE
lead: Server-rendered JTE templates with build-time precompilation, HTML head metadata, Vite HMR integration, static public files, XSS-safe TypeScript HTML templates, and Datastar 1.0.5 SSE streaming.
---

## Rendering Views

Tarva Java renders server-side HTML through `Views` (`dev.tarva.view.Views`) backed by [JTE](https://jte.gg/) (`tarva-views`), providing contextual auto-escaping, dot-notation paths, package namespaces, fragments, and Laravel-style template helpers (`lv`). Tarva TypeScript uses `@tarvajs/ui`'s XSS-safe `html` tagged template literal (`SafeHtml`) alongside [UI components](#ui-components), requiring no template compiler or bundler.

:::tabs
```java Java 27
import dev.tarva.foundation.Application;
import dev.tarva.view.ViewRegistry;
import dev.tarva.view.Views;
import dev.tarva.views.jte.JteViews;

// Register JTE views in bootstrap/App:
var app = Application.configure(env)
    .withServices(ViewRegistry.KEY, JteViews.builder()
        .root(Path.of("resources/views"))
        .namespace("billing", Path.of("modules/billing/views"))
        .share("supportEmail", "support@example.com")
        .boot())
    .build();

// Render a 200 OK HTML response:
router.get("/projects", req -> Views.of("projects.index",
    "title", "Projects",
    "projects", projectRepo.all()));

// Or build a customized ViewResponse (fragments, inline errors, status, headers):
router.post("/projects", req -> {
    try {
        Project p = createProject(req);
        return Response.redirect("/projects/" + p.id());
    } catch (ValidationException e) {
        return Views.make("projects.create", "draft", req.all())
            .fragmentIf(Datastar.isDatastarRequest(req), "form")
            .withErrors(e)
            .withStatus(422)
            .toResponse();
    }
});
```
```ts TypeScript
import { TarvaResponse } from "@tarvajs/core";
import { Kit, UiAssets, ViewCsp, cx, escapeHtml, html, rawHtml } from "@tarvajs/ui";

UiAssets.mount(router);

// Tagged `html` automatically escapes every interpolated value unless already SafeHtml:
function projectRow(project: { id: string; name: string; active: boolean }) {
  return html`<tr id="project-${project.id}">
    <td class="${cx("font-medium", !project.active && "opacity-50")}">${project.name}</td>
  </tr>`;
}

router.get("/projects", () => {
  const rows = projects.map(projectRow);
  const page = Kit.page({
    title: "Projects",
    body: html`<h1>Projects</h1>
      <table><tbody>${rows}</tbody></table>`,
  });
  return ViewCsp.apply(page);
});

// Explicitly wrap pre-sanitized HTML when needed (never wrap untrusted user input):
const badge = rawHtml("<strong>PRO</strong>");
const escaped = escapeHtml("<script>alert(1)</script>");
```
:::

### Template Naming, Namespaces & Fragments (Java)

`JteViewEngine` maps logical view names to `.jte` files automatically:

| View Name | Resolved File |
|---|---|
| `"projects.index"` | `resources/views/projects/index.jte` |
| `"projects.create#form"` | `resources/views/projects/create__form.jte` |
| `"billing::invoice"` | `resources/views/vendor/billing/invoice.jte` (override) or `<billing-ns>/invoice.jte` |

Use `Views.share(key, value)` inside middleware to share per-request data with every view rendered during that request, or `Views.render(name, data)` to render a template into trusted `Html` (for emails, reports, or Datastar fragments).

### Built-In Template Helpers (`lv`)

`ViewRegistry` automatically injects a `lv` parameter (`JteHelpers` wrapping `ViewHelpers`) into every rendered JTE template. Markup helpers return `gg.jte.Content` so `${lv.csrfField()}` and `${lv.head()}` render safely without `$unsafe{...}`, while string helpers remain HTML-escaped:

```java Java 27
@import dev.tarva.views.jte.JteHelpers
@param JteHelpers lv
@param String heading

<!doctype html>
<html lang="en">
<head>
    ${lv.head(heading)}
    ${lv.vite("resources/css/app.css", "resources/js/app.ts")}
</head>
<body>
    <form method="post" action="${lv.route("projects.update", "id", 42)}">
        ${lv.csrfField()}
        ${lv.methodField("PUT")}
        <input name="name" value="${lv.old("name", "Default")}" />
        @if(lv.hasError("name"))
            <p class="error">${lv.error("name")}</p>
        @endif
    </form>
</body>
</html>
```

Available `lv` helpers include `csrfField()`, `csrfToken()`, `methodField(method)`, `head()` / `head(title)`, `raw(Html)`, `old(field, fallback)` (never echoes password fields), `selected(field, option, current)`, `checked(field, option, current)`, `error(field)`, `hasError(field)`, `errors()`, `route(name, pairs...)`, `url(path)`, `vite(entries...)`, `viteReactRefresh()`, `viteAsset(path)`, `cspNonce()`, `auth()`, `guest()`, `user(Class)`, `can(userType, ability)`, `cannot(userType, ability)`, `session(key)`, `shared(key)`, `json(value)`, and `appName()`.

## UI Components

Both frameworks ship the same component kit: buttons, form fields, tables, dialogs, menus, charts, calendars, an app shell and more. A component takes its props and its content and returns safe HTML. The kit's stylesheet, icons and Datastar script come from `UiAssets`, so there is no build step.

:::tabs
```java Java 27
import dev.tarva.ui.kit.Kit;
import dev.tarva.ui.kit.Markup;
import dev.tarva.ui.kit.Props;
import gg.jte.Content;

Content status = Kit.badge(new Props.Badge("success", null, null, null), Markup.text("Active"));

Content orders = Kit.barChart(new Props.BarChart(
    "Orders", false, null,
    List.of("Mon", "Tue", "Wed"),
    List.of(new Props.ChartSeries("Orders", List.of(12.0, 18.0, 9.0))),
    false, 0, 0, null, null, null));
```
```ts TypeScript
import { TarvaResponse } from "@tarvajs/core";
import { UiAssets, UiKit, UiTheme, html } from "@tarvajs/ui";

UiAssets.mount(router);

router.get("/projects", () => {
  const rows = projects.map((project) =>
    UiKit.tableRow({}, {
      body: html`
        ${UiKit.tableCell({}, { body: project.name })}
        ${UiKit.tableCell({}, { body: UiKit.badge({ variant: "success" }, { body: "Active" }) })}`,
    }),
  );
  const body = html`
    ${UiKit.pageHeader({ title: "Projects" }, {
      actions: UiKit.button({ attrs: UiKit.openModal("new-project") }, { body: "New project" }),
    })}
    ${UiKit.table({}, { body: html`<tbody>${rows}</tbody>` })}
    ${UiKit.dialog({ id: "new-project", title: "New project", closable: true }, { body: "..." })}`;

  return TarvaResponse.html(
    UiKit.documentPage({ title: "Projects", htmlAttrs: UiTheme.htmlAttrs("system", false) }, { body }).value,
  );
});
```
:::

In TypeScript, your editor lists the components of `UiKit` and the props of each. These rules hold for all of them:

- Text is escaped, in props and in content. Pass markup as `html` or `rawHtml`.
- `attrs` adds attributes, such as `{ "data-on:click": "@post('/ping')" }`. Inline handlers such as `onclick` are refused.
- A link whose scheme could run code, such as `javascript:`, is replaced by a harmless one.
- An unknown variant, or an id or signal name that is not safe inside an expression, throws an error. Do not pass one from a request without checking it.
- Components speak the language of `Messages.current()`. In TypeScript, set it for a request with `Messages.using(messages, () => ...)`. See [Localization](../localization/).

`Kit` in TypeScript is a smaller set of components with shorter options. It remains, and you can use both on a page.

:::note Markdown in TypeScript
`UiKit.markdown` does not parse Markdown. Render it with a parser, clean the result with a sanitiser, and pass it as `UiKit.markdown({}, { html: rawHtml(clean) })`. Without `html`, it shows the source as plain text. Tarva Java parses and cleans the Markdown itself.
:::

## Build-Time JTE Precompilation (Java)

In development (`ctx.config().debug() == true`), `JteViews` compiles `.jte` files on the fly into a temporary class directory. For production JARs, JDK 27 AOT caches, and GraalVM native images, precompile templates at build time so no runtime `javac` is needed:

```java Java 27
// Build-time source generation (invoked by Gradle before Java compilation):
// dev.tarva.views.jte.JteSourceGenerator <sourceDir> <targetJavaDir> [packageName]

// Or precompile directly to bytecode classes:
JteViewEngine.precompile(
    Path.of("resources/views"),
    Map.of("billing", Path.of("modules/billing/views")),
    Path.of("build/jte-classes"));

// Production wiring — load precompiled classes from the classpath (fat JAR / AOT / native):
var app = Application.configure(env)
    .withServices(ViewRegistry.KEY, JteViews.precompiledFromClasspath())
    .build();

// Or load from an external class directory (or toggle via config key `view.precompiled=true`):
var appFromDir = Application.configure(env)
    .withServices(ViewRegistry.KEY, JteViews.precompiled(Path.of("build/jte-classes")))
    .build();
```

## HTML `<head>` Metadata

Both Java (`dev.tarva.head.Head` / `HeadConfig` / `HeadTag`) and TypeScript (`Head`, `HeadConfig`, `HeadTag` in `@tarvajs/ui`) manage document `<title>` templates, `<meta>` descriptions, canonical URLs, Open Graph, Twitter Cards, custom `<meta>`/`<link>` tags, and JSON-LD structured data with XSS escaping:

:::tabs
```java Java 27
import dev.tarva.head.Head;
import dev.tarva.head.HeadConfig;
import dev.tarva.head.HeadTag;

// Register app defaults in bootstrap/App:
var app = Application.configure(env)
    .withServices(HeadConfig.KEY, ctx -> HeadConfig.of(
        Head.builder()
            .titleTemplate("%s · Acme Cloud")
            .siteName("Acme Cloud")
            .twitterCard("summary_large_image")
            .canonicalCurrentUrl("page")
            .build(),
        status -> Head.builder().title("Error " + status).robots("noindex").build()))
    .build();

// Merge page-specific metadata in any handler:
router.get("/articles/{slug}", req -> {
    Article article = articles.findOrFail(req.param("slug"));
    Head.merge(Head.builder()
        .title(article.title())
        .description(article.summary())
        .ogType("article")
        .ogImage(article.coverUrl())
        .tag(HeadTag.meta("author", article.author()))
        .jsonLd(Map.of("@context", "https://schema.org", "@type", "Article", "headline", article.title()))
        .build());
    return Views.of("articles.show", "article", article);
});
```
```ts TypeScript
import { Head, HeadConfig, HeadTag } from "@tarvajs/ui";

// Defaults for every page:
Application.configure(env).withServices(HeadConfig.KEY, () =>
  HeadConfig.of({
    titleTemplate: "%s · Acme Cloud",
    siteName: "Acme Cloud",
    twitterCard: "summary_large_image",
  }),
);

router.get("/articles/{slug}", async (req) => {
  const article = await articles.findOrFail(req.param("slug"));
  Head.merge({
    title: article.title,
    description: article.summary,
    ogType: "article",
    ogImage: article.coverUrl,
    extraTags: [HeadTag.meta("author", article.author)],
    jsonLd: [{ "@context": "https://schema.org", "@type": "Article", headline: article.title }],
  });
  const headHtml = Head.tags(); // SafeHtml ready for <head>
  return renderArticle(article, headHtml);
});
```
:::

In Java, call `${lv.head()}` in JTE templates to emit the escaped HTML block, or `Head.tags()` for Inertia pages. In TypeScript, interpolate `Head.tags()` (a `SafeHtml`) directly inside `html` or your Inertia root template.

## Vite Asset Integration & HMR

Both Java (`dev.tarva.vite.Vite`) and TypeScript (`Vite` in `@tarvajs/ui`) render `<script type="module">`, `<link rel="stylesheet">`, and `<link rel="modulepreload">` tags from Vite's dev server during development (`public/hot`) and from the build manifest in production (with SRI `integrity` attributes, CSP nonces, React Fast Refresh preamble, and deterministic `version()` manifest hashes for Inertia):

:::tabs
```java Java 27
// Customize public directory, build directory, or hot file:
var app = Application.configure(env)
    .withServices(Vite.KEY, ctx -> Vite.of(Path.of("public"))
        .withBuildDir("build")
        .withHotFile(Path.of("public/hot"))
        .withCache(!ctx.config().debug()))
    .build();

// Inside a handler or template:
Vite.withCspNonce(requestNonce);
Html refresh = Vite.current().reactRefresh(); // Put before tags() for React Fast Refresh
Html assets  = Vite.current().tags("resources/css/app.css", "resources/js/app.tsx");
String logo  = Vite.current().asset("resources/images/logo.png");
String hash  = Vite.current().version(); // Manifest SHA hash (default Inertia asset version)
```
```ts TypeScript
import { Vite } from "@tarvajs/ui";

const vite = new Vite({
  publicDir: "public",
  buildDirectory: "build",
  hotFile: "public/hot",
});

const refresh = vite.reactRefresh();
const assets  = vite.tags("resources/css/app.css", "resources/js/app.tsx");
const hash    = vite.version(); // Manifest SHA-256 hash for Inertia versioning
```
:::

## Static Public Files (`PublicFiles` / `publicFiles`)

Both Java (`PublicFiles`, auto-mounted against `APP_PUBLIC_DIR` / `public/`) and TypeScript (`PublicFiles` / `publicFiles(...)` middleware in `@tarvajs/core`) serve static assets for `GET` and `HEAD` requests:

- Serves directory indexes (`index.html`), HTTP byte-range requests (`ByteRanges`), weak `ETag` / `304 Not Modified`, and `X-Content-Type-Options: nosniff`.
- Applies `Cache-Control: public, max-age=31536000, immutable` automatically to fingerprinted Vite bundles under `/build/assets/`.
- Rejects `..` traversal, backslashes, control characters, and dot-prefixed segments so `public/build/.vite/manifest.json` is never exposed.

```ts TypeScript
import { publicFiles } from "@tarvajs/core";

// Mount static file serving for public/ in TypeScript:
appBuilder.withMiddleware((m) => m.append(publicFiles("public")));
```

## Datastar 1.0.5 SSE Streaming

Both Tarva Java (`dev.tarva.datastar.Datastar`) and Tarva TypeScript (`@tarvajs/core`'s `Datastar`) ship a full Datastar 1.0.5 server adapter with signal parsing, SSE morphing (`datastar-patch-elements`), signal merge patching (`datastar-patch-signals`), keep-alive pings, and CSP-safe DOM actions (`redirect`, `replaceUrl`, `focus`, `closeDialog`).

### Serving the Bundled Datastar Asset

If you only need the Datastar 1.0.5 runtime without the full 118-component UI kit, mount `DatastarAssets` in Java (which serves `/tarva-ui/datastar.js` with content-hashed `?v=` URLs, `ETag`, and immutable caching). For the full UI kit (`kit.css`, `datastar.js`, `lucide-sprite.svg`), mount `UiAssets` instead.

:::tabs
```java Java 27
import dev.tarva.datastar.DatastarAssets;

DatastarAssets datastarAssets = DatastarAssets.bundled()
    .withFile("app.css", Files.readAllBytes(Path.of("resources/css/app.css")));
datastarAssets.routes(router); // Registers GET /tarva-ui/{file}

// Embed in HTML <head>:
String scriptTag = datastarAssets.scriptTag(); // <script type="module" src="/tarva-ui/datastar.js?v=...">
```
```ts TypeScript
import { UiAssets } from "@tarvajs/ui";

// Registers GET /_tarva/ui/{file} for kit.css, datastar.js, lucide-sprite.svg, fc-diagram.js
UiAssets.mount(router);
const datastarUrl = UiAssets.url("datastar.js"); // /_tarva/ui/datastar.js?v=<sha256>
```
:::

### Reading Signals & Streaming Patches

`Datastar.signals(req)` reads the `datastar` query parameter on `GET`/`HEAD`/`DELETE` and the JSON request body (capped at `1 MiB` / `413 Payload Too Large`) on all other methods. `Datastar.stream(req, sse -> ...)` sets `Content-Type: text/event-stream; charset=utf-8`, `Cache-Control: no-cache`, `Connection: keep-alive`, and `X-Accel-Buffering: no`, and automatically re-binds the active application scope (`ScopedValue` in Java, `AsyncLocalStorage` in TypeScript) inside the streaming callback.

:::tabs
```java Java 27
import dev.tarva.datastar.Datastar;
import dev.tarva.datastar.ElementPatchMode;
import dev.tarva.datastar.PatchElementsOptions;
import dev.tarva.datastar.PatchSignalsOptions;

record SearchSignals(String query, int page) {}

router.get("/tasks/search", req -> {
    SearchSignals sig = Datastar.signals(req, SearchSignals.class);
    return Datastar.stream(req, sse -> {
        List<Task> hits = tasks.search(sig.query(), sig.page());

        // Patch by element id (default OUTER mode), or render a registered JTE view/fragment:
        sse.patchView("tasks.list#rows", Map.of("tasks", hits));

        // Append with explicit selector, mode, and View Transitions:
        sse.patchElements(
            "<li id=\"notice\">Found " + hits.size() + " tasks</li>",
            PatchElementsOptions.defaults()
                .selector("#notifications")
                .mode(ElementPatchMode.APPEND)
                .useViewTransition(true));

        // Patch client signals (RFC 7386 JSON merge patch):
        sse.patchSignals(Map.of("count", hits.size(), "loading", false));

        // Only initialize missing signals:
        sse.patchSignals("{\"sort\":\"newest\"}", PatchSignalsOptions.defaults().onlyIfMissing(true));

        // CSP-safe browser actions (no inline <script> tag; local paths only):
        sse.replaceUrl("/tasks?q=" + UrlCodec.encodeQuery(sig.query()));
        sse.focus("search-input");
        sse.closeDialog("filter-modal");
        sse.remove("#empty-state");
        sse.ping(); // ": ping\n\n" keep-alive for long-lived streams
    });
});
```
```ts TypeScript
import { Datastar } from "@tarvajs/core";
import { html } from "@tarvajs/ui";

interface SearchSignals {
  query: string;
  page: number;
}

router.get("/tasks/search", (req) => {
  const sig = Datastar.signals<SearchSignals>(req);

  return Datastar.stream(req, async (sse) => {
    const hits = await tasks.search(sig.query, sig.page);

    // Patch elements (default mode: "outer", matching element id):
    await sse.patchElements(
      html`<tbody id="task-rows">
        ${hits.map((t) => html`<tr id="task-${t.id}"><td>${t.title}</td></tr>`)}
      </tbody>`.toString(),
    );

    // Append with explicit selector, mode, and View Transitions:
    await sse.patchElements(`<li id="notice">Found ${hits.length} tasks</li>`, {
      selector: "#notifications",
      mode: "append",
      useViewTransition: true,
    });

    // Patch client signals (RFC 7386 JSON merge patch):
    await sse.patchSignals({ count: hits.length, loading: false });
    await sse.patchSignals({ sort: "newest" }, { onlyIfMissing: true });

    // CSP-safe browser actions (local paths only to prevent open redirects):
    await sse.replaceUrl(`/tasks?q=${encodeURIComponent(sig.query)}`);
    await sse.focus("search-input");
    await sse.closeDialog("filter-modal");
    await sse.remove("#empty-state");
    await sse.ping();
  });
});
```
:::

All eight Datastar 1.0 element patch modes are supported (`outer`, `inner`, `replace`, `prepend`, `append`, `before`, `after`, `remove`), as well as `namespace` (`html`, `svg`, `mathml`), `eventId`, and `retryMillis`. When using Java's `UiViews` (`tarva-ui`), `uiViews.stream(req, patches -> ...)` wraps `ServerSentEventGenerator` in `Patches` with direct JTE `Content` helpers (`outer`, `inner`, `replace`, `append`, `prepend`, `page`, `flash`, `signals`, `redirect`, `replaceURL`, `focus`, `closeDialog`, `remove`, `ping`).
