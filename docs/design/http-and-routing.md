# Design: HTTP, Uploads, Streaming, Routing & Exception Hooks

Packages `io.belac.larajava.http`, `io.belac.larajava.routing`, `io.belac.larajava.foundation`,
`io.belac.larajava.validation`, `io.belac.larajava.http.vertx`, and `io.belac.larajava.testing`.

---

## 1. Multipart File Uploads & File Validation

- **`UploadedFile`** (`@ValueBased` record in `io.belac.larajava.http`):
  - `(String fieldName, String originalName, String contentType, byte[] bytes)`
  - Methods: `size()`, `extension()`, `isEmpty()`, `isImage()` (magic-byte sniffing for PNG, JPEG,
    GIF, WebP, BMP, SVG — never trusts `Content-Type` alone), `detectedMimeType()`, `inputStream()`,
    `hashName()`, `store(String directory)`, `storeAs(String directory, String name)` (saves to
    `Storage.disk()`), `storeOn(String disk, String directory)`.
- **`MultipartParser`** (package-private zero-dep RFC 7578 parser):
  - Parses `multipart/form-data; boundary=...` bodies into text form fields (`Map<String, List<String>>`)
    and uploaded files (`Map<String, List<UploadedFile>>`).
- **`Request` additions:**
  - `Request.file(String name)` → `@Nullable UploadedFile`
  - `Request.files(String name)` → `List<UploadedFile>`
  - `Request.allFiles()` → `Map<String, List<UploadedFile>>`
  - `Request.hasFile(String name)` → `boolean`
  - `Request.form()` automatically parses multipart text fields when `Content-Type` is
    `multipart/form-data`!
- **`FileRules`** (in `io.belac.larajava.validation`):
  - Composable validation helpers for `UploadedFile` in `FormRequest.rules()` or handlers:
    `FileRules.file()`, `.image()`, `.mimes(String... extensions)`, `.mimeTypes(String... types)`,
    `.minKb(long)`, `.maxKb(long)`, `.maxBytes(long)`, `.validate(String field, @Nullable UploadedFile, ValidationErrors)`.
- **`TestClient`:** adds `postMultipart(String uri, Map<String, String> fields, List<UploadedFile> files)`!

---

## 2. File, Download & Streaming / SSE Responses

- **`StreamWriter`** (`@FunctionalInterface`): `void write(OutputStream out) throws Exception`.
- **`SseEvent`** (`@ValueBased` record): `(@Nullable String event, @Nullable String id, @Nullable Long retryMs, String data)` with factory methods `SseEvent.data(String)`, `SseEvent.of(String event, String data)`, `SseEvent.json(String event, Object payload)`, `format()`.
- **`SseWriter`** (`@FunctionalInterface`): `void write(SseStream stream) throws Exception`, where `SseStream` provides `send(SseEvent)`, `send(String data)`, `send(String event, Object json)`, `comment(String)`.
- **`StreamBody`** & **`FileBody`** implementing `ResponseBody`:
  - `FileBody(Path path, long size)`: zero-copy file send (`VertxHttpServer` uses `resp.sendFile(...)`
    with `Content-Length`; `TestClient` reads bytes).
  - `StreamBody(StreamWriter writer)`: chunked streaming (`VertxHttpServer` runs writer on the
    request's virtual thread, flushing chunks back to the Netty event loop; `TestClient` captures
    into `ByteArrayOutputStream`).
- **`Response` factory methods:**
  - `Response.file(Path path)` / `Response.file(Path path, String contentType)`
  - `Response.download(Path path)` / `Response.download(Path path, String downloadName)`
    (sets `Content-Disposition: attachment; filename="..."` with safe filename sanitization)
  - `Response.stream(String contentType, StreamWriter writer)`
  - `Response.streamDownload(String downloadName, String contentType, StreamWriter writer)`
  - `Response.streamEvents(SseWriter writer)` (sets `Content-Type: text/event-stream; charset=utf-8`,
    `Cache-Control: no-cache`, `Connection: keep-alive`, `X-Accel-Buffering: no`)

---

## 3. Resource & Singleton Routes, Parameterized Middleware, Limits, Typed Route Links & Exception Hooks

- **Resource & Singleton Routes (`Router` + `ResourceController` + `ResourceRegistrar`):**
  - `ResourceHandlers` / fluent `ResourceBuilder`:
    - `router.resource("posts", controller)` registers standard 7 REST routes (`index`, `create`,
      `store`, `show`, `edit`, `update`, `destroy`) with conventional names (`posts.index`, etc.)
      and singular parameter (`{post}` via `Inflector`), supports nested resources (`photos.comments`
      → `/photos/{photo}/comments/{comment}`).
    - `router.apiResource("posts", controller)` registers the 5 API routes (omits `create` and `edit`).
    - `router.singleton("profile", controller)` / `router.apiSingleton(...)` registers singleton routes
      (`show`, `edit`, `update`, optionally `creatable()` / `destroyable()`).
    - Supports `.only(...)`, `.except(...)`, `.names(...)`, `.middleware(...)`, `.parameter(...)`.
- **Parameterized Middleware & Per-Route Limits:**
  - `MiddlewareRegistry.parameterized(String alias, Function<String, Middleware> factory)` allows
    `router.get(...).middleware("role:admin", "throttle:60,1")`: when resolving `name:arg`, splits on
    first `:` and invokes the factory once at route-compile time!
  - `RouteBuilder.maxBodyBytes(long bytes)` and `RouteBuilder.timeout(Duration timeout)`: enforced
    on the compiled route wrapper (`413 Payload Too Large` / `504 Gateway Timeout`), zero overhead
    when unset.
- **Typed Route Links (`RouteRef`):**
  - `RouteRef` (`@ValueBased` record `(String name, List<String> paramNames)`), returned by
    `RouteBuilder.ref()` (or constructed statically): `POSTS_SHOW.url(post.id())`,
    `POSTS_SHOW.signedUrl(Duration.ofHours(1), post.id())` — checks parameter count and delegates
    to `Urls`!
- **Exception Hooks (`ExceptionConfiguration` / `ApplicationBuilder.withExceptions(...)`):**
  - `ExceptionConfiguration` fluent builder passed to `ApplicationBuilder.withExceptions(e -> ...)`:
    - `dontReport(Class<? extends Throwable>...)`
    - `reportable(Class<E>, Consumer<E>)` / `reportable(Consumer<Throwable>)`
    - `renderable(Class<E>, BiFunction<Request, E, @Nullable Response>)`
    - `errorView(int status, String viewName)` (renders custom JTE/view page for HTML requests!)
  - Composed cleanly into `DefaultExceptionHandler` (keeping zero overhead on normal happy-path requests).
