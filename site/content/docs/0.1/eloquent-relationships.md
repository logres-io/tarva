---
title: Relationships & Eager Loading
lead: Batch-load belongsTo, hasMany, hasOne, and polymorphic relationships with zero N+1 queries.
---

## Batch Eager Loading (Zero N+1)

Seroni resolves eager relations in **one `WHERE ... IN (...)` query per relation** (using `= any(?::bigint[])` on PostgreSQL in Java) and normalizes PostgreSQL `bigint` string keys automatically in TypeScript:

:::tabs
```java Java 27
List<Post> posts = Models.query(Post.class)
    .whereNotNull(Post_.PUBLISHED_AT)
    .with("user")
    .withCount("comments")
    .get();
```
```ts TypeScript
const authors = await Authors.all();
const withPosts = await Authors.load(authors, ["posts"]); // exactly 2 SQL queries total!
```
:::
