---
title: Typed SQL
lead: Write real SQL with named :param bindings, automatic IN (:ids) array expansion, PostgreSQL ::cast safety, and compile-time verification.
---

## Why Typed SQL?

Complex reporting queries, CTEs, and window functions are clearest in plain SQL. Seroni's Typed SQL layer (`@SqlQueries` compile-time processor in Java; `defineQueries` in TypeScript) pre-parses `:param` templates while safely ignoring `'...'` string literals, `--` / `/* */` comments, and PostgreSQL `::type` casts.

:::tabs
```java Java 27
@SqlQueries
public interface PostQueries {
    @Sql("""
        SELECT id, title, views
        FROM posts
        WHERE id IN (:ids) AND views >= :minViews
        ORDER BY views DESC
        """)
    List<PostSummary> byIdsAndMinViews(List<Long> ids, int minViews);

    @Sql("UPDATE posts SET views = views + :delta WHERE id = :id")
    int bumpViews(long id, int delta);
}
```
```ts TypeScript
const PostQueries = defineQueries({
  byIdsAndMinViews: sqlQuery.select<{ ids: readonly number[]; minViews: number }, PostSummary>(
    "SELECT id, title, views FROM posts WHERE id IN (:ids) AND views >= :minViews ORDER BY views DESC",
  ),
  bumpViews: sqlQuery.execute<{ id: number; delta: number }>(
    "UPDATE posts SET views = views + :delta WHERE id = :id",
  ),
});

const found = await PostQueries.byIdsAndMinViews({ ids: [1, 3, 5], minViews: 25 });
```
:::

:::tip Automatic Transaction Participation
Every typed SQL call executes on `DB.current()`, so it automatically joins any active `DB.transaction(...)` and automatically rejects missing parameters, unexpected extra parameters, or empty `IN (:ids)` lists.
:::
