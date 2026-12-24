---
title: HTTP Responses
lead: Return text, HTML, JSON records, cookies, flashed redirects, views, file downloads, chunked streams, Server-Sent Events, RFC 9110 byte ranges, and cached static files.
---

## Creating Responses

Responses in both Java (`dev.tarva.http.Response`) and TypeScript (`@tarvajs/core`'s `TarvaResponse`) are **immutable value objects**. Every fluent modifier (`withStatus`, `withHeader`, `withAddedHeader`, `withCookie`) returns a new instance without mutating the original.

:::tabs
```java Java 27
// Plain text, HTML, JSON (records, Maps, Lists, POJOs), raw bytes, and empty statuses:
Response text  = Response.text("Hello, Tarva");                       // 200 text/plain; charset=utf-8
Response html  = Response.html("<h1>Hello</h1>");                     // 200 text/html; charset=utf-8
Response json  = Response.json(new OrderDto(42, "paid"));             // 200 application/json
Response created = Response.json(201, Map.of("id", 42));              // 201 application/json
Response png   = Response.bytes(200, bytes, "image/png");
Response empty = Response.noContent();                                // 204
Response accepted = Response.status(202);                             // 202 empty body
```
```ts TypeScript
import { TarvaResponse } from "@tarvajs/core";

const text     = TarvaResponse.text("Hello, Tarva");                  // 200 text/plain; charset=utf-8
const html     = TarvaResponse.html("<h1>Hello</h1>");                // 200 text/html; charset=utf-8
const json     = TarvaResponse.json({ id: 42, status: "paid" });      // 200 application/json; charset=utf-8
const created  = TarvaResponse.json({ id: 42 }, 201);                 // 201 application/json; charset=utf-8
const png      = TarvaResponse.bytes(200, bytes, "image/png");
const empty    = TarvaResponse.noContent();                           // 204
const accepted = TarvaResponse.status(202);                           // 202 empty body
```
:::

## Attaching Headers & Cache Control

Use `withHeader(name, value)` to set or replace a header (case-insensitively), and `withAddedHeader(name, value)` when multiple headers with the same name must coexist (such as `Link` or `Set-Cookie`).

:::tabs
```java Java 27
return Response.json(order)
    .withHeader("ETag", OptimisticLock.etag(order.version()))
    .withHeader("Cache-Control", "private, max-age=60")
    .withHeader("Vary", "Accept, Authorization")
    .withAddedHeader("Link", "</api/orders?page=2>; rel=\"next\"");
```
```ts TypeScript
return TarvaResponse.json(order)
  .withHeader("ETag", OptimisticLock.etag(order.version))
  .withHeader("Cache-Control", "private, max-age=60")
  .withHeader("Vary", "Accept, Authorization")
  .withAddedHeader("Link", '</api/orders?page=2>; rel="next"');
```
:::

## Cookies

Tarva's `Cookie` type enforces Laravel-safe defaults out of the box: `Path=/`, `HttpOnly=true`, and `SameSite=Lax`. Invalid characters in cookie names or values throw immediately to prevent header injection.

:::tabs
```java Java 27
// Persistent cookie with lifetime, session cookie, forever (400 days), and deletion:
Cookie prefs = Cookie.of("locale", "fr", Duration.ofDays(30))
    .withSecure(true)
    .withSameSite(SameSite.STRICT);

Cookie clientReadable = Cookie.of("theme", "dark", Duration.ofDays(365))
    .withHttpOnly(false);

return Response.text("Preferences saved")
    .withCookie(prefs)
    .withCookie(clientReadable)
    .withCookie("banner_seen", "1")   // shorthand for Cookie.session(...)
    .withoutCookie("legacy_token");   // sends expired Cookie.forget(...)
```
```ts TypeScript
import { Cookie, TarvaResponse } from "@tarvajs/core";

const prefs = new Cookie("locale", "fr", {
  maxAgeSeconds: 30 * 86_400,
  secure: true,
  sameSite: "Strict",
});

const clientReadable = new Cookie("theme", "dark", {
  maxAgeSeconds: 365 * 86_400,
  httpOnly: false,
});

return TarvaResponse.text("Preferences saved")
  .withCookie(prefs)
  .withCookie(clientReadable)
  .withCookie(Cookie.session("banner_seen", "1"))
  .withCookie(Cookie.forget("legacy_token"));
```
:::

On Java routes inside the `web` group (`EncryptCookies`), outgoing cookies are automatically encrypted and bound to their cookie name before leaving the server (unless excluded with `EncryptCookies.except("theme")`). To attach cookies from middleware or downstream helpers without a mutable global cookie queue, transform the returned `Response` / `TarvaResponse` via `.withCookie(...)` on the way out of your middleware.

## Redirects & Flashed Session Data

Both runtimes provide safe redirects with session flash helpers for Post/Redirect/Get forms:

:::tabs
```java Java 27
// Basic & custom-status redirects:
Response moved = Response.redirect("/v2/docs", 301);

// Named route redirect with flashed status message:
return Redirect.route("posts.show", "post", post.id())
    .with("status", "Post published!");

// Redirect back to same-host Referer or session previousUrl (never open-redirects):
return Redirect.back("/posts")
    .withInput()
    .withError("coupon", "That promo code has expired.");

// After login, send the user to their originally requested page (or fallback):
return Auth.redirectIntended("/dashboard");
```
```ts TypeScript
import { Redirect, TarvaResponse } from "@tarvajs/core";

// Basic redirect:
const moved = TarvaResponse.redirect("/v2/docs", 301);

// Redirect to a named route with flashed message:
return Redirect.to(Current.app().routes().url("posts.show", { post: post.id }))
  .with("status", "Post published!");

// Redirect back with flashed input (automatically strips password & _token) and errors:
return Redirect.back(req, "/posts")
  .withInput()
  .withErrors({ coupon: "That promo code has expired." }, "checkout");

// After login, send the user to their intended URL (sanitized to same-origin relative path):
return Redirect.intended(req, "/dashboard");
```
:::

Java's `Redirect.back(...)` refuses cross-host `Referer` headers and falls back to `Session.previousUrl()` or your explicit fallback. TypeScript's `Redirect.intended(...)` runs `sanitizeRedirectTarget(...)`, rejecting absolute URLs, `//` protocol-relative URLs, backslashes, and control characters to prevent open-redirect vulnerabilities.

## Views & Inertia Responses

- **Java 27:** Render JTE or custom `ViewEngine` templates via `Views.of("posts.index", "posts", posts)` or build custom status/headers with `Views.make("errors.404").with("path", req.path()).toResponse().withStatus(404)`. For Inertia SPAs, return `Inertia.render("Posts/Show", Map.of("post", post))`.
- **TypeScript:** Return server-rendered HTML with `@tarvajs/ui`'s `Kit.page(...)` and auto-escaping `html` tagged templates, or `Inertia.render("Posts/Show", { post })`.

See [Views & Templates](../views/) and [Inertia.js](../inertia/) for full details.

## File Responses & Downloads

Tarva Java serves files directly from disk using `FileBody`, which Vert.x streams with zero-copy OS `sendFile` without loading the file into heap memory. Missing or non-regular files automatically throw `404 Not Found`.

```java
// Inline file response (probes MIME type from OS/extension):
router.get("/invoices/{id}/preview", req ->
    Response.file(invoicePath(req.paramLong("id"))));

// Inline file with explicit MIME type:
router.get("/reports/latest", req ->
    Response.file(Path.of("storage/report.pdf"), "application/pdf"));

// Inline file with automatic RFC 9110 Range (206 / 416) support:
router.get("/videos/{id}", req ->
    Response.file(req, videoPath(req.paramLong("id")), "video/mp4"));

// Force browser download with sanitized Content-Disposition: attachment; filename="..."
router.get("/invoices/{id}/download", req ->
    Response.download(invoicePath(req.paramLong("id")), "invoice-" + req.paramLong("id") + ".pdf"));
```

In TypeScript, `serveFileWithRange` sends a file from disk in the same way, with `Range` support and a `404` when it is missing. Add a `Content-Disposition` header to make it a download:

```ts
import { serveFileWithRange } from "@tarvajs/core";

router.get("/invoices/{id}/download", async (req) => {
  const id = req.paramInt("id");
  const res = await serveFileWithRange(req, `storage/invoices/${id}.pdf`, "application/pdf");
  return res.withHeader("Content-Disposition", `attachment; filename="invoice-${id}.pdf"`);
});
```

## Streaming & Server-Sent Events (SSE)

Stream large CSV exports, real-time notifications, or LLM token streams chunk by chunk without buffering the entire payload in memory.

:::tabs
```java Java 27
// 1. Chunked binary/text stream:
router.get("/exports/orders.csv", req ->
    Response.streamDownload("orders.csv", "text/csv; charset=utf-8", out -> {
        out.write("id,total\n".getBytes(StandardCharsets.UTF_8));
        for (Order o : Orders.all()) {
            out.write((o.id() + "," + o.totalCents() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }));

// 2. Server-Sent Events (sets text/event-stream, Cache-Control: no-cache, X-Accel-Buffering: no):
router.get("/events/orders", req ->
    Response.streamEvents(sse -> {
        sse.comment("connected");
        sse.send("order.created", Map.of("id", 42, "total", 1999));
        sse.send(SseEvent.of("status", "complete").withId("evt_1").withRetry(3000));
    }));
```
```ts TypeScript
import { Datastar, TarvaResponse } from "@tarvajs/core";

// 1. Chunked streaming response (works on uWebSockets.js, Node HTTP, and Bun.serve):
router.get("/exports/orders.csv", () =>
  TarvaResponse.stream("text/csv; charset=utf-8", async (writer) => {
    await writer.write("id,total\n");
    for (const order of await Orders.all()) {
      await writer.write(`${order.id},${order.totalCents}\n`);
    }
    writer.close();
  }).withHeader("Content-Disposition", 'attachment; filename="orders.csv"'),
);

// 2. Server-Sent Events (or use Datastar.stream(req, ...) for reactive DOM/signal patches):
router.get("/events/orders", () =>
  TarvaResponse.stream("text/event-stream; charset=utf-8", async (writer) => {
    await writer.write(": connected\n\n");
    await writer.write(`event: order.created\ndata: ${JSON.stringify({ id: 42 })}\n\n`);
    writer.close();
  })
    .withHeader("Cache-Control", "no-cache")
    .withHeader("X-Accel-Buffering", "no"),
);
```
:::

## HTTP Byte Ranges (RFC 9110)

Both runtimes include RFC 9110 `Range: bytes=...` support for audio/video scrubbing and resumable downloads, handling closed ranges (`bytes=0-1023`), open-ended ranges (`bytes=1024-`), and suffix ranges (`bytes=-500`):

- No `Range` header -> returns `200 OK` with `Accept-Ranges: bytes`.
- Valid `Range` header -> returns `206 Partial Content` with `Content-Range: bytes start-end/total`, `Accept-Ranges: bytes`, and `Content-Length`.
- Out-of-bounds or malformed `Range` -> returns `416 Range Not Satisfiable` with `Content-Range: bytes */total`.

:::tabs
```java Java 27
// In-memory byte array:
router.get("/media/clip.mp3", req ->
    ByteRanges.serveBytes(req, clipBytes, "audio/mpeg"));

// On-disk file (seeks directly via SeekableByteChannel; sends the part from disk):
router.get("/media/{file}", req ->
    Response.file(req, mediaDir.resolve(req.param("file")), "video/mp4"));
```
```ts TypeScript
import path from "node:path";
import { serveBytesWithRange, serveFileWithRange } from "@tarvajs/core";

router.get("/media/clip.mp3", (req) =>
  serveBytesWithRange(req, clipBytes, "audio/mpeg"),
);

// On-disk file, sent from disk at the client's pace:
router.get("/media/{id}", (req) =>
  serveFileWithRange(req, path.join(mediaDir, `${req.paramInt("id")}.mp4`), "video/mp4"),
);
```
:::

## Static Public Files (`PublicFiles`)

In Tarva Java, any directory configured by `APP_PUBLIC_DIR` (default `public/` under the working directory) is automatically served by `PublicFiles` for `GET` and `HEAD` requests that do not match an explicit route:

- **In-memory cache with mtime invalidation:** Files up to 2 MiB are cached in memory (capped at 32 MiB total) and automatically reloaded when file size or modification time changes on disk.
- **Conditional `304 Not Modified` & `ByteRanges`:** Every file includes a weak `ETag` (`W/"<size>-<mtime>"`), answers `If-None-Match` with `304`, and supports `Range: bytes=...`. Files over 2 MiB are sent from disk without being read into memory, and each file has a `Last-Modified` date: a download that resumes with `If-Range` starts again when the file has changed.
- **Immutable Vite assets:** Paths under `/build/assets/` automatically receive `Cache-Control: public, max-age=31536000, immutable`.
- **Hardened path traversal protection:** Requests containing `..`, backslashes, control characters, or dot-prefixed segments (such as `/build/.vite/manifest.json` or `/.env`) are never served, and every response carries `X-Content-Type-Options: nosniff`.
