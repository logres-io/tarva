# Design: Database, Models & Testing Depth

This document specifies the next milestone of `larajava-database`, `larajava-processor`,
`larajava-console`, and `larajava-redis` bringing Larajava's database, model, pagination,
factory/seeding, and session layers to full Laravel parity.

All standing house rules in [database.md](database.md) apply: Java 27 without preview, one
top-level type per file (no nested/inner/anonymous classes even in tests), `@NullMarked`
`package-info.java`, `@ValueBased` value records, `ScopedValue` only (no `ThreadLocal`),
injected `InstantSource` (no `Instant.now()`), structured SLF4J logging, and tests against real
SQLite / real ephemeral Redis / real `javac`.

---

## 1. Soft Deletes

Package `io.belac.larajava.database.model` + `larajava-processor`.

- `@SoftDeletes` annotation on a `@Model` record: optional `String column() default "deleted_at"`.
- **Compile-time checks (`larajava-processor`):**
  - The record must declare a `@Nullable Instant` column matching `column()` (default `deleted_at` /
    component `deletedAt` or `@Column`). Missing, non-nullable, or wrong type is a compile error.
  - Generated `<Model>_` overrides `softDeleteColumn()` returning the column name.
  - `ModelMeta` adds `default @Nullable String softDeleteColumn() { return null; }`.
- **Query scoping (`ModelQuery`):**
  - Default scope (`TrashedScope.WITHOUT`): applies `whereNull(qualified(softDeleteColumn))` on reads,
    updates, and soft-deletes.
  - `withTrashed()`: includes soft-deleted rows.
  - `onlyTrashed()`: applies `whereNotNull(qualified(softDeleteColumn))`.
  - `query.delete()`: on a soft-delete model, sets `deleted_at = now` (and `updated_at = now` if present);
    on a regular model, executes SQL `DELETE`.
  - `query.forceDelete()`: always executes SQL `DELETE` (including trashed rows unless narrowed).
  - `query.restore()`: requires a `@SoftDeletes` model; sets `deleted_at = null` (and `updated_at = now`
    if present) across matching rows (implies `withTrashed()` when scope is `WITHOUT`).
- **Static `Models` API:**
  - `Models.find(type, id)` / `findMany` / `fromRoute` / `fromRouteBy` / `refresh` exclude soft-deleted rows.
    (`ModelShape.find` appends `and <table>.<softDeleteCol> is null` when applicable so `Models.find`
    stays single-statement and zero-overhead.)
  - `Models.delete(model)`: on a soft-delete model, stamps `deleted_at` (and `updated_at`) where
    `key = ? and deleted_at is null`; returns `boolean`.
  - `Models.forceDelete(model)`: always hard-deletes by key; returns `boolean`.
  - `Models.restore(model)`: requires `@SoftDeletes`; clears `deleted_at` (refreshes `updated_at`) and
    returns the restored record (`NotFoundException` if gone).
  - `Models.trashed(model)`: `true` iff the model supports soft deletes and `deleted_at != null`.
  - `Models.destroy(type, ids...)`: soft-deletes on `@SoftDeletes` models; `Models.forceDestroy(type, ids...)`
    always hard-deletes.
- **Eager loading:** `EagerLoader` queries related models through `ModelQuery`, so soft-deleted related
  records are excluded by default and included when `withQuery("rel", q -> q.withTrashed())` is passed.

---

## 2. Model Lifecycle Hooks & Events

Package `io.belac.larajava.database.model`.

- `ModelObserver<T>`: interface with default no-op methods for immutable records:
  - `Values creating(Values values)` (may transform values before insert)
  - `void created(T model)`
  - `Values updating(T existing, Values changes)` (may transform changes before update)
  - `void updated(T previous, T current)`
  - `Values saving(@Nullable T previous, Values values)` (runs before create, update, save)
  - `void saved(T model)` (runs after create, update, save)
  - `void deleting(T model)` / `void deleted(T model)`
  - `void forceDeleting(T model)` / `void forceDeleted(T model)`
  - `void restoring(T model)` / `void restored(T model)`
- `ModelHooks`: per-`Database` registry (`db.hooks()`, static shortcuts `Models.observe(Class<T>, ModelObserver<T>)`
  and `Models.hooks()`). Zero allocation when no observers are registered for a model type.
- `Models.withoutEvents(Callable<R>)` / `Models.withoutEvents(Runnable)`: suppresses hooks and
  model events inside the dynamic scope via `ScopedValue<Boolean>`.
- Sealed `ModelEvent<T>` records (`ModelCreated`, `ModelUpdated`, `ModelDeleted`, `ModelForceDeleted`,
  `ModelRestored`) — dispatched when an `EventDispatcher` service is bound in the active application
  (respecting `AfterCommit`).

---

## 3. Query & Relationship Depth

Packages `io.belac.larajava.database.query`, `io.belac.larajava.database.model`, `larajava-processor`.

- **Query builder (`Query` + `Grammar`):**
  - Subqueries: `whereIn(col, Consumer<Query>)`, `whereNotIn(col, Consumer<Query>)`,
    `whereExists(Consumer<Query>)`, `whereNotExists(Consumer<Query>)`,
    `orWhereExists(Consumer<Query>)`, `orWhereNotExists(Consumer<Query>)`,
    `whereSub(col, op, Consumer<Query>)`, `selectSub(alias, Consumer<Query>)`,
    `Database.fromSub(Consumer<Query>, alias)` / `DB.fromSub(...)`.
  - Unions: `union(Query)` and `unionAll(Query)`.
  - Locking: `lockForUpdateSkipLocked()`, `lockForUpdateNoWait()`, `sharedLockSkipLocked()`,
    `sharedLockNoWait()`.
  - Ordering: `inOrderOf(String column, Collection<?> values)` via `case ... when ? then 0 ... else N end`.
- **Existence filters (`ModelQuery`):**
  - `has(relation)`, `has(relation, operator, count)`, `doesntHave(relation)`
  - `whereHas(relation, UnaryOperator<ModelQuery<?>>)` (+ `(operator, count)` overload)
  - `whereDoesntHave(relation, UnaryOperator<ModelQuery<?>>)`
  - `whereRelation(relation, column, value)` and `whereRelation(relation, column, operator, value)`
  - Supports `BELONGS_TO`, `HAS_ONE`, `HAS_MANY`, `BELONGS_TO_MANY`, and respects related `@SoftDeletes`.
- **Related aggregates (`ModelQuery` + `EagerLoader` + `larajava-processor`):**
  - Annotations on `@Nullable` model components:
    - `@Sum(relation = "...", column = "...")` (`@Nullable BigDecimal`, `@Nullable Long`, or `@Nullable Double`)
    - `@Avg(relation = "...", column = "...")` (`@Nullable Double` or `@Nullable BigDecimal`)
    - `@Min(relation = "...", column = "...")` (`@Nullable BigDecimal`, `@Nullable Long`, `@Nullable Double`, `@Nullable Instant`, `@Nullable String`)
    - `@Max(relation = "...", column = "...")` (same)
    - `@Exists("relation")` (`@Nullable Boolean`)
  - `ModelQuery` methods: `withSum(relation, column)`, `withAvg(relation, column)`, `withMin(relation, column)`,
    `withMax(relation, column)`, `withExists(relation)`.
- **Plain JSON columns (`@JsonColumn`) & `DB_TIME_PRECISION`:**
  - `@JsonColumn` on a `@Model` component stores any Jackson-serializable type (record, `List<T>`,
    `Map<String, Object>`, etc.) as JSON text in SQLite/MySQL/PostgreSQL, decoded transparently on read
    and encoded on write with no runtime model reflection.
  - `DB_TIME_PRECISION` (`micros` default, `millis`, `seconds`) in `DatabaseConfig` controls timestamp
    truncation in `Models` and `ModelQuery`.

---

## 4. Cursor Pagination & Bulk Model Writes

Packages `io.belac.larajava.database.pagination` and `io.belac.larajava.database.model`.

- **Cursor pagination:**
  - `Cursor` (`@ValueBased` record): URL-safe base64 JSON of `(Map<String, @Nullable Object> parameters, boolean pointsToNextItems)`.
    `Cursor.encode()` / `Cursor.decode(@Nullable String)` (malformed input yields `null`).
  - `CursorPage` (`@ValueBased` record `(@Nullable Cursor cursor, int size, String parameter)`):
    `CursorPage.fromRequest(int size)`, `CursorPage.fromRequest(String param, int size)`,
    `CursorPage.of(@Nullable String encoded, int size)`.
  - `CursorPaginator<T>`: immutable, Laravel JSON shape (`data`, `path`, `per_page`, `next_cursor`,
    `next_page_url`, `prev_cursor`, `prev_page_url`), `items()`, `perPage()`, `nextCursor()`,
    `previousCursor()`, `nextPageUrl()`, `previousPageUrl()`, `hasMorePages()`, `onFirstPage()`,
    `map`, `withQueryString`, `appends`, `withPath`.
  - `Query.cursorPaginate(Class<T>|RowMapper<T>, CursorPage)` and `ModelQuery.cursorPaginate(CursorPage)`:
    supports multi-column `ORDER BY` (ASC/DESC), builds keyset tuple comparisons without `OFFSET` or `COUNT(*)`,
    reverses `prev` queries back into requested order, and runs eager loads on the returned page only.
- **Bulk model writes & replicate (`Models`):**
  - `Models.insertMany(Class<T> type, List<Values> rows)` — validates columns & required fields, populates
    timestamps and UUIDv7 keys, encodes custom columns, inserts in chunks.
  - `Models.createMany(Class<T> type, List<Values> rows)` — persists and returns `List<T>` (firing hooks/events).
  - `Models.upsert(Class<T> type, List<Values> rows, List<String> uniqueBy, List<String> updateColumns)`.
  - `Models.replicateAttributes(T model, String... except)` — returns `Values` with key, timestamps,
    soft-delete column, and `except` columns stripped.
  - `Models.replicate(T model, Values overrides, String... except)` / `Models.replicate(T model, String... except)` —
    creates and persists a cloned row with fresh key and timestamps.

---

## 5. Factories, Seeding & Database Test Assertions

Packages `io.belac.larajava.database.factory`, `io.belac.larajava.database.seeding`,
`io.belac.larajava.database.testing`, `larajava-console`.

- **`Factory<T>`:** abstract base class (immutable fluent configuration):
  - Subclass implements `Class<T> modelType()` and `Values definition(FakeData fake)`.
  - Fluent methods: `count(int)`, `state(Values)`, `state(UnaryOperator<Values>)`,
    `state(BiFunction<Values, Integer, Values>)`, `sequence(Values...)`,
    `forModel(Object parent, String foreignKey)`, `forFactory(Factory<?> parent, String foreignKey)`,
    `has(Factory<?> child, String foreignKey)`, `afterMaking(Consumer<Values>)`, `afterCreating(Consumer<T>)`.
  - Terminals: `makeValues()`, `makeValuesMany()`, `create()`, `create(Values)`, `createMany()`, `createMany(int)`.
  - `FakeData`: lightweight deterministic generator backed by `Random` + `InstantSource` (no external Faker jar).
- **`Seeder` & console commands:**
  - `Seeder` functional interface (`void run() throws Exception`) with `Seeder.call(...)`.
  - `DatabaseCommands.register(console, migrations, seeders)` adds `db:seed [--class=<name>] [--force]`
    and enables `--seed` on `migrate` and `migrate:fresh`.
  - `larajava-console`: adds `make:factory` (`--model`) and `make:seeder` generators.
- **`DatabaseAssertions` (`io.belac.larajava.database.testing`):**
  - `assertDatabaseHas(table, criteria)`, `assertDatabaseMissing(table, criteria)`,
    `assertDatabaseCount(table, expected)`, `assertDatabaseEmpty(table)`,
    `assertModelExists(model)`, `assertModelMissing(model)`,
    `assertSoftDeleted(model)`, `assertNotSoftDeleted(model)`, `assertSoftDeleted(table, criteria)`.

---

## 6. Named Connections, Read Replicas & Redis Session Store

Packages `io.belac.larajava.database` and `io.belac.larajava.redis`.

- **Named connections (`DatabaseManager`):**
  - `ServiceKey<DatabaseManager> KEY`: holds named `Database` instances (`"default"` plus named entries).
  - `DatabaseManager.boot(BootContext)`: reads `DATABASE_URL` as `"default"` and any `DB_CONNECTIONS=analytics,reporting`
    using `DB_<UPPER_NAME>_URL` (and optional `DB_<UPPER_NAME>_*` overrides); also supports programmatic
    `DatabaseManager.builder()`.
  - `DB.connection(String name)`: resolves named connection (`"default"` falls back to `Database.KEY`).
  - `DB.using(String name, Callable<T> / Runnable)` and `DB.using(Database, ...)`: scopes the active
    `Database` via `ScopedValue<Database>` so all `DB.*` and `Models.*` calls inside target that connection.
- **Read/write replicas (`ReadWriteSqlExecutor`):**
  - `DatabaseConfig` adds optional `@Nullable DatabaseUrl readUrl` (`DB_READ_URL`) and `boolean sticky` (`DB_STICKY`, default `true`).
  - `ReadWriteSqlExecutor` routes read queries outside transactions to the read `SqlExecutor`, and writes/transactions
    to the write `SqlExecutor`.
  - When `sticky` is enabled, a write marks the current request/scope sticky (via `ScopedValue`), routing subsequent
    reads in the same scope to the primary for read-after-write consistency.
- **Redis session store (`larajava-redis`):**
  - `RedisSessionStore implements SessionStore`: stores payloads under `<prefix>:session:<id>` with millisecond TTL,
    uses atomic `XX` updates when `existing == true` so logged-out sessions are never resurrected, and tracks
    per-user session IDs in `<prefix>:user_sessions:<userId>` to support `destroyOthers(userId, keepSessionId)`.
  - `RedisSessions.boot(...)` service factory helper; tested against live ephemeral `redis-server`.
