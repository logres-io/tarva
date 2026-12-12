# Design: Views (JTE) & Head Metadata (phase 4b)

Reference: Laravel Go (`go.laravel.com/view`, `go.laravel.com/head`, `templates`) and Laravel Rust (`laravel::view`, `Engine`, `Html`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; no `ThreadLocal`; no mocks.

## 1. Head metadata (`larajava-core`, package `io.belac.larajava.head`)

- **`CanonicalMode`** (`enum`: `NONE`, `CURRENT_URL`, `EXPLICIT`).
- **`HeadTag`** (`@ValueBased` record for extra `<meta>` / `<link>` tags).
- **`Head`** (`@ValueBased` record holding optional `title`, `titleTemplate`, `description`, `canonicalMode`, `canonicalUrl`, `canonicalKeepQuery`, `robots`, `ogType`, `ogTitle`, `ogDescription`, `ogImage`, `ogUrl`, `siteName`, `twitterCard`, `twitterSite`, `extraTags`, `jsonLd`):
  - `Head.empty()`, `Head.builder()`, `Head.merge(Head override)` (non-null fields override base, lists append).
  - Request-scoped helpers on `Head`: `Head.merge(Head)`, `Head.title(String)`, `Head.current()`, `Head.render()`, `Head.render(String titleOverride)`.
- **`HeadConfig`** (`ServiceKey<HeadConfig> KEY`): default `Head` (default title template `"%s · " + appName`, fallback title `appName`) and optional `IntFunction<Head> errorHead`.
- **`HeadRenderer`**: HTML-escapes every attribute and text node; renders `<title>`, `<meta name="description">`, `<meta name="robots">`, `<link rel="canonical">`, Open Graph `og:*` tags, Twitter `twitter:*` tags, custom tags, and `<script type="application/ld+json">` (escaping `</` as `<\/`).

## 2. View abstractions & helpers (`larajava-core`, package `io.belac.larajava.view`)

- **`Html`** (`@ValueBased` record `(String value)`): trusted raw HTML markup (`Html.raw(String)`, `Html.escape(String)`).
- **`ViewEngine`** (interface): `boolean exists(String name)`, `String render(String name, Map<String, @Nullable Object> params)`.
- **`ViewRegistry`** (`ServiceKey<ViewRegistry> KEY`):
  - Holds one or more `ViewEngine` instances, global shared data (`share(String, Object)`), and optional package namespaces.
  - Merges data with precedence: direct view data > per-request `Views.share(...)` > global shared data.
  - Always injects `ViewHelpers` under `"lv"` (and makes it available statically via `ViewHelpers.current()`).
- **`ViewHelpers`**: Laravel's template helpers bound to the active request/application:
  - `csrfField()` -> `Html` (`<input type="hidden" name="_token" value="...">`)
  - `csrfToken()` -> `String`
  - `methodField(String method)` -> `Html` (`<input type="hidden" name="_method" value="...">`)
  - `old(String field)` / `old(String field, @Nullable Object fallback)` -> `String` (never returns password fields!)
  - `error(String field)` -> `@Nullable String`
  - `errors()` -> `Map<String, List<String>>`
  - `selected(String field, Object option, @Nullable Object current)` / `checked(...)` -> `boolean`
  - `route(String name, Object... params)` / `url(String path)` -> `String`
  - `head()` / `head(String title)` -> `Html`
  - `auth()` / `guest()` / `user(Class<U>)` / `can(Ability<U>)` / `cannot(Ability<U>)`
  - `session(String key)` / `shared(String key)` / `json(Object value)`
- **`ViewBody`** (permitted `ResponseBody` in `io.belac.larajava.http`): carries rendered UTF-8 HTML bytes PLUS view name and direct data map so `TestResponse` can assert `assertViewIs`, `assertViewHas`, `assertViewMissing`, `assertViewPresent` with zero overhead on non-view responses!
- **`Views`** static facade & **`ViewResponse`**:
  - `Views.make(String name)` / `Views.make(String name, Map<String, ?> data)` / `Views.make(String name, Object... keyValues)`
  - Fluent `.with(String key, @Nullable Object value)`, `.withHtml(String key, Html html)`, `.fragment(String block)`, `.fragmentIf(boolean condition, String block)`, `.withErrors(ValidationException)`, `.withStatus(int status)`, `.toResponse()`.
  - `Views.render(String name, ...)` -> `Html` (renders outside or inside a request).
  - `Views.exists(String name)` -> `boolean`.
  - `Views.share(String key, @Nullable Object value)` -> request-scoped shared data.
  - `Router.view(String path, String viewName)` / `Router.view(String path, String viewName, Map<String, ?> data)`.

## 3. JTE engine module (`larajava-views`, package `io.belac.larajava.views.jte`)

- Depends on `larajava-core` and `gg.jte:jte:3.2.5`.
- **`JteViewEngine`** implementing `ViewEngine`:
  - Uses `gg.jte.TemplateEngine` with `ContentType.Html` (contextual HTML/attribute/JS escaping by default).
  - Supports dot-notation (`"admin.profile"` -> `"admin/profile.jte"`), namespaces (`"billing::invoice"` -> checks app override `"vendor/billing/invoice.jte"` before package namespace root!), fragments (`name` + `#fragment` -> `"path/name__fragment.jte"` or named partial), dev-mode hot reload (`APP_DEBUG=true`), and precompiled mode (`JteViewEngine.precompiled(...)`).
  - Wraps `Html` params cleanly via `JteHtmlContent` (`gg.jte.Content`) so trusted `Html` renders unescaped while plain `String` is always contextually escaped!
- **`JteViews`**: boot helpers (`JteViews.directory(Path)` / `JteViews.precompiled(...)` / `JteViews.builder()`).

## 4. Testing (`larajava-testing`)

- `TestResponse`: `assertViewIs(String name)`, `assertViewHas(String path, @Nullable Object expected)`, `assertViewPresent(String path)`, `assertViewMissing(String path)`.
