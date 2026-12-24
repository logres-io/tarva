---
title: Query Builder
lead: Build fluent, parameterized, SARGable SQL queries with joins, nested boolean groups, subqueries, aggregates, keyset chunking, upserts, and pessimistic row locking.
---

## SARGable Queries & SQL Injection Safety

Start any table query with `DB.table("posts")` (or `db.table("posts")` on an explicit `Database`). Tarva's query builder enforces two strict safety guarantees by construction:

1. **Every value is parameterized with `?`** — values are never interpolated into SQL strings.
2. **Every table and column identifier is validated and dialect-quoted** — Java rejects any identifier outside `[A-Za-z_][A-Za-z0-9_]*` (optionally `table.column` or `table as alias`), and TypeScript validates and quotes every segment via `quoteIdent(...)`. Both languages also whitelist comparison operators (`=`, `!=`, `<>`, `<`, `<=`, `>`, `>=`, `LIKE`, `NOT LIKE`).

:::warning No Non-SARGable Date Helpers
Tarva deliberately omits `whereDate()`, `whereYear()`, `whereMonth()`, and `whereDay()`. Wrapping an indexed timestamp column in a SQL function prevents PostgreSQL, MySQL, and SQLite from using B-tree indexes. Always use explicit half-open range predicates instead:
:::

:::tabs
```java Java 27
import dev.tarva.database.DB;
import java.util.List;

public record PostSummary(long id, String title, int views) {}

List<PostSummary> rows = DB.table("posts")
    .select("id", "title", "views")
    .whereNotNull("published_at")
    .whereGe("published_at", startOfDay)
    .whereLt("published_at", nextDay)
    .orderByDesc("views")
    .limit(20)
    .get(PostSummary.class);
```
```ts TypeScript
import { DB } from "@tarvajs/database";

type PostSummary = {
  id: number;
  title: string;
  views: number;
};

const rows = await DB.table<PostSummary>("posts")
  .select("id", "title", "views")
  .whereNotNull("published_at")
  .where("published_at", ">=", startOfDay)
  .where("published_at", "<", nextDay)
  .orderBy("views", "desc")
  .limit(20)
  .get();
```
:::

## Selecting Rows & Projections

Choose columns with `select(...)`, deduplicate with `distinct()`, and execute with `get`, `first`, `firstOrNull` / `firstOrFail`, `find`, `sole`, `value`, `pluck`, or `exists`.

:::tabs
```java Java 27
// Select specific columns (supports table.column and "col as alias"):
List<PostSummary> posts = DB.table("posts as p")
    .select("p.id", "p.title", "p.views")
    .distinct()
    .get(PostSummary.class);

// Single row helpers:
PostSummary first = DB.table("posts").whereEq("slug", slug).first(PostSummary.class);       // throws NotFoundException (404)
PostSummary maybe = DB.table("posts").whereEq("slug", slug).firstOrNull(PostSummary.class); // returns null if missing
PostSummary byId  = DB.table("posts").find(PostSummary.class, 42L);                         // where posts.id = 42
PostSummary exact = DB.table("posts").whereEq("slug", slug).sole(PostSummary.class);        // throws NotFoundException or MultipleRowsException

// Scalar & single-column extraction:
String title = DB.table("posts").whereEq("id", 42L).value(String.class, "title");
List<String> titles = DB.table("posts").orderBy("title").pluck(String.class, "title");
boolean anyDrafts = DB.table("posts").whereNull("published_at").exists();

// Scalar subqueries and derived tables (Java):
Query commentCount = DB.table("comments")
    .selectRaw("count(*)")
    .whereColumn("comments.post_id", "=", "posts.id");

List<Row> withCounts = DB.table("posts")
    .select("id", "title")
    .selectSub("comment_count", commentCount)
    .get(Row.class);

Query topPosts = DB.table("posts").whereGt("views", 1000);
List<PostSummary> derived = DB.fromSub(topPosts, "popular")
    .select("popular.id", "popular.title", "popular.views")
    .get(PostSummary.class);
```
```ts TypeScript
// Select specific columns with distinct:
const posts = await DB.table<PostSummary>("posts")
  .select("id", "title", "views")
  .distinct()
  .get();

// Single row helpers:
const maybe = await DB.table<PostSummary>("posts").where("slug", slug).first();        // PostSummary | undefined
const must  = await DB.table<PostSummary>("posts").where("slug", slug).firstOrFail();  // throws HTTP 404 if missing

// Single-column extraction & existence check:
const titles = await DB.table<PostSummary>("posts").orderBy("title").pluck("title");
const anyDrafts = await DB.table("posts").whereNull("published_at").exists();

// Clone a base query safely before branching:
const published = DB.table<PostSummary>("posts").whereNotNull("published_at");
const topFive = await published.clone().orderBy("views", "desc").limit(5).get();
const total = await published.clone().count();
```
:::

## Where Clauses & Nested Boolean Groups

Both builders support equality, comparisons, `OR` branches, `IN` / `NOT IN`, `IS NULL` / `IS NOT NULL`, `BETWEEN`, column comparisons, `LIKE`, `EXISTS` / `NOT EXISTS`, and parenthesized boolean groups.

In both languages, passing `null` with `=` automatically compiles to `IS NULL` (and `!=` / `<>` to `IS NOT NULL`), and an empty `whereIn(...)` collection safely compiles to a false predicate (`0 = 1` / `1 = 0`) instead of invalid `IN ()` SQL. On PostgreSQL, Java's `whereIn` automatically binds whole-number collections as `= any(?::bigint[])` so prepared statements stay cached regardless of list size.

:::tabs
```java Java 27
List<Post> posts = DB.table("posts")
    .whereEq("status", "published")
    .whereGe("views", 100)
    .whereNotNull("published_at")
    .whereIn("category_id", List.of(1L, 2L, 3L))
    .whereNotIn("author_id", bannedIds)
    .whereBetween("rating", 4, 5)
    .whereColumn("updated_at", ">", "created_at")
    .whereLike("title", "%tarva%")            // case-insensitive across all dialects
    .whereGroup(q -> q
        .whereEq("featured", true)
        .orWhereGt("likes", 500))
    .orWhereGroup(q -> q
        .whereEq("pinned", true)
        .whereNull("archived_at"))
    .when(tag != null, q -> q.whereEq("tag", tag))
    .get(Post.class);

// Subquery predicates (Java):
Query activeAuthors = DB.table("authors")
    .select("id")
    .whereEq("active", true);

List<Post> fromActive = DB.table("posts")
    .whereIn("author_id", activeAuthors)
    .whereExists(DB.table("comments").whereColumn("comments.post_id", "=", "posts.id"))
    .whereSub("views", ">", DB.table("posts").selectRaw("avg(views)"))
    .get(Post.class);
```
```ts TypeScript
const posts = await DB.table<Post>("posts")
  .where("status", "published")
  .where("views", ">=", 100)
  .whereNotNull("published_at")
  .whereIn("category_id", [1, 2, 3])
  .whereNotIn("author_id", bannedIds)
  .whereBetween("rating", 4, 5)
  .whereColumn("updated_at", ">", "created_at")
  .whereLike("title", "%tarva%")
  .where((q) => {
    q.where("featured", true).orWhere("likes", ">", 500);
  })
  .orWhere((q) => {
    q.where("pinned", true).whereNull("archived_at");
  })
  .get();

// EXISTS / NOT EXISTS subqueries:
const withComments = await DB.table<Post>("posts")
  .whereExists(
    DB.table("comments").whereColumn("comments.post_id", "posts.id"),
  )
  .whereNotExists(
    DB.table("flags").whereColumn("flags.post_id", "posts.id"),
  )
  .get();
```
:::

:::note Convenience Where Helpers, JSON, Full-Text & Vector Search
Java's `Query` provides shorthand comparison methods (`whereEq`, `whereNe`, `whereLt`, `whereLe`, `whereGt`, `whereGe`, and `orWhere*` equivalents), conditional `.when(bool, consumer)`, and case-sensitive `whereLike(col, pattern, true)` / `whereNotLike(...)` (using `ILIKE` on PostgreSQL, `LIKE BINARY` on MySQL/MariaDB, and `GLOB` on SQLite).

Both Java and TypeScript support JSON predicates (`whereJsonContains`, `whereJsonLength`), full-text search (`whereFullText`), and pgvector similarity helpers (`selectVectorDistance`, `orderByVectorDistance` with `"cosine"` / `"l2"` / `"inner_product"`).
:::

## Joins & Unions

:::tabs
```java Java 27
// Inner, left, right, and cross joins:
List<Row> rows = DB.table("posts")
    .select("posts.id", "posts.title", "users.name as author_name")
    .join("users", "users.id", "=", "posts.user_id")
    .leftJoin("categories", "categories.id", "=", "posts.category_id")
    .get(Row.class);

// Multi-condition JOIN ... ON clauses:
List<Row> recent = DB.table("users")
    .leftJoinOn("orders", j -> j
        .on("orders.user_id", "=", "users.id")
        .where("orders.status", "=", "paid")
        .whereNull("orders.refunded_at"))
    .get(Row.class);

// UNION and UNION ALL:
Query archived = DB.table("archived_posts").select("id", "title");
List<PostSummary> combined = DB.table("posts")
    .select("id", "title")
    .unionAll(archived)
    .orderByDesc("id")
    .get(PostSummary.class);
```
```ts TypeScript
// Inner and left joins:
const rows = await DB.table("posts")
  .select("posts.id", "posts.title", "users.name")
  .join("users", "users.id", "=", "posts.user_id")
  .leftJoin("categories", "categories.id", "=", "posts.category_id")
  .get();

// UNION and UNION ALL:
const archived = DB.table("archived_posts").select("id", "title");
const combined = await DB.table("posts")
  .select("id", "title")
  .unionAll(archived)
  .orderBy("id", "desc")
  .get();
```
:::

## Ordering, Grouping, Having & Limits

:::tabs
```java Java 27
// Ordering, grouping, and having:
List<Row> topCategories = DB.table("posts")
    .select("category_id")
    .selectRaw("count(*) as post_count")
    .whereNotNull("published_at")
    .groupBy("category_id")
    .having("post_count", ">=", 5)
    .havingRaw("sum(views) > ?", 10_000)
    .orderByDesc("post_count")
    .limit(10)
    .offset(0)
    .get(Row.class);

// Shorthands & specialized ordering (Java):
DB.table("posts").latest().limit(10).get(Post.class);                 // order by created_at desc
DB.table("posts").oldest("published_at").forPage(2, 25).get(Post.class);
DB.table("posts").inOrderOf("status", List.of("urgent", "open", "closed")).get(Post.class);
DB.table("posts").inRandomOrder().limit(5).get(Post.class);

// Top-N per group via ROW_NUMBER() window function:
List<Post> latestThreePerAuthor = DB.table("posts")
    .limitPer("author_id", 3, "published_at", true)
    .get(Post.class);
```
```ts TypeScript
const topCategories = await DB.table("posts")
  .select("category_id")
  .whereNotNull("published_at")
  .groupBy("category_id")
  .having("COUNT(*) >= ?", [5])
  .orderBy("category_id", "asc")
  .limit(10)
  .offset(0)
  .get();

// Top-N per group via ROW_NUMBER() window function:
const latestThreePerAuthor = await DB.table<Post>("posts")
  .limitPer("author_id", 3, "published_at", "desc")
  .get();
```
:::

## Aggregates

Aggregates automatically ignore `orderBy`, `limit`, `offset`, and row locks.

:::tabs
```java Java 27
import java.math.BigDecimal;

long total         = DB.table("orders").whereEq("status", "paid").count();
long uniqueBuyers  = DB.table("orders").countDistinct("user_id");
BigDecimal revenue = DB.table("orders").sum(BigDecimal.class, "total_cents"); // 0 when no rows match
Double avgOrder    = DB.table("orders").avg(Double.class, "total_cents");     // null when no rows match
Long minOrder      = DB.table("orders").min(Long.class, "total_cents");       // null when no rows match
Long maxOrder      = DB.table("orders").max(Long.class, "total_cents");       // null when no rows match
```
```ts TypeScript
const total    = await DB.table("orders").where("status", "paid").count();
const revenue  = await DB.table("orders").sum("total_cents"); // number | null
const avgOrder = await DB.table("orders").avg("total_cents"); // number | null
const minOrder = await DB.table("orders").min("total_cents"); // number | null
const maxOrder = await DB.table("orders").max("total_cents"); // number | null
```
:::

## Keyset Chunking & Lazy Streaming

When processing thousands or millions of rows, never load the entire table into memory and avoid `OFFSET` chunking when mutating rows during iteration. Use `chunkById` (keyset pagination `id > lastId`), which remains `O(1)` per page and safe when the callback updates or deletes matching rows.

:::tabs
```java Java 27
// Keyset batching in pages of 500 rows:
DB.table("invoices")
    .whereEq("status", "overdue")
    .chunkById(Invoice.class, 500, "id", batch -> {
        for (Invoice invoice : batch) {
            sendReminder(invoice);
        }
    });

// Lazy Stream<T> backed by keyset pages (no DB connection held between pages):
DB.table("invoices")
    .whereEq("status", "overdue")
    .lazyById(Invoice.class, 500, "id")
    .forEach(this::sendReminder);
```
```ts TypeScript
// Keyset batching in pages of 500 rows; return false to stop early:
await DB.table<Invoice>("invoices")
  .where("status", "overdue")
  .chunkById(500, async (batch, page) => {
    for (const invoice of batch) {
      await sendReminder(invoice);
    }
    if (page >= 10) return false; // stop early
  });
```
:::

## Inserts, Upserts, Updates & Deletes

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import java.util.List;

// Single or multi-row insert:
DB.table("tags").insert(
    Values.of("slug", "java", "name", "Java"),
    Values.of("slug", "ts", "name", "TypeScript"));

// Insert and return auto-generated primary key:
long postId = DB.table("posts").insertGetId(
    Values.of("title", "Hello Tarva", "views", 0));

// Insert ignoring duplicate unique keys:
long inserted = DB.table("tags").insertOrIgnore(Values.of("slug", "java", "name", "Java"));

// Insert with RETURNING (PostgreSQL & SQLite 3.35+):
List<Row> created = DB.table("posts")
    .insertReturning(Values.of("title", "Hello"), "id", "created_at");

// Insert from a SELECT query:
long archived = DB.table("archived_posts")
    .insertUsing(List.of("id", "title"), DB.table("posts").select("id", "title").whereLt("published_at", cutoff));

// Dialect-aware upsert (ON CONFLICT on Postgres/SQLite; ON DUPLICATE KEY UPDATE on MySQL/MariaDB):
DB.table("subscribers").upsert(
    List.of(
        Values.of("email", "ada@tarva.dev", "name", "Ada"),
        Values.of("email", "grace@tarva.dev", "name", "Grace")),
    List.of("email"),          // uniqueBy conflict columns
    List.of("name"));          // columns to update (null updates all non-unique columns)

// Update-or-insert convenience:
DB.table("settings").updateOrInsert(
    Values.of("key", "site_name"),
    Values.of("value", "Tarva Docs"));

// Update, atomic increment/decrement, delete, and truncate:
long updated = DB.table("posts")
    .whereEq("id", postId)
    .update(Values.of("title", "Updated", "views", DB.raw("views + ?", 1)));

DB.table("posts").whereEq("id", postId).increment("views");
DB.table("posts").whereEq("id", postId).decrement("credits", 5);

long deleted = DB.table("posts").whereEq("status", "spam").delete();
DB.table("temp_imports").truncate();
```
```ts TypeScript
// Insert a row:
await DB.table("tags").insert({ slug: "ts", name: "TypeScript" });

// Insert and return generated ID (uses RETURNING on Postgres, lastInsertRowid on SQLite/MySQL):
const postId = await DB.table("posts").insertGetId({ title: "Hello Tarva", views: 0 });

// Insert from a SELECT query:
await DB.table("archived_posts").insertUsing(
  ["id", "title"],
  DB.table("posts").select("id", "title").where("published_at", "<", cutoff),
);

// Dialect-aware upsert (ON CONFLICT DO UPDATE on SQLite/Postgres; ON DUPLICATE KEY UPDATE on MySQL):
await DB.table("subscribers").upsert(
  { email: "ada@tarva.dev", name: "Ada", tier: "pro" },
  ["email"],          // uniqueBy conflict columns
  ["name", "tier"],   // optional columns to update (defaults to all non-unique columns)
);

// Update rows (returns affected row count):
const updated = await DB.table("posts")
  .where("id", postId)
  .update({ title: "Updated" });

// Atomic increment / decrement with optional extra column updates:
await DB.table("posts").where("id", postId).increment("views", 1, { updated_at: nowIso });
await DB.table("accounts").where("id", userId).decrement("credits", 5);

// Delete matching rows:
const deleted = await DB.table("posts").where("status", "spam").delete();
```
:::

## Pessimistic Row Locking

Acquire row locks inside a `DB.transaction(...)` when contending on balances, inventory, or job claims. On PostgreSQL and MySQL/MariaDB, locked selects automatically compile to `FOR UPDATE` (or `FOR UPDATE SKIP LOCKED`) and route to the primary connection. On SQLite—which uses database-level write locking—row-lock suffixes are cleanly omitted as no-ops.

:::tabs
```java Java 27
DB.transaction(() -> {
    Account acct = DB.table("accounts")
        .whereEq("id", accountId)
        .lockForUpdate()          // also: lockForUpdateSkipLocked(), lockForUpdateNoWait(),
                                  //       sharedLock(), sharedLockSkipLocked(), sharedLockNoWait()
        .first(Account.class);

    DB.table("accounts")
        .whereEq("id", acct.id())
        .update(Values.of("balance", acct.balance() - amount));
});
```
```ts TypeScript
await DB.transaction(async () => {
  const job = await DB.table<JobRow>("jobs")
    .where("queue", "emails")
    .orderBy("id", "asc")
    .lockForUpdateSkipLocked() // or .lockForUpdate()
    .first();

  if (job) {
    await DB.table("jobs").where("id", job.id).update({ reserved_at: new Date() });
  }
});
```
:::

## Raw Expressions & SQL Inspection

When you need a SQL expression inside `where`, `select`, `having`, `orderBy`, or `update`, always keep dynamic values in `?` bindings—never concatenate user input into raw strings.

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.Values;
import dev.tarva.database.query.Sql;

Query q = DB.table("orders")
    .select("user_id")
    .selectRaw("sum(total) as lifetime_value")
    .whereRaw("total > ? and status <> ?", 1000, "cancelled")
    .groupBy("user_id")
    .havingRaw("sum(total) > ?", 50_000)
    .orderByRaw("sum(total) desc");

// Inspect compiled SQL & bound args without running the query:
Sql compiled = q.toSql(); // also: toInsertSql(...), toUpdateSql(...), toDeleteSql()
String sql = compiled.sql();
List<Object> args = compiled.args();

// Raw expression inside an update value:
DB.table("posts").whereEq("id", 1L).update(Values.of("votes", DB.raw("votes + ?", 1)));
```
```ts TypeScript
const q = DB.table("orders")
  .whereRaw("total > ? AND status <> ?", [1000, "cancelled"])
  .groupBy("user_id")
  .having("SUM(total) > ?", [50_000]);

// Inspect compiled SQL & bound params without running the query:
const { sql, params } = q.toSelectSql();
```
:::

For complex multi-table reports, CTEs, or window functions where raw SQL is clearer than builder chaining, see [Typed SQL](/docs/main/typed-sql).
