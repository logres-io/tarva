---
title: Responses
lead: Return JSON, HTML, plain text, redirects, files with HTTP Byte Ranges (206/416), and Server-Sent Events streams.
---

## Creating Responses

:::tabs
```java Java 27
Response.json(post);
Response.json(201, created);
Response.text("Hello World");
Response.html("<h1>Seroni</h1>");
Response.redirect("/dashboard", 303);
Response.noContent();
Response.file(Path.of("exports/report.pdf"), request); // supports HTTP 206 Range!
```
```ts TypeScript
SeroniResponse.json(post);
SeroniResponse.json(created, 201);
SeroniResponse.text("Hello World");
SeroniResponse.html("<h1>Seroni</h1>");
SeroniResponse.redirect("/dashboard", 303);
SeroniResponse.noContent();
```
:::

## Headers, Cookies & ETags

Responses are immutable — fluent helpers return a new response instance:

:::tabs
```java Java 27
return Response.json(order)
    .withHeader("ETag", OptimisticLock.etag(order.version()))
    .withCookie(Cookie.of("theme", "dark").httpOnly(true).sameSite(SameSite.LAX));
```
```ts TypeScript
return SeroniResponse.json(order)
  .withHeader("ETag", OptimisticLock.etag(order.version))
  .withCookie(new Cookie("theme", "dark", { httpOnly: true, sameSite: "Lax" }));
```
:::

## HTTP Byte Ranges (RFC 9110)

`ByteRanges` handles `Range: bytes=start-end` requests automatically, returning `206 Partial Content` with `Content-Range` and `Accept-Ranges: bytes`, or `416 Range Not Satisfiable` when out of bounds.
