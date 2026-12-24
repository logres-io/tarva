---
title: Typed SQL
lead: Write real SQL with named :param bindings, automatic IN (:ids) expansion, PostgreSQL ::cast safety, external .sql files, and compile-time verification.
---

## Why Typed SQL?

Complex reporting queries, recursive CTEs, window functions, and multi-table aggregations are clearest in plain SQL. Tarva's Typed SQL layer lets you write real SQL without giving up type safety, parameter validation, or transaction participation:

- **Java 27 (`@SqlQueries` + `tarva-processor`):** Validates `:param` bindings, return types, DTO record components, and optional schema table names at **compile time**, generating a zero-reflection `<Interface>_` implementation and positional record row mappers (plus GraalVM native-image metadata).
- **TypeScript (`defineQueries` + `sqlQuery`):** Pre-parses `:param` templates once at definition time, expands array parameters for `IN (:ids)`, enforces strict parameter matching at runtime, and types inputs and outputs cleanly.

Both SQL lexers safely skip `'...'` string literals, `"..."` / `` `...` `` quoted identifiers, `--` line comments, `/* ... */` block comments, and PostgreSQL `::type` casts (such as `created_at::timestamptz`) so they are never mistaken for `:param` bindings.

## Defining & Calling Typed Queries

:::tabs
```java Java 27
import dev.tarva.database.sql.Sql;
import dev.tarva.database.sql.SqlQueries;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public record PostSummary(long id, String title, String authorName, int views) {}

@SqlQueries
public interface PostQueries {
    @Sql("""
        SELECT p.id, p.title, u.name AS author_name, p.views
        FROM posts p
        JOIN users u ON u.id = p.user_id
        WHERE p.id IN (:ids) AND p.views >= :minViews
        ORDER BY p.views DESC
        """)
    List<PostSummary> byIdsAndMinViews(List<Long> ids, int minViews);

    @Sql("SELECT id, title, author_name, views FROM post_summaries WHERE id = :id")
    Optional<PostSummary> findSummary(long id);

    @Sql("SELECT COUNT(*) FROM posts WHERE published_at IS NOT NULL")
    long publishedCount();

    @Sql("UPDATE posts SET views = views + :delta WHERE id = :id")
    int bumpViews(long id, int delta);
}

// Call via the generated zero-reflection class (<Interface>_):
List<PostSummary> found = PostQueries_.current().byIdsAndMinViews(List.of(1L, 3L, 5L), 25);
int affected = PostQueries_.current().bumpViews(1L, 1);

// Or bind explicitly to a specific Database instance:
PostQueries analytics = PostQueries_.of(DB.connection("analytics"));
long count = analytics.publishedCount();
```
```ts TypeScript
import { defineQueries, sqlQuery, type SqlRow } from "@tarvajs/database";

interface PostSummary {
  id: number;
  title: string;
  authorName: string;
  views: number;
}

const mapSummary = (row: SqlRow): PostSummary => ({
  id: Number(row["id"]),
  title: String(row["title"]),
  authorName: String(row["author_name"]),
  views: Number(row["views"]),
});

export const PostQueries = defineQueries({
  byIdsAndMinViews: sqlQuery.select<{ ids: readonly number[]; minViews: number }, PostSummary>(
    `SELECT p.id, p.title, u.name AS author_name, p.views
     FROM posts p
     JOIN users u ON u.id = p.user_id
     WHERE p.id IN (:ids) AND p.views >= :minViews
     ORDER BY p.views DESC`,
    mapSummary,
  ),
  findSummary: sqlQuery.first<{ id: number }, PostSummary>(
    "SELECT id, title, author_name, views FROM post_summaries WHERE id = :id",
    mapSummary,
  ),
  requireSummary: sqlQuery.firstOrFail<{ id: number }, PostSummary>(
    "SELECT id, title, author_name, views FROM post_summaries WHERE id = :id",
    mapSummary,
  ),
  bumpViews: sqlQuery.execute<{ id: number; delta: number }>(
    "UPDATE posts SET views = views + :delta WHERE id = :id",
  ),
});

// Uses DB.current() by default, or pass an explicit Database as the second argument:
const found = await PostQueries.byIdsAndMinViews({ ids: [1, 3, 5], minViews: 25 });
const result = await PostQueries.bumpViews({ id: 1, delta: 1 }); // { affectedRows, lastInsertRowid }
const fromReplica = await PostQueries.findSummary({ id: 1 }, analyticsDb);
```
:::

:::tip Automatic Transaction Participation
Both `PostQueries_.current()` (Java) and `defineQueries(...)` (TypeScript) execute against the ambient `DB` connection, so every query automatically joins any active `DB.transaction(...)` and honors `DB.using("named", ...)`. In Java, every `@SqlQueries` call also records its SQL in `ModelQueryLog`, so `DatabaseAssertions.assertQueryCount(...)` counts typed SQL queries accurately.
:::

## Supported Return Types & Row Mapping

### Java (`@SqlQueries`)

For `SELECT` statements—and `INSERT` / `UPDATE` / `DELETE` statements containing a `RETURNING` clause—the annotation processor supports five return shapes:

| Return Type | Behavior When 0 Rows | Behavior When > 1 Row |
| --- | --- | --- |
| `List<T>` | Empty list | All rows |
| `Optional<T>` | `Optional.empty()` | Throws `MultipleRowsException` |
| `@Nullable T` | `null` | Throws `MultipleRowsException` |
| `T` (non-null) | Throws `NotFoundException` (HTTP 404) | Throws `MultipleRowsException` |
| `Stream<T>` | Empty stream | All rows as a `Stream<T>` |

Each element `T` can be:
- A **`@Model` record** (mapped via its generated `ModelMeta`)
- Any **plain DTO Java record** whose components are supported SQL column types (`tarva-processor` generates a dedicated zero-reflection positional row mapper reading snake_case column names)
- **`dev.tarva.database.Row`** for dynamic column access
- Any **scalar type** (`long`/`Long`, `int`/`Integer`, `double`/`Double`, `boolean`/`Boolean`, `String`, `BigDecimal`, `Instant`, `LocalDate`, `LocalDateTime`, `UUID`, `byte[]`, or any `Enum`)

For mutation statements (`INSERT`, `UPDATE`, `DELETE` without `RETURNING`), declare `void`, `int`, or `long` to receive the number of affected rows.

You can also add `default` or `static` helper methods directly on a `@SqlQueries` interface to compose multiple queries without triggering processor errors.

### TypeScript (`sqlQuery`)

`sqlQuery` exposes four query spec factories:

| Helper | Compiled Return Type | Empty Result Behavior |
| --- | --- | --- |
| `sqlQuery.select<P, R>(sql, map?)` | `Promise<readonly R[]>` | `[]` |
| `sqlQuery.first<P, R>(sql, map?)` | `Promise<R \| undefined>` | `undefined` |
| `sqlQuery.firstOrFail<P, R>(sql, map?)` | `Promise<R>` | Throws `HttpException` (`404 Not Found`) |
| `sqlQuery.execute<P>(sql)` | `Promise<SqlExecResult>` | `{ affectedRows: 0 }` |

Pass an optional `map?: (row: SqlRow) => R` function to coerce SQLite booleans, parse JSON columns, or map `snake_case` columns to `camelCase` fields.

## External `.sql` Files & Schema Verification (Java)

### Loading SQL from Resource Files (`@SqlFile`)

For large reporting queries or CTEs that benefit from dedicated SQL editor syntax highlighting, place the SQL in `src/main/resources/sql/...` and point to it with `@SqlFile`. The annotation processor loads and validates the `.sql` file at compile time—no classpath file I/O occurs at runtime:

```java Java 27
import dev.tarva.database.sql.SqlFile;
import dev.tarva.database.sql.SqlQueries;
import java.time.Instant;
import java.util.List;

@SqlQueries(schema = "schema.sql")
public interface RevenueQueries {
    @SqlFile("sql/monthly_revenue.sql")
    List<MonthlyRevenue> monthlyRevenue(Instant since, List<String> currencies);
}
```

### Compile-Time Table Verification (`schema = "schema.sql"`)

Pass `schema = "schema.sql"` on `@SqlQueries` to point `tarva-processor` at a SQL schema dump (for example produced by `tarva schema:dump` and placed in your resources directory). At compile time, the processor parses every `CREATE TABLE` and `CREATE VIEW` in the schema dump and verifies that every table referenced in `FROM`, `JOIN`, `INTO`, or `UPDATE` clauses exists (while automatically ignoring CTE aliases declared with `WITH` / `WITH RECURSIVE`):

- Typos like `FROM userz` fail `javac` compilation immediately with: `table 'userz' referenced in SQL was not found in schema 'schema.sql'`.
- Parameter mismatches also fail compilation immediately: referencing `:minView` when the Java parameter is `minViews` or declaring an unused Java parameter both produce compile-time errors.

Scaffold a new `@SqlQueries` interface anytime with the Java CLI:

```bash
tarva make:queries RevenueQueries
```

## Named Parameter Rules & `IN (:ids)` Expansion

Both languages handle named parameters consistently:

- **Repeated parameters:** Using `:cutoff` multiple times in the same SQL statement binds the same argument to each occurrence automatically.
- **Array / collection expansion:** Passing a `Collection<?>` (Java) or an array (TypeScript) to `WHERE id IN (:ids)` automatically expands to the exact number of `?` placeholders (`IN (?, ?, ?)`).
- **Empty collections rejected:** Passing an empty `Collection` or empty array `[]` throws an error instead of emitting invalid `IN ()` SQL—guard empty filter lists before invoking the query (or use the Query Builder's `whereIn`, which short-circuits to a false predicate).
- **Strict parameter validation:** Java validates missing or unused parameters at compile time; TypeScript's `bindNamedSql` validates at runtime and throws if a required `:param` is missing or an unexpected extra key is passed.

### Low-Level Parsing Helpers (TypeScript)

If you are building custom query tooling in TypeScript, `@tarvajs/database` also exports `parseNamedSql` and `bindNamedSql` directly:

```ts TypeScript
import { bindNamedSql, parseNamedSql } from "@tarvajs/database";

const parsed = parseNamedSql(
  "SELECT id FROM posts WHERE status = :status AND id IN (:ids) AND created_at::date >= :since",
);
const { sql, values } = bindNamedSql(parsed, {
  status: "published",
  ids: [10, 20],
  since: "2026-01-01",
});
// sql:    "SELECT id FROM posts WHERE status = ? AND id IN (?, ?) AND created_at::date >= ?"
// values: ["published", 10, 20, "2026-01-01"]
```
