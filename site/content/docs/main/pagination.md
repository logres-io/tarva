---
title: Pagination
lead: Offset pagination with Laravel JSON envelopes and O(1) keyset cursor pagination for large tables.
---

## Offset Pagination

Returns standard Laravel pagination metadata (`data`, `current_page`, `per_page`, `total`, `last_page`, `from`, `to`):

:::tabs
```java Java 27
Page<Post> page = Models.query(Post.class)
    .whereNotNull(Post_.PUBLISHED_AT)
    .latest(Post_.PUBLISHED_AT)
    .paginate(Page.fromRequest(15));
```
```ts TypeScript
const page = await Posts.query()
  .whereNotNull("published_at")
  .orderBy("published_at", "desc")
  .paginate(pageNum, 15);
```
:::

## Keyset Cursor Pagination

For infinite feeds and multi-million-row tables where `OFFSET` degrades linearly, use `cursorPaginate` with opaque base64url cursors:

:::tabs
```java Java 27
CursorPage<Post> page = Models.query(Post.class)
    .cursorPaginate(25, request.query("cursor"));
```
```ts TypeScript
const page = await Posts.query()
  .cursorPaginate(25, req.query("cursor"), "id", "asc");
// page.data, page.nextCursor, page.hasMore
```
:::
