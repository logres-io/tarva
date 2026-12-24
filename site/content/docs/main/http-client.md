---
title: HTTP Client
lead: Fluent, Laravel-idiomatic outbound HTTP client for both Java 27 and TypeScript with retries, concurrent pools, SSE streaming, automatic W3C traceparent propagation, and zero-network fakes.
---

## Making Requests

Both Tarva Java (`dev.tarva.httpclient.Http`) and Tarva TypeScript (`@tarvajs/core`'s `Http`) provide an identical, immutable fluent API for outbound HTTP. Java runs on JDK 27's virtual-thread-native `HttpClient` (with optional HTTP/3), while TypeScript builds on native Web `fetch` across Node.js and Bun.

:::tabs
```java Java 27
ClientResponse res = Http.withToken(apiKey)
    .timeout(Duration.ofSeconds(5))
    .retry(3, Duration.ofMillis(200))
    .post("https://api.stripe.com/v1/charges", payload);

if (res.successful()) {
    Charge charge = res.json(Charge.class);
}

// Or throw on non-2xx and decode JSON in a single call:
Charge created = Http.withToken(apiKey)
    .postJson("https://api.stripe.com/v1/charges", payload, Charge.class);

Charge fetched = Http.withToken(apiKey)
    .getJson("https://api.stripe.com/v1/charges/ch_1", Charge.class);
```
```ts TypeScript
import { Http } from "@tarvajs/core";

const res = await Http.withToken(apiKey)
  .timeout(5_000)
  .retry(3, 200)
  .post("https://api.stripe.com/v1/charges", payload);

if (res.successful()) {
  const charge = res.json<Charge>();
}

// Or throw on non-2xx and decode JSON in a single call:
const created = await Http.withToken(apiKey)
  .postJson<Charge>("https://api.stripe.com/v1/charges", payload);

const fetched = await Http.withToken(apiKey)
  .getJson<Charge>("https://api.stripe.com/v1/charges/ch_1");
```
:::

`ClientResponse` includes expressive status and body helpers across both languages: `successful()`, `ok()`, `created()`, `accepted()`, `noContent()`, `redirect()`, `failed()`, `clientError()`, `serverError()`, `badRequest()`, `unauthorized()`, `forbidden()`, `notFound()`, `conflict()`, `unprocessableEntity()`, `tooManyRequests()`, `header(name)`, `cookies()`, `text()`, and `json(...)` (plus `jsonList(Class)` and `jsonMap()` in Java).

## Fluent Request Configuration

Every configuration method returns a new immutable `PendingRequest`, making preconfigured API templates safe to store in `ServiceKey` bindings and reuse concurrently.

### Base URLs, Templates, Query & Headers

:::tabs
```java Java 27
PendingRequest github = Http.baseUrl("https://api.github.com")
    .withToken(token)
    .acceptJson()
    .withHeaders(Map.of("X-GitHub-Api-Version", "2022-11-28"));

ClientResponse issues = github
    .withUrlParameters("owner", "tarva", "repo", "core")
    .withQueryParameters(Map.of("state", "open", "per_page", "50"))
    .get("/repos/{owner}/{repo}/issues");

// Basic auth, cookies, or replacing all default headers (including User-Agent):
ClientResponse legacy = Http.withBasicAuth(user, pass)
    .withCookies(Map.of("session", sid), "legacy.example.com")
    .replaceHeaders(Map.of("Accept", "application/xml"))
    .get("https://legacy.example.com/feed");
```
```ts TypeScript
const github = Http.baseUrl("https://api.github.com")
  .withToken(token)
  .acceptJson()
  .withHeaders({ "X-GitHub-Api-Version": "2022-11-28" });

const issues = await github
  .withUrlParameters({ owner: "tarva", repo: "core" })
  .withQueryParameters({ state: "open", per_page: 50 })
  .get("/repos/{owner}/{repo}/issues");

// Basic auth, cookies, or replacing all default headers (including User-Agent):
const legacy = await Http.withBasicAuth(user, pass)
  .withCookies({ session: sid }, "legacy.example.com")
  .replaceHeaders({ Accept: "application/xml" })
  .get("https://legacy.example.com/feed");
```
:::

### Request Bodies, Attachments & Transport Options

Object payloads serialize as JSON by default (`asJson()`). Switch to URL-encoded forms with `asForm()`, or multipart uploads with `asMultipart()` and `attach(...)`. Cross-origin redirects automatically strip `Authorization` and `Cookie` headers.

:::tabs
```java Java 27
// URL-encoded form submission
ClientResponse tokenRes = Http.asForm()
    .post("https://auth.example.com/oauth/token", Map.of(
        "grant_type", "client_credentials",
        "scope", "billing:read"));

// Multipart upload with file attachment
ClientResponse upload = Http.asMultipart()
    .attach("document", Attachment.file(Path.of("invoices/inv-42.pdf")))
    .post("https://api.example.com/uploads", Map.of("customer_id", "cus_42"));

// Redirects, HTTP/3 (JDK 27), self-signed TLS (dev only), and streaming to disk
ClientResponse hop = Http.withoutRedirecting().get("https://example.com/short");
ClientResponse limited = Http.maxRedirects(3).http3().get("https://cdn.example.com/data");
ClientResponse devOnly = Http.withoutVerifying().get("https://localhost:8443/health");

Http.withToken(token)
    .sink(Path.of("/tmp/exports/ledger.csv"))
    .get("https://api.example.com/exports/ledger.csv");
```
```ts TypeScript
import { Attachment, Http } from "@tarvajs/core";

// URL-encoded form submission
const tokenRes = await Http.asForm()
  .post("https://auth.example.com/oauth/token", {
    grant_type: "client_credentials",
    scope: "billing:read",
  });

// Multipart upload with file attachment
const upload = await Http.asMultipart()
  .attach("document", Attachment.file("./invoices/inv-42.pdf"))
  .post("https://api.example.com/uploads", { customer_id: "cus_42" });

// Redirect control and saving response bodies directly to disk
const hop = await Http.withoutRedirecting().get("https://example.com/short");
const limited = await Http.maxRedirects(3).get("https://cdn.example.com/data");

await Http.withToken(token)
  .sink("/tmp/exports/ledger.csv")
  .get("https://api.example.com/exports/ledger.csv");
```
:::

:::note Java-Only Transport Options
`http3()` (opting into JDK 27's HTTP/3 transport) and `withoutVerifying()` (disabling TLS verification for local self-signed endpoints) are available on Tarva Java's `PendingRequest`. `http3()` needs Java 27: on Java 25, which includes GraalVM 25 native images, it throws `UnsupportedOperationException`.
:::

## Timeouts, Retries & Error Handling

Configure per-attempt `timeout(...)`, `connectTimeout(...)`, and an overall retry budget via `totalTimeout(...)`. When `retry(...)` is enabled, Tarva respects `Retry-After` headers (both delta-seconds and HTTP-date formats) on `429` and `503` responses without exceeding your timeout budget.

:::tabs
```java Java 27
ClientResponse res = Http.withToken(apiKey)
    .connectTimeout(Duration.ofSeconds(2))
    .timeout(Duration.ofSeconds(5))
    .totalTimeout(Duration.ofSeconds(20))
    .retry(3, Duration.ofMillis(100), Duration.ofMillis(500))
    .retryWhen((err, attempt) ->
        err instanceof HttpConnectionException
            || (err instanceof HttpStatusException se && se.response().serverError()))
    .ensureSuccessful()
    .get("https://api.example.com/v1/ledger");

// Fluent response error checks without throwing eagerly on the request:
ClientResponse check = Http.get("https://api.example.com/v1/orders/42")
    .onError(r -> LOG.warn("upstream returned {}", r.status()))
    .throwIf(r -> r.status() == 409 || r.serverError());
```
```ts TypeScript
import { Http, HttpConnectionError } from "@tarvajs/core";

const res = await Http.withToken(apiKey)
  .connectTimeout(2_000)
  .timeout(5_000)
  .totalTimeout(20_000)
  .retry(3, [100, 500])
  .retryWhen((err, response) =>
    err instanceof HttpConnectionError || (response?.serverError() ?? false),
  )
  .ensureSuccessful()
  .get("https://api.example.com/v1/ledger");

// Fluent response error checks without throwing eagerly on the request:
const check = (await Http.get("https://api.example.com/v1/orders/42"))
  .onError((r) => console.warn("upstream returned", r.status))
  .throwIf((r) => r.status === 409 || r.serverError());
```
:::

When you want to inspect the final failing response after retries are exhausted on Java, pass `false` as the third argument to `retry(3, Duration.ofMillis(200), false)` or chain `.throwOnRetryFailure(false)`.

## Concurrent Request Pools

Dispatch independent outbound requests in parallel with `Http.pool(...)`. Tarva Java executes each pooled request on its own virtual thread while inheriting the caller's `Application`, `HttpFake`, and `TraceContext`; Tarva TypeScript settles all pooled requests concurrently via `Promise.all` inside the active `AsyncLocalStorage` scope.

:::tabs
```java Java 27
Map<String, ClientResponse> responses = Http.pool(pool -> {
    pool.as("profile").withToken(token).get("https://api.example.com/me");
    pool.as("orders").withToken(token).get("https://api.example.com/orders");
    pool.as("billing").timeout(Duration.ofSeconds(3)).get("https://api.example.com/billing");
});

Profile profile = responses.get("profile").ensureSuccessful().json(Profile.class);
List<Order> orders = responses.get("orders").ensureSuccessful().jsonList(Order.class);
```
```ts TypeScript
const responses = await Http.pool((pool) => {
  pool.as("profile").withToken(token).get("https://api.example.com/me");
  pool.as("orders").withToken(token).get("https://api.example.com/orders");
  pool.as("billing").timeout(3_000).get("https://api.example.com/billing");
});

const profile = responses.profile!.ensureSuccessful().json<Profile>();
const orders = responses.orders!.ensureSuccessful().json<Order[]>();
```
:::

## Streaming & Server-Sent Events (SSE)

Use `stream(method, url)` to read large bodies or Server-Sent Events (such as LLM token streams) without buffering the full payload in memory. Both runtimes include a WHATWG-compliant SSE parser via `forEachEvent(...)` and `events()`.

:::tabs
```java Java 27
try (StreamedResponse stream = Http.withToken(apiKey)
        .json(Map.of("model", "gpt-5", "stream", true))
        .stream(Method.POST, "https://api.example.com/v1/responses")) {

    stream.forEachEvent(ev -> {
        if (!"[DONE]".equals(ev.data())) {
            Delta delta = ev.json(Delta.class);
            sink.write(delta.text());
        }
    });
}

// Or collect all events into a List<SseEvent>:
try (StreamedResponse stream = Http.stream(Method.GET, "https://api.example.com/events")) {
    List<SseEvent> all = stream.events();
}
```
```ts TypeScript
const stream = await Http.withToken(apiKey)
  .json({ model: "gpt-5", stream: true })
  .stream("POST", "https://api.example.com/v1/responses");

try {
  for await (const ev of stream.events()) {
    if (ev.data !== "[DONE]") {
      const delta = ev.json<Delta>();
      sink.write(delta.text);
    }
  }
} finally {
  await stream.close();
}

// Or process events via callback:
await stream.forEachEvent((ev) => {
  console.log(ev.event, ev.data);
});
```
:::

## Automatic W3C `traceparent` Propagation & Hooks

When an active trace context is present (via `Tracer.currentContext()` in Java or `Context.get("trace_id")` / `Context.get("span_id")` in TypeScript), Tarva automatically injects a W3C `traceparent` header on every outbound request unless you explicitly supply one.

Attach `beforeSending(...)` and `afterResponse(...)` hooks for signing, custom telemetry, or auditing, and call `redactUrl()` to strip the URL path (in addition to credentials and query strings, which are always stripped) from debug logs and exception messages:

:::tabs
```java Java 27
ClientResponse res = Http.baseUrl("https://api.partner.com")
    .redactUrl()
    .beforeSending(req -> req.setHeader("X-Signature", sign(req.body())))
    .afterResponse(r -> metrics.recordUpstream(r.url(), r.status()))
    .post("/webhooks/" + secretToken, payload);
```
```ts TypeScript
const res = await Http.baseUrl("https://api.partner.com")
  .redactUrl()
  .beforeSending((req) => {
    req.setHeader("X-Signature", sign(req.body));
  })
  .afterResponse((r, req) => {
    metrics.recordUpstream(req.url, r.status);
  })
  .post(`/webhooks/${secretToken}`, payload);
```
:::

## Zero-Network Testing (`HttpFake`)

`HttpFake` is scoped per `Application` instance so parallel tests never interfere with each other. Install a fake with `HttpFake.on(app)` or `Http.fake(...)` inside an application scope, stub wildcard URL patterns with `json`, `text`, `status`, `sequence`, `callback`, or `failedConnection`, block accidental live calls with `preventStrayRequests()`, and assert recorded traffic.

:::tabs
```java Java 27
var fake = HttpFake.on(app)
    .preventStrayRequests()
    .allowStrayRequests("http://127.0.0.1:*")
    .respond("https://api.stripe.com/v1/charges*", HttpFake.sequence(
        HttpFake.status(503).withHeader("Retry-After", "0"),
        HttpFake.json(Map.of("id", "ch_123", "paid", true))))
    .respond("https://api.example.com/status", HttpFake.text("ok"))
    .respond("https://api.example.com/echo*", HttpFake.callback(req ->
        HttpFake.json(Map.of("method", req.method().name(), "url", req.url()))))
    .respond("https://offline.example.com/*", HttpFake.failedConnection());

// Inside app.run(...) / TestClient request:
// Http.fake(Map.of("https://api.stripe.com/*", HttpFake.json(Map.of("id", "ch_123"))));

fake.assertSentCount(2)
    .assertSent(req -> req.url().contains("/v1/charges") && req.hasHeader("Authorization"))
    .assertSentInOrder(
        req -> req.url().contains("/v1/charges"),
        req -> req.url().contains("/v1/charges"))
    .assertNotSent(req -> req.url().contains("admin"));
```
```ts TypeScript
import { Http, HttpFake } from "@tarvajs/core";

const fake = HttpFake.on(app)
  .preventStrayRequests()
  .allowStrayRequests("http://127.0.0.1:*")
  .respond(
    "https://api.stripe.com/v1/charges*",
    HttpFake.sequence(
      HttpFake.status(503, { "Retry-After": "0" }),
      HttpFake.json({ id: "ch_123", paid: true }),
    ),
  )
  .respond("https://api.example.com/status", HttpFake.text("ok"))
  .respond(
    "https://api.example.com/echo*",
    HttpFake.callback((req) => HttpFake.json({ method: req.method, url: req.url })),
  )
  .respond("https://offline.example.com/*", HttpFake.failedConnection());

// Or inside an application scope using the static facade:
// Http.fake({ "https://api.stripe.com/*": HttpFake.json({ id: "ch_123" }) });

fake
  .assertSentCount(2)
  .assertSent((req) => req.url.includes("/v1/charges") && req.hasHeader("authorization"))
  .assertSentInOrder([
    (req) => req.url.includes("/v1/charges"),
    (req) => req.url.includes("/v1/charges"),
  ])
  .assertNotSent((req) => req.url.includes("admin"));
```
:::

When no outbound calls should happen at all, call `fake.assertNothingSent()` (or `Http.assertNothingSent()`).
