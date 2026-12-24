---
title: HTTP Requests
lead: Inspect paths, headers, cookies, query strings, JSON/form bodies, multipart uploads, client IPs behind trusted proxies, and enforce route-level payload and timeout limits.
---

## Accessing the Request

Every Tarva route handler receives an immutable `Request` (Java) or `TarvaRequest` (TypeScript) as its argument. Anywhere deeper in your call stack — inside services, policies, or view helpers — you can also read the active request from scope via `Current.request()` (Java) or `Current.request()` (TypeScript).

:::tabs
```java Java 27
router.get("/orders/{order}", req -> {
    Method method = req.method();
    String path = req.path();            // "/orders/42" (without query string)
    String rawQuery = req.rawQuery();    // "include=items" or null
    String fullUrl = req.fullUrl();      // "https://app.example.com/orders/42?include=items"
    String routeName = req.routeName();  // "orders.show" (or null if unnamed)
    long orderId = req.paramLong("order");

    return Response.json(Map.of("id", orderId, "route", routeName));
}).name("orders.show");
```
```ts TypeScript
import { TarvaResponse } from "@tarvajs/core";

router.get("/orders/{order}", (req) => {
  const method = req.method;           // "GET"
  const path = req.path;               // "/orders/42" (without query string)
  const rawQuery = req.rawQuery;       // "include=items" or undefined
  const routeName = req.routeName;     // "orders.show" or undefined
  const orderId = req.paramInt("order");

  return TarvaResponse.json({ id: orderId, route: routeName });
}).name("orders.show");
```
:::

Both `paramLong("order")` (Java) and `paramInt("order")` (TypeScript) return HTTP `404 Not Found` if the segment is not a valid integer, matching missing-record behavior cleanly.

## Headers, Bearer Tokens & Cookies

Header lookups are case-insensitive across both runtimes. Cookies are parsed lazily on first access.

:::tabs
```java Java 27
String userAgent = req.header("User-Agent");
List<String> forwarded = req.headers().all("X-Forwarded-For");
String token = req.bearerToken();     // strips "Bearer " prefix, or null
String theme = req.cookie("theme");   // automatically decrypted if EncryptCookies ran
Map<String, String> allCookies = req.cookies();

// Session & authenticated user shortcuts (when StartSession / Auth middleware ran):
if (req.hasSession()) {
    Session session = req.session();
}
User currentUser = req.user(User.class);
```
```ts TypeScript
const userAgent = req.header("user-agent");
const forwarded = req.headersAll("x-forwarded-for");
const token = req.bearerToken();      // strips "Bearer " prefix, or undefined
const theme = req.cookie("theme");
const allCookies = req.cookies();
```
:::

## Content Negotiation (`isJson` & `wantsJson`)

Tarva uses `wantsJson()` consistently across handlers, auth middleware, validation, and error rendering to decide between JSON and HTML/redirect responses:

- **`isJson()`**: Returns `true` when `Content-Type` contains `/json` or `+json` (such as `application/json` or `application/problem+json`).
- **`wantsJson()`**: Returns `true` when any of the following hold:
  1. The `Accept` header contains `/json` or `+json`.
  2. `X-Requested-With: XMLHttpRequest` is sent **and** `Accept` is empty or contains `*/*` (an Inertia XHR request explicitly asks for `text/html`, so `wantsJson()` returns `false`).
  3. The request path is `/api` or starts with `/api/`.

:::tabs
```java Java 27
if (req.wantsJson()) {
    return Response.json(order);
}
return Views.of("orders.show", "order", order);
```
```ts TypeScript
if (req.wantsJson()) {
  return TarvaResponse.json(order);
}
return Kit.page({ title: `Order #${order.id}`, body: renderOrder(order) });
```
:::

## Query Parameters & Typed Query Filters

Read single or repeated query values directly from the request:

:::tabs
```java Java 27
String search = req.query("q");               // first value or null
List<String> tags = req.queryAll("tag");      // every ?tag=a&tag=b value
Map<String, List<String>> all = req.queryMap();
```
```ts TypeScript
const search = req.query("q");                // first value or undefined
const tags = req.queryAll("tag");             // every ?tag=a&tag=b value
const all = req.queryMap();
```
:::

### Lenient `@QueryInput` Binding (Java)

In Java, annotate a record with `@QueryInput` to bind filter, sort, and pagination query strings into a strongly typed record. Components marked `@Nullable` or `@Default(...)` fall back silently when missing or malformed instead of throwing 422, while required components without defaults return `400 Bad Request`:

```java
@QueryInput
public record OrderFilter(
    @Nullable String status,
    @Default("1") int page,
    @Default("25") int perPage,
    @Default("desc") String sort) {}

router.get("/api/orders", req -> {
    OrderFilter filter = req.queryInput(OrderFilter.class);
    return Response.json(Orders.search(filter));
});
```

## Request Bodies, JSON & Forms

Tarva buffers the incoming request body up to the configured limit so handlers and middleware can decode it synchronously with zero stream-consumption hazards.

:::tabs
```java Java 27
byte[] rawBytes = req.body();
String rawText = req.text();

// Decode JSON directly into a record/class (returns 400 if empty or malformed):
CreateOrder payload = req.json(CreateOrder.class);

// Preferred for untrusted input: authorize + validate into a @Input FormRequest (returns 403/422):
StoreOrder validated = req.validate(StoreOrder.class);
```
```ts TypeScript
const rawBytes = req.body;              // Uint8Array
const rawText = req.text();             // UTF-8 string

// Decode JSON directly (throws HttpException 400 if empty or malformed):
const payload = req.json<CreateOrder>();

// Parse application/x-www-form-urlencoded body:
const form = req.form();                // Record<string, string>

// Preferred for untrusted input: authorize + validate with defineFormRequest (returns 403/422):
const validated = await StoreOrder.validate(req);
```
:::

For complete request validation, typed input transformation, and custom rules, see [Validation & Form Requests](../validation/).

## Multipart File Uploads & `FileRules`

Both Java and TypeScript include a built-in RFC 7578 `multipart/form-data` parser (`req.file(...)`, `req.files(...)`, `req.allFiles()`, `req.hasFile(...)`) and magic-byte MIME verification on `UploadedFile`.

Rather than trusting the client-supplied `Content-Type` header alone, `UploadedFile.detectedMimeType()` and `UploadedFile.isImage()` inspect the file's actual magic bytes (PNG, JPEG, GIF, WebP, BMP, SVG, PDF, ZIP, GZIP).

:::tabs
```java Java 27
router.post("/profile/avatar", req -> {
    UploadedFile avatar = FileRules.file()
        .required()
        .image()
        .mimes("png", "jpg", "webp")
        .maxKb(2048)
        .validateOrThrow("avatar", req.file("avatar"));

    // Store with a random collision-resistant filename preserving extension:
    String storedPath = avatar.store("avatars");
    // Or explicit name / named storage disk:
    // String path = avatar.storeAs("avatars", user.id() + "." + avatar.extension());
    // String s3Path = avatar.storeOn("s3", "avatars");

    return Response.json(Map.of(
        "path", storedPath,
        "mime", avatar.detectedMimeType(),
        "size", avatar.size()));
}).maxBodyBytes(5L * 1024 * 1024);
```
```ts TypeScript
import { TarvaResponse, UploadedFile } from "@tarvajs/core";
import { FileRules, Rules, validateAsync } from "@tarvajs/security";

router
  .post("/profile/avatar", async (req) => {
    const { avatar } = await validateAsync(
      { avatar: req.file("avatar") },
      { avatar: Rules.pipe<UploadedFile>(FileRules.image(), FileRules.mimes(["png", "jpg", "webp"]), FileRules.maxBytes(2 * 1024 * 1024)) },
    );

    const storedPath = await avatar.store(storageDisk, "avatars");
    // Or explicit filename:
    // const path = await avatar.storeAs(storageDisk, "avatars", `${user.id}.${avatar.extension()}`);

    return TarvaResponse.json({
      path: storedPath,
      mime: avatar.detectedMimeType(),
      size: avatar.size,
    });
  })
  .maxBodyBytes(5 * 1024 * 1024);
```
:::

### Testing File Uploads

Use `UploadedFile.fake(...)` and `UploadedFile.fakeImage(...)` (which generates a real PNG header so magic-byte image checks pass) with `TestClient.postMultipart(...)` in both runtimes:

:::tabs
```java Java 27
UploadedFile photo = UploadedFile.fakeImage("avatar", "me.png");
UploadedFile doc = UploadedFile.fake("resume", "cv.pdf", 120); // 120 KB valid %PDF- header

TestClient.of(app)
    .postMultipart("/profile/avatar", Map.of("bio", "Engineer"), List.of(photo))
    .assertOk();
```
```ts TypeScript
import { UploadedFile } from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";

const photo = UploadedFile.fakeImage("me.png", 10, 10, "avatar");
const doc = UploadedFile.fake("cv.pdf", 120 * 1024, "application/pdf", "resume");

(
  await TestClient.of(app).postMultipart("/profile/avatar", { bio: "Engineer" }, [photo, doc])
).assertOk();
```
:::

## Body Size Limits & Route Timeouts

Protect your server from oversized payloads and runaway handlers at both the server and route level:

- **Server-wide body limit (Java):** `HTTP_MAX_BODY` (default `2mb`) is enforced at the Vert.x Netty event loop before buffering completes, immediately answering `413 Payload Too Large` and closing the connection.
- **Per-route body limit (Java & TypeScript):** Chain `.maxBodyBytes(bytes)` on any route to enforce a tighter cap (such as `64 * 1024` for a login endpoint or `10 * 1024 * 1024` for uploads, assuming the server limit allows it), throwing `413 Payload Too Large` when exceeded.
- **Per-route handler timeout (Java):** Chain `.timeout(Duration)` on any route to execute the handler on a scoped virtual thread with a hard deadline, interrupting it and returning `504 Gateway Timeout` if it exceeds the budget.

:::tabs
```java Java 27
router.post("/api/import", Imports::run)
    .maxBodyBytes(5L * 1024 * 1024)
    .timeout(Duration.ofSeconds(30));
```
```ts TypeScript
router.post("/api/import", runImport).maxBodyBytes(5 * 1024 * 1024);
```
:::

## Client IP, Trusted Proxies & Trusted Hosts

`request.remoteAddress()` always returns the direct TCP socket peer address and **never** trusts `X-Forwarded-*` headers on its own. Behind a load balancer or reverse proxy (Nginx, ALB, Cloudflare, Envoy), register `TrustProxies` and `TrustHosts` as global middleware:

:::tabs
```java Java 27
// Register globally at the start of the pipeline:
.withMiddleware(m -> m
    .prepend(TrustProxies.of("10.0.0.1", "10.0.0.2")) // or TrustProxies.all()
    .append(TrustHosts.of("app.example.com", "*.example.com")))

// Read resolved forwarded details inside handlers or middleware:
String clientIp = TrustProxies.clientIp(req);
String scheme   = TrustProxies.scheme(req);   // "https" or "http"
boolean secure  = TrustProxies.isSecure(req);
String host     = TrustProxies.host(req);
```
```ts TypeScript
import { TrustProxies, trustHosts, trustProxies } from "@tarvajs/core";

// Supports exact IPs, IPv4/IPv6 CIDR blocks, or "*":
.withMiddleware((m) => {
  m.prepend(
    trustProxies({
      proxies: ["10.0.0.0/8", "fd00::/8"],
      headers: ["for", "proto", "host", "port"],
    }),
  );
  m.append(trustHosts("app.example.com", "*.example.com"));
})

// Read resolved forwarded details inside handlers or middleware:
const clientIp = TrustProxies.clientIp(req);
const scheme   = TrustProxies.scheme();   // "https" or "http"
const secure   = TrustProxies.isSecure();
const host     = TrustProxies.host(req);
const port     = TrustProxies.port();
```
:::

In TypeScript, `trustProxies` walks `X-Forwarded-For` from **right to left**, skipping configured trusted proxy CIDRs so an untrusted client cannot spoof the leftmost IP. `TrustHosts` / `trustHosts` validates the effective host against your allowlist and rejects untrusted `Host` headers with `400 Bad Request`.
