---
title: Query Builder
lead: Write fluent, parameterized, SARGable SQL queries with joins, aggregates, upserts, and row locking.
---

## SARGable Queries Only

:::warning No Non-SARGable Helpers
Seroni deliberately omits `whereDate()`, `whereYear()`, `whereMonth()`, and `whereDay()`. Wrapping an indexed timestamp column in a SQL function prevents PostgreSQL, MySQL, and SQLite from using B-tree indexes. Always use explicit half-open ranges instead.
:::

:::tabs
```java Java 27
List<Map<String, Object>> rows = DB.table("posts")
    .select("id", "title", "views")
    .whereNotNull("published_at")
    .where("published_at", ">=", startOfDay)
    .where("published_at", "<", nextDay)
    .orderByDesc("views")
    .limit(20)
    .get();
```
```ts TypeScript
const rows = await DB.table<Post>("posts")
  .select("id", "title", "views")
  .whereNotNull("published_at")
  .where("published_at", ">=", startOfDay)
  .where("published_at", "<", nextDay)
  .orderBy("views", "desc")
  .limit(20)
  .get();
```
:::

## Aggregates, Locking & Upserts

- Aggregates: `count()`, `sum(col)`, `avg(col)`, `min(col)`, `max(col)`, `exists()`, `pluck(col)`
- Row locking: `.lockForUpdate()` (compiles to `FOR UPDATE` on Postgres/MySQL, no-op on SQLite)
- Dialect-aware upserts: `.upsert(values, ["email"])` (`ON CONFLICT ... DO UPDATE` on SQLite/Postgres; `ON DUPLICATE KEY UPDATE` on MySQL)
