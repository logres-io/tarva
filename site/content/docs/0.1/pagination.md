---
title: Pagination
lead: Offset pagination with Laravel JSON envelopes, lightweight simple pagination without COUNT(*), and O(1) keyset cursor pagination with Inertia infinite-scroll integration.
---

## Choosing a Pagination Strategy

Tarva supports three pagination modes across both the Query Builder and Models:

| Strategy | Method | Queries Executed | Total Known? | Best For |
| --- | --- | --- | --- | --- |
| **Offset** | `paginate(...)` | 2 (`COUNT(*)` + `LIMIT/OFFSET`) | Yes | Numbered page links, admin tables |
| **Simple** | `simplePaginate(...)` | 1 (`LIMIT perPage + 1`) | No | Prev/Next navigation without `COUNT(*)` overhead |
| **Keyset Cursor** | `cursorPaginate(...)` | 1 (`WHERE col > ? LIMIT perPage + 1`) | No | Large tables, infinite feeds, stable ordering under writes |

## Offset Pagination (`paginate`)

`paginate` returns a full page envelope including total count, page boundaries (`from` / `to`), and `lastPage`. In Java, `Paginator<T>` also generates Laravel-compatible `links` and page URLs; on `ModelQuery`, eager loads (`with(...)`), counts, and aggregates run **only on the current page's rows**.

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.model.Models;
import dev.tarva.database.pagination.Page;
import dev.tarva.database.pagination.Paginator;
import dev.tarva.http.Response;

// Model query reading ?page= from the active HTTP request:
Paginator<Post> posts = Models.query(Post.class)
    .whereNotNull(Post_.PUBLISHED_AT)
    .latest(Post_.PUBLISHED_AT)
    .with("author")
    .paginate(Page.fromRequest(15));

// Query Builder with an explicit page number (e.g., tests or CLI commands):
Paginator<PostSummary> page = DB.table("posts")
    .orderByDesc("views")
    .paginate(PostSummary.class, Page.of(2, 20));

// Multiple independent paginators on the same page using a custom query parameter:
Paginator<Comment> comments = Models.query(Comment.class)
    .paginate(Page.fromRequest("comments_page", 10));

return Response.json(posts);
```
```ts TypeScript
import { TarvaResponse } from "@tarvajs/core";
import { DB } from "@tarvajs/database";

const pageNum = Number(req.query("page") ?? 1);

// Model query (respects soft deletes automatically):
const posts = await Posts.query()
  .whereNotNull("published_at")
  .orderBy("published_at", "desc")
  .paginate(pageNum, 15);

// Eager-load relations on the current page's records only:
const hydrated = await Posts.load(posts.data, ["author"]);

// Or directly on the Query Builder:
const rows = await DB.table<Post>("posts")
  .orderBy("views", "desc")
  .paginate(pageNum, 20);

return TarvaResponse.json({ ...posts, data: hydrated });
```
:::

### Offset JSON Payload Shape

In Java, `Paginator<T>` serializes via `@JsonValue` to Laravel's exact snake_case JSON envelope (preserving key order and explicit `null`s at boundaries):

```json
{
  "current_page": 2,
  "data": [ /* ... */ ],
  "first_page_url": "https://app.example.com/posts?page=1",
  "from": 16,
  "last_page": 5,
  "last_page_url": "https://app.example.com/posts?page=5",
  "links": [
    { "url": "https://app.example.com/posts?page=1", "label": "&laquo; Previous", "page": 1, "active": false },
    { "url": "https://app.example.com/posts?page=1", "label": "1", "page": 1, "active": false },
    { "url": "https://app.example.com/posts?page=2", "label": "2", "page": 2, "active": true },
    { "url": "https://app.example.com/posts?page=3", "label": "Next &raquo;", "page": 3, "active": false }
  ],
  "next_page_url": "https://app.example.com/posts?page=3",
  "path": "https://app.example.com/posts",
  "per_page": 15,
  "prev_page_url": "https://app.example.com/posts?page=1",
  "to": 30,
  "total": 72
}
```

In TypeScript, `paginate(page, perPage)` returns an `OffsetPage<T>` object with `{ data, total, page, perPage, lastPage, from, to }` (clamping `perPage` to `1..500` and `page` to `>= 1`).

## Simple Pagination (`simplePaginate`)

When you only need Previous / Next navigation and want to skip the `COUNT(*)` query, use `simplePaginate`. Both implementations fetch `perPage + 1` rows in a single SQL query and drop the extra row to determine whether another page follows.

:::tabs
```java Java 27
import dev.tarva.database.pagination.Page;
import dev.tarva.database.pagination.SimplePaginator;

SimplePaginator<Post> page = Models.query(Post.class)
    .latest(Post_.CREATED_AT)
    .simplePaginate(Page.fromRequest(25));

boolean hasMore = page.hasMorePages();
String nextUrl  = page.nextPageUrl();
String prevUrl  = page.previousPageUrl();
```
```ts TypeScript
// Note parameter order in TypeScript: simplePaginate(perPage = 15, page = 1)
const page = await Posts.query()
  .orderBy("created_at", "desc")
  .simplePaginate(25, pageNum);

// SimplePage<T>: { data, page, perPage, hasMore, from, to }
```
:::

In Java, `SimplePaginator<T>` serializes to `{ current_page, current_page_url, data, first_page_url, from, next_page_url, path, per_page, prev_page_url, to }`.

## Keyset Cursor Pagination (`cursorPaginate`)

Offset pagination degrades linearly as `OFFSET` grows (`OFFSET 100000` still scans and discards 100,000 rows) and can duplicate or skip items when rows are inserted concurrently. `cursorPaginate` uses keyset predicates (`WHERE id > ?`) with opaque URL-safe Base64 cursors for constant-time `O(1)` paging.

:::tabs
```java Java 27
import dev.tarva.database.pagination.CursorPage;
import dev.tarva.database.pagination.CursorPaginator;

// Reads ?cursor= from the current request; supports multi-column ORDER BY
// and both forward (next) and backward (previous) cursors:
CursorPaginator<Post> feed = Models.query(Post.class)
    .orderByDesc(Post_.PUBLISHED_AT)
    .orderByDesc(Post_.ID) // tie-breaker for deterministic keyset ordering
    .cursorPaginate(CursorPage.fromRequest(25));

String nextCursor = feed.nextCursorEncoded();
String prevCursor = feed.previousCursorEncoded();
boolean hasMore   = feed.hasMorePages();
boolean onFirst   = feed.onFirstPage();

// Or pass a raw cursor string / custom query parameter name:
CursorPaginator<Post> explicit = Models.query(Post.class)
    .orderBy(Post_.ID)
    .cursorPaginate(CursorPage.of(request.query("after"), 25));
```
```ts TypeScript
const cursor = req.query("cursor");

// cursorPaginate(perPage = 15, cursor?, column = "id", direction = "asc"):
const feed = await Posts.query()
  .cursorPaginate(25, cursor, "id", "desc");

// CursorPage<T>: { data, perPage, nextCursor, hasMore }
return TarvaResponse.json(feed);
```
:::

:::note Cursor Pagination Details
- **Java:** `Query.cursorPaginate` requires at least one structured `orderBy` / `orderByDesc` / `latest` / `oldest` clause (it rejects `orderByRaw` and `inRandomOrder`). On `ModelQuery`, if no order is specified, Tarva defaults to ordering by the model's primary key ascending. Java encodes multi-column cursors with `_pointsToNextItems` (supporting both `next_cursor`/`next_page_url` and `prev_cursor`/`prev_page_url`) and gracefully treats malformed cursors as the first page.
- **TypeScript:** `cursorPaginate` pages on a single monotonically ordered column (default `"id"`, direction `"asc"` or `"desc"`) and throws HTTP `400 Bad Request` if a malformed cursor string is supplied.
:::

## Transforming Items & Appending Query Parameters (Java)

Java's `Paginator`, `SimplePaginator`, and `CursorPaginator` are immutable and provide fluent URL and item-mapping helpers:

```java Java 27
Paginator<PostDto> page = Models.query(Post.class)
    .whereEq(Post_.STATUS, status)
    .latest(Post_.CREATED_AT)
    .paginate(Page.fromRequest(15))
    .withQueryString()                           // keep ?status=published&sort=views (except ?page)
    .appends(Map.of("view", "compact"))          // append explicit extra parameters
    .withPath("/api/v1/posts")                   // override base path
    .onEachSide(2)                               // window links on each side of current page (default 3)
    .map(PostDto::from);                         // transform items while preserving metadata & URLs
```

To replace the page's items in batch (for example after bulk-loading auxiliary data), use `.withItems(List<R>)`.

## Rendering Links & Inertia Integration

### Server-Rendered HTML Links (Java)

`Paginator.linksHtml()` renders an accessible `<nav aria-label="Pagination"><ul class="pagination">...</ul></nav>` `Html` fragment ready for templates, or you can iterate `page.links()` (`PageLink(url, label, page, active)`) to render custom markup:

```java Java 27
// Direct HTML rendering in a template / view:
Html paginationNav = posts.linksHtml();

// Or inspect individual PageLink records:
for (PageLink link : posts.links()) {
    // link.url(), link.label(), link.page(), link.active()
}
```

### Inertia Pages & Infinite Scroll

All three Java paginators (`Paginator`, `SimplePaginator`, and `CursorPaginator`) implement `dev.tarva.inertia.Scrollable`, exposing `scrollMetadata()` (`ScrollMetadata(pageName, previousPage, nextPage, currentPage, "data")`) so they work directly with Inertia responses and infinite-scroll props.

:::tabs
```java Java 27
import dev.tarva.database.pagination.CursorPage;
import dev.tarva.inertia.Inertia;

// Standard Inertia page prop or Scrollable infinite-scroll prop:
return Inertia.render("Posts/Index", Map.of(
    "posts", Models.query(Post.class)
        .latest(Post_.ID)
        .cursorPaginate(CursorPage.fromRequest(20))
        .withQueryString()
));
```
```ts TypeScript
import { Inertia } from "@tarvajs/ui";

const posts = await Posts.query()
  .orderBy("created_at", "desc")
  .paginate(Number(req.query("page") ?? 1), 20);

return Inertia.render(req, "Posts/Index", { posts });
```
:::
