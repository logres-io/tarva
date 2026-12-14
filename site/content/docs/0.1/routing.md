---
title: Routing
lead: Define expressive HTTP routes, parameter constraints, named routes, middleware groups, and type-safe Wayfinder URLs.
---

## Basic Routing

Register routes inside `.withRouting(...)` using familiar Laravel verb helpers (`get`, `post`, `put`, `patch`, `delete`, `options`, `any`):

:::tabs
```java Java 27
router.get("/hello/{name}", req ->
    Response.json(Map.of("hello", req.param("name"))))
    .name("hello");

router.prefix("/api").name("api.").middleware("api").group(api -> {
    api.get("/posts", Posts::index).name("posts.index");
    api.get("/posts/{post}", Posts::show).whereNumber("post").name("posts.show");
    api.post("/posts", Posts::store).maxBodyBytes(1024 * 1024);
});
```
```ts TypeScript
router.get("/hello/{name}", (req) =>
  SeroniResponse.json({ hello: req.param("name") }),
).name("hello");

router.prefix("/api").middleware("api").group((api) => {
  api.get("/posts", Posts.index).name("api.posts.index");
  api.get("/posts/{post}", Posts.show).whereNumber("post").name("api.posts.show");
  api.post("/posts", Posts.store).maxBodyBytes(1024 * 1024);
});
```
:::

## Parameter Constraints

Constrain route parameters with `.whereNumber("id")`, `.whereUuid("id")`, `.whereAlpha("slug")`, or `.where("code", "[A-Z]{3}")`. Non-matching values automatically fall through to `404 Not Found`.

## Resource & Singleton Routes (Java)

Register standard CRUD endpoints in one line using `router.resource("/posts", controller)` or `router.apiResource("/posts", controller)`.

## Fallback Routes

Use `router.fallback(...)` for custom 404 or SPA catch-all pages. Root fallbacks deliberately skip `/api/*` so API consumers always receive JSON `404` responses.

## Wayfinder & OpenAPI 3.1 Generation

Generate typed TypeScript client route helpers (`WayfinderGenerator`) or an OpenAPI 3.1.0 schema (`OpenApiGenerator`) directly from your compiled `RouteTable`:

```sh
seroni wayfinder:generate
seroni openapi:generate
```
