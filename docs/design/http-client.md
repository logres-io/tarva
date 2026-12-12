# Design: HTTP Client (phase 5a)

Reference: Laravel Go (`go.laravel.com/httpclient`, `httpclienttest`) and Laravel Rust (`laravel::http_client`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; virtual
threads (`Threads.virtual("http-client")`) for all I/O; SLF4J structured key-value logging (never
logging secrets or query strings); no `ThreadLocal`; no mocks.

## Package `io.belac.larajava.httpclient` (`larajava-core`)

1. **`HttpClientService`** (`ServiceKey<HttpClientService> KEY`, auto-booted in `ApplicationBuilder`,
   closed on `Application.close()`):
   - Lazily constructs a shared JDK 27 `java.net.http.HttpClient` using `Threads.virtual("http-client")`
     and `connectTimeout` (default 10s), following normal redirects.
   - Holds a `volatile @Nullable HttpFake` slot so tests attach fakes per `Application` instance with
     zero global state (`HttpFake.on(app)`).
2. **`PendingRequest`** (immutable fluent template, safe to share across virtual threads):
   - URL & params: `baseUrl(String)`, `urlParameters(String... pairs)` (`{name}` single-segment
     percent-encoded, `{+name}` unencoded), `query(String, String)`, `query(Map<String, String>)`.
   - Headers & auth: `header(String, String)`, `headers(Map<String, String>)`, `accept(String)`,
     `acceptJson()`, `token(String)`, `basicAuth(String, String)`, `userAgent(String)`, `redactUrl()`.
   - Bodies: `json(Object)`, `form(Map<String, String>)`, `body(byte[], String contentType)`,
     `bodyFile(Path, String contentType)`, `attach(String field, Attachment)` (multipart/form-data).
   - Resilience: `timeout(Duration)` (default 30s), `connectTimeout(Duration)` (default 10s),
     `totalTimeout(Duration)`, `retry(int attempts, Duration... waits)` (honoring `Retry-After` on
     429/503 within budget, skipping sleep when faked), `retryWhen(BiPredicate<Throwable, Integer>)`,
     `ensureSuccessful()`.
   - Hooks: `beforeSending(Consumer<OutgoingRequest>)`, `afterResponse(Consumer<ClientResponse>)`.
   - Execution: `get(url)`, `post(url)`, `put(url)`, `patch(url)`, `delete(url)`, `head(url)`,
     `send(Method, url)`, `getJson(url, Class<T>)`, `postJson`, `putJson`, `patchJson`, `deleteJson`,
     `stream(Method, url)` -> `StreamedResponse`.
3. **`Http`** static facade delegating to `HttpClientService.KEY.get()` and returning `PendingRequest`
   templates.
4. **Responses, Attachments, SSE & Exceptions:**
   - `Attachment` (`@ValueBased` record: `Attachment.of(byte[], filename)`, `Attachment.file(Path)`,
     `.as(filename)`, `.withMime(contentType)`).
   - `ClientResponse` (`@ValueBased` record: `status`, `headers`, `body`, `url`, `successful()`,
     `redirect()`, `failed()`, `clientError()`, `serverError()`, `header(String)`, `text()`,
     `json(Class<T>)`, `ensureSuccessful()`).
   - `StreamedResponse` (`AutoCloseable`: `status()`, `headers()`, `url()`, `body()` `InputStream`,
     `events()` -> `List<SseEvent>` / `forEachEvent(Consumer<SseEvent>)`).
   - `SseEvent` (`@ValueBased` record: `event`, `data`, `id`, `json(Class<T>)`).
   - `HttpConnectionException` (`isTimeout()`), `HttpStatusException` (`response()`),
     `HttpDecodeException`, `StrayRequestException`.
5. **Testing (`HttpFake`):**
   - `HttpFake.on(Application)` installs a fake on that application (fails if installed twice).
   - `respond(String pattern, FakeAnswer)` (`*` wildcard matching anywhere in URL, first match wins).
   - `FakeAnswer` (sealed): `FakeResponse` (`HttpFake.status/text/json`), `FakeConnectionFailure`
     (`HttpFake.failedConnection()`), `FakeSequence` (`HttpFake.sequence(...)` + `.whenEmpty(...)`),
     `FakeCallback` (`HttpFake.callback(Function<RecordedRequest, FakeAnswer>)`).
   - `preventStrayRequests()`, `allowStrayRequests(String... patterns)`.
   - Assertions: `assertSent`, `assertNotSent`, `assertSentCount`, `assertNothingSent`, `sent()`,
     `recorded()`.
