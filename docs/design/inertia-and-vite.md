# Inertia and Vite

The contract for Inertia pages and Vite assets. The reference is Laravel Go 0.3.0 (`inertia`,
`vite` and the starter app `laravel new --go` makes), which implements the Inertia v3 protocol;
the wire format below is taken from its source so that the stock `@inertiajs/react`,
`@inertiajs/vite` and `laravel-vite-plugin` packages work unchanged against Larajava.

## Shape

| Laravel Go | Larajava |
|---|---|
| `inertia.Render("Users/Show", inertia.Props{"user": user})` | `Inertia.render("Users/Show", "user", user)` or `Inertia.render("Users/Show", Map.of(...))` |
| `inertia.Middleware{Share: share, ErrorPage: "Error"}` appended to `web` | `InertiaMiddleware.builder().share(...).errorPage("Error").build()`, aliased `inertia` and added to the `web` group |
| `inertia.Defer(fn, group)`, `Lazy`, `Optional`, `Always`, `Merge`, `DeepMerge`, `Once` | `Inertia.defer(fn, group)`, `lazy`, `optional`, `always`, `merge`, `deepMerge`, `once`; each returns a `Prop` with the same chained methods (`merge()`, `prepend()`, `appendAt`, `prependAt`, `matchOn`, `as`, `expiresAfter`, `until`, `fresh`, `rescue`) |
| `inertia.Share(r, key, value)`, `Flash`, `Location`, `EncryptHistory`, `ClearHistory`, `PreserveFragment`, `ViewData`, `WithoutSSR` | The same names on `Inertia`, without the request argument (`ScopedValue`) |
| `route.Inertia("/about", "About")` | `router.inertia("/about", "About")` |
| `route.Fallback(handler)` | `router.fallback(handler)` |
| `{{vite "resources/js/app.tsx"}}`, `{{viteReactRefresh}}` in `resources/views/app.html` | `${lv.vite("resources/js/app.tsx")}`, `${lv.viteReactRefresh()}` in the JTE root view `app.jte` |
| `vite.From(r)` | `Vite.current()` |
| `AssertInertia`, `AssertProp`, `AssertPropMissing`, `AssertDeferred`, `AssertFlash`, `ReloadOnly`, `ReloadExcept`, `LoadDeferredProps` | The same on `TestResponse`, in camelCase |

A prop function is a `PropSupplier` (`Object get() throws Exception`); a plain `PropSupplier`
in the props map is lazy, as a bare function is in Go.

## Protocol (package `io.belac.larajava.inertia`)

- **Full visit** (no `X-Inertia` header): the root view (`app` by default) rendered with an
  `InertiaRoot` (`component`, `props`, `url`, `version`, `head`, `body`, `ssr`, `data`). `body`
  is `<script data-page="app" type="application/json">…</script><div id="app"></div>`, with the
  page JSON escaped for HTML (`<`, `>`, `&`, U+2028, U+2029), or the SSR server's markup.
- **Inertia visit**: the page object as JSON with `X-Inertia: true`. Every response through the
  middleware carries `Vary: X-Inertia`.
- **Page object**: `component`, `props`, `url`, `version`, then only when present:
  `sharedProps`, `mergeProps`, `prependProps`, `deepMergeProps`, `matchPropsOn`,
  `deferredProps` (by group), `rescuedProps`, `onceProps` (`{prop, expiresAt}`),
  `clearHistory`, `encryptHistory`, `preserveFragment`, `flash`.
- **Asset version**: an Inertia `GET` whose `X-Inertia-Version` differs gets `409` with
  `X-Inertia-Location: <full URL>` and the handler does not run; flash data is reflashed. The
  version is the FNV-1a 64 hash of the Vite manifest unless `version(...)` is set.
- **Redirects**: after an Inertia `PUT`, `PATCH` or `DELETE`, `302` becomes `303`. A redirect
  whose location has a `#fragment` becomes `409` with `X-Inertia-Redirect`. `Inertia.location`
  is `409` + `X-Inertia-Location` on an Inertia visit and a `302` otherwise.
- **Partial reloads**: honoured when `X-Inertia-Partial-Component` names the rendered
  component: `X-Inertia-Partial-Data` (only), `X-Inertia-Partial-Except`, `X-Inertia-Reset`,
  `X-Inertia-Except-Once-Props`. `always` props are sent regardless; `optional` props only when
  asked for; `defer` props are left out of a full visit and listed in `deferredProps`.
- **Props**: shared props first, the page's own replace them; dotted keys (`auth.user`) nest,
  merging into shared objects even when the parent is lazy. Keys keep the casing written.
- **`errors`**: always present. The session's flashed validation errors, the first message per
  field (every message with `allErrors`), under the bag named by `X-Inertia-Error-Bag` when
  sent.
- **`head`**: the page's head tags as a list of strings, each keyed with `data-inertia`, for
  the client's `serverHead` option. A page or shared prop named `head` is refused.
- **Flash**: `Inertia.flash` keeps JSON in the session under `inertia.flash_data` until a page
  renders it into the page object's `flash`; it survives redirects.
- **Errors**: with `errorPage` set, a response of 400 or above from inside the middleware that
  came from an exception renders that component with `error: {status, message}` (the reason
  phrase; the error's own message on a 403), unless the client wants JSON or it is a 5xx in
  debug. If rendering the error page fails, the original response stands.
- **Validation**: a failed `request.validate` on an Inertia visit redirects back with flashed
  errors, as on any web route: `Request.wantsJson()` is false for a request with `X-Inertia`
  unless its `Accept` names JSON.
- **SSR**: with `INERTIA_SSR=true`, the page JSON is posted to `INERTIA_SSR_URL` (default
  `http://127.0.0.1:13714`) at `/render`, or to the Vite dev server's `/__inertia_ssr` while it
  runs; the reply's `head` and `body` are used. Five-second timeout; any failure is logged and
  the page renders in the browser.

## Vite (package `io.belac.larajava.vite`)

`Vite.of(publicDir)` reads `publicDir/hot` (the dev server's URL) and
`publicDir/build/.vite/manifest.json` or `publicDir/build/manifest.json`.

- `tags(entries...)`: with the dev server, `@vite/client` then each entry; otherwise the
  entries' stylesheets, `modulepreload` links for their imports, then the scripts, in that
  order and without duplicates. An entry missing from the manifest is an error naming it.
- `reactRefresh()`: the React Fast Refresh preamble while the dev server runs, else empty.
- `asset(path)`, `manifestHash()`, `hotUrl()`.
- Tags carry `integrity` when the manifest has it and the nonce set with `Vite.withCspNonce`.
- `Vite.current()` is the service bound to `Vite.KEY`, or `public/` under the working
  directory. Outside debug the hot file and manifest are read once and cached.

## Public files

A `GET` or `HEAD` that matches no route is answered from `public/` (`APP_PUBLIC_DIR`) when the
path names a regular file there: no dotfiles, no `..`, content type from the extension, weak
`ETag` with `304`, and `Cache-Control: public, max-age=31536000, immutable` under
`/build/assets/`. After that comes the fallback route, then the 404. A public file is also
served before a `405`, so a path that only has a `POST` route still serves its file to `GET`.

`router.fallback(handler)` inside a group answers unmatched `GET` and `HEAD` requests under the
group's prefix with the group's middleware; the longest prefix wins and a prefix may have one
fallback. Unlike Laravel Go, a fallback at the root does not answer for `/api`: an unknown API
path gets the JSON `404` without the web middleware (no session, no cookies), unless a fallback
is declared under `/api`.

## Starter and CLI

`lj new` makes an Inertia + React + TypeScript + Tailwind app laid out like Laravel Go's:
`resources/js/app.tsx`, `resources/js/pages/Welcome.tsx` and `Error.tsx`,
`resources/css/app.css`, `resources/views/app.jte`, `vite.config.ts`, `package.json`,
`tsconfig.json`, `public/robots.txt`. The app binds `Encrypter`, `SessionManager` and JTE views,
appends `InertiaMiddleware` (with `Error` as its error page) to the `web` group, and ends that
group with a fallback that throws a `404`, so a missing page renders as the Error component.

`lj dev` runs `npm run dev` (Vite) beside the server when `package.json` has a `dev` script and
`node_modules` is installed, and says what to run when it is not. Vite starts once and is not
restarted when Java changes; on exit its whole process group is stopped and a stale
`public/hot` removed. `lj build` runs `npm run build` before Gradle when `package.json` has a
`build` script.

Without a build (`public/build/manifest.json`) and without the dev server, a view still
renders: `lv.vite(...)` writes `<!-- Vite manifest not found -->`, logs a warning, and the
asset version is empty. So `lj test` passes on a fresh project before `npm install`.

## Not in this cut

Live props (need broadcasting), scroll props (need cursor pagination), `PreserveBigIntegers`,
typed page structs (`RenderPage`), the Inertia DevTools recorder, and Vue or Svelte starters.

## House rules

As everywhere: one top-level type per file, no nested or anonymous classes, `@NullMarked`
packages, no reflection, no `ThreadLocal` (the per-request state is a request attribute), time
from the injected clock, structured logging without values that could be secrets (props are
never logged).
