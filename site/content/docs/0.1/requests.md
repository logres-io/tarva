---
title: Requests
lead: Inspect route parameters, query strings, JSON bodies, form payloads, cookies, headers, and multipart file uploads.
---

## Reading Request Data

:::tabs
```java Java 27
String id = request.param("post");
String search = request.query("q");
String header = request.header("Accept");
String cookie = request.cookie("seroni_theme");
boolean wantsJson = request.wantsJson();
Map<String, Object> json = request.jsonMap();
```
```ts TypeScript
const id = req.param("post");
const search = req.query("q");
const header = req.header("accept");
const cookie = req.cookie("seroni_theme");
const wantsJson = req.wantsJson();
const payload = req.json<{ title: string }>();
```
:::

## Multipart File Uploads (Java)

`request.file("avatar")` parses RFC 7578 multipart uploads into `UploadedFile` with magic-byte MIME sniffing (never trusting the client `Content-Type` header alone) and size/type validation via `FileRules`.

## Content Negotiation (`wantsJson`)

A request is treated as expecting JSON when `Accept` contains `/json` or `+json`, when the path is under `/api/*`, or when an XHR request omits `Accept`. Inertia visits (`Accept: text/html`) receive HTML error views rather than raw JSON.
