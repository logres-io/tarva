# Design: the database layer (phase 2)

Module `larajava-database`, package root `io.belac.larajava.database`. This is the contract the
code is written from. The reference is Laravel Go's database, query builder, schema and
migrations docs; names follow it in camelCase, and behaviour follows it unless stated.

## How Go's shapes map to Java

| Laravel Go | Larajava |
|---|---|
| `ctx` carries the connection and the transaction | A `ScopedValue` carries them; nothing is passed |
| `db.Select[T](ctx, sql, args...)` | `DB.select(Post.class, sql, args...)` |
| `db.Table("posts").WhereEq(...).Get[Post](r)` | `DB.table("posts").whereEq(...).get(Post.class)` |
| `(T, error)` | returns `T`, throws an unchecked exception |
| `*db.NotFoundError` (404 in handlers) | `NotFoundException extends HttpException` (status 404) |
| `db.Values{"title": "x"}` | `Values.of("title", "x")` |
| `db.Transaction(ctx, func(ctx) error)` | `DB.transaction(() -> { ... })` |
| struct scanning by snake_case column | record mapping by snake_case column |
| `schema.Create(ctx, "posts", func(table))` | `Schema.create("posts", table -> { ... })` |
| `db.Migration{Name, Run, NoTransaction}` | `Migration.of(name, body)` / `.withoutTransaction()` |

## House rules (the whole repo)

- Java 27 source level, no preview features. One top-level type per file; **no nested, inner or
  anonymous classes** (lambdas are fine). Package-private unless it is API.
- Every package has a `package-info.java` with `@NullMarked` (jspecify). Use `@Nullable` where
  null is allowed.
- Values are records carrying `@io.belac.larajava.ValueBased`; outcomes are sealed types.
- No reflection or classpath scanning for wiring. The one reflective place is `RecordMapper`
  (below), which resolves once per class and caches method handles.
- Time comes from the injected `InstantSource`, never `Instant.now()`.
- Logging: SLF4J API only; values as key-values (`LOG.atDebug().setMessage("query ran")
  .addKeyValue("duration_ms", ms).log()`), never `{}` in info/warn/error messages. Never log bound
  values or secrets; SQL text is fine.
- Javadoc uses `///` Markdown comments. Plain, short, says what a caller needs.
- Threads: all I/O on virtual threads. A library gets its threads from
  `io.belac.larajava.concurrent.Threads` (see the connection pool below). No `ThreadLocal`; use `ScopedValue`.
- Allocation: nothing per query that can be built once. No `String.format` on hot paths.
- Tests: JUnit 6 + AssertJ, real SQLite database in a temp file (never mocks), names say the
  behaviour. Tests must not use nested classes either; helper types get their own files.

## Verifying

This workspace has JDK 21 only and no network. The check is:

```sh
/home/claude/verify/verify.sh 2>&1 | tail -30
```

It copies every module's sources, compiles them on JDK 21 with preview on (for `ScopedValue`)
against jars in `/home/claude/m2flat` (HikariCP 7.1.0, sqlite-jdbc 3.47.2.0, SLF4J, Jackson 3,
picocli, JUnit 6, AssertJ), and runs every test. It must end with `0 tests failed` and print no
compiler warnings or errors. Do not edit `verify.sh` or anything outside the files you own
without saying so. Do not use Java APIs newer than 21 other than `ScopedValue`.

## 1. Foundation (package `io.belac.larajava.database`)

### Configuration

`DatabaseConfig` record, from `Config`:

| Field | Variable | Default |
|---|---|---|
| url | `DATABASE_URL` | required |
| maxConnections | `DB_MAX_CONNECTIONS` | 10 |
| minIdle | `DB_MIN_IDLE` | 0 (connections open lazily and close when idle, for low memory) |
| connectionTimeout | `DB_CONNECTION_TIMEOUT` | 10s |
| idleTimeout | `DB_IDLE_TIMEOUT` | 60s |

URL schemes, as in Laravel Go: `postgres://user:pass@host:port/db`, `mysql://…`, `mariadb://…`,
`sqlite:relative/path.db`, `sqlite:///absolute/path.db`. `DatabaseUrl` parses a URL into a
`Dialect`, a JDBC URL, and credentials. Unknown scheme → `ConfigException` naming `DATABASE_URL`.

`Dialect` enum: `POSTGRES`, `MYSQL`, `MARIADB`, `SQLITE`.

### `Database`

```java
public final class Database implements AutoCloseable {
  public static final ServiceKey<Database> KEY = ServiceKey.create("database");
  public static Database boot(BootContext ctx);   // config from ctx, registers ctx.onClose(this::close)
  public static Database open(DatabaseConfig config, Threads threads, InstantSource clock);
  public Dialect dialect();
  public InstantSource clock();
  // everything DB.* offers, as instance methods
}
```

Apps register it with `.withServices(Database.KEY, Database::boot)`.

`DB` is a final class of static methods that forward to `Database.KEY.get()`, so app code reads
`DB.table("posts")`, `DB.select(...)`, `DB.transaction(...)`, like Laravel's `DB::` and Go's `db.`.

### The connection pool

`ConnectionPool` is Larajava's own, made for one virtual thread per request. A
general-purpose pool such as HikariCP (used until December 2026) keeps a per-thread list of
the connections a thread used last, and wraps every connection, statement and result set in a
proxy. A virtual thread borrows once or a few times and ends, so the list is built and
discarded per request and the proxies are garbage on every query.

- **Borrowing.** A semaphore with one permit per connection, and a stack of idle
  connections. The connection used last is taken first, so the rest age and are closed.
  Borrowing and returning allocate nothing: a borrower gets the driver's own `Connection`
  inside a `PooledConnection` that lives as long as the connection.
- **Not first-come-first-served.** The semaphore lets a thread that asks just as a connection
  comes back take it ahead of the queue. A request that runs several statements in a row
  usually gets back the connection it has just returned, with no waiter to wake in between.
  A strictly fair queue measured 10% slower on a paginated read for the same tail latency.
- **Per statement outside a transaction, held inside one.** A statement outside a
  transaction borrows for that statement only, so a slow query never keeps other readers
  from the pool. `DB.transaction` holds one connection from `begin` to commit or rollback.
- **Trust, then verify.** A connection borrowed again within half a second is used as it is;
  one idle for longer is checked with the driver's `isValid` first, and replaced if dead. A
  connection is closed after 30 minutes (a little less for some, so that they do not all go
  at once), after the idle timeout while more than `minIdle` are open, when a statement
  outside a transaction failed and the driver closed it, and when a transaction ends
  without commit or rollback.
- **No threads.** Housekeeping is one task on the application's scheduler, which passes the
  work to a virtual thread because closing and opening connections can wait on the network.
  `DatabaseTest.thePoolStartsNoPlatformThreads` checks that opening the pool and using it
  starts no platform thread.
- **Lazy.** No connection is opened until one is needed (or `DB_MIN_IDLE` asks for some), so
  a database that is down does not stop the app booting. A borrower opens its own
  connection; the driver is told to give up after `DB_CONNECTION_TIMEOUT`.
- **Limits.** Never more than `DB_MAX_CONNECTIONS`: every connection is either idle in the
  stack or held by the owner of one permit. A borrower that gets none within
  `DB_CONNECTION_TIMEOUT` fails with a `QueryException` whose failure is
  `CONNECTION_FAILURE`.

For SQLite the driver is given `journal_mode=WAL`, `foreign_keys=true` and
`busy_timeout=5000` for each connection, and the pool is cut to one connection when WAL did
not take. No JMX, no metrics registry.

The JDBC layer sits behind a package-private interface (`SqlExecutor`: run a query with
arguments and a row callback; run an update; begin/commit/rollback/savepoint) so a second
backend, the Vert.x SQL client, can be added and benchmarked later without touching callers.

### Raw queries

```java
<T> List<T> select(Class<T> type, String sql, Object... args);        // empty list when no rows
<T> List<T> select(RowMapper<T> mapper, String sql, Object... args);
<T> T selectOne(Class<T> type, String sql, Object... args);           // NotFoundException when no row
ExecResult exec(String sql, Object... args);                          // rowsAffected(), lastInsertId()
void unprepared(String sql);                                          // several statements, no binding
```

- Placeholders are `?` on every database.
- Bindable values: `String`, any `Number`, `Boolean`, `BigDecimal`, `Instant`, `LocalDate`,
  `LocalDateTime`, `LocalTime`, `UUID`, `byte[]`, an `Enum` (its `name()`), `null`, and
  `DB.in(collection)`, which expands one `?` to one per item (empty collection →
  `IllegalArgumentException`). Anything else → `IllegalArgumentException` naming the type.
- `Instant` is stored in UTC. On SQLite it is written as ISO-8601 text with microseconds
  (`2026-12-11T09:30:00.000000Z`); on the others as a timestamp. Reading reverses it.
- `ExecResult` is a `@ValueBased` record.

### Row mapping

`RowMapper<T>`: `T map(Row row)`. `Row` is a read-only view of the current result row with typed
getters by column name (`string`, `longValue`, `intValue`, `bool`, `instant`, `decimal`,
`bytes`, `uuid`, `localDate`, `isNull`, `has`), plus nullable variants where needed. Do not copy
the row into a map unless someone asks for a detached copy (`Row.detach()`).

`select(Class<T>)` resolves a mapper once per class and caches it (a `ClassValue`):

- `Row.class` → detached rows.
- A scalar type (`String`, `Long`, `Integer`, `Boolean`, `BigDecimal`, `Instant`, `UUID`, …) →
  the first column.
- A record → `RecordMapper`: each component maps to the snake_case column of its name
  (`createdAt` → `created_at`, `userId` → `user_id`); `@Column("name")` on a component
  overrides it. Extra columns are ignored. A missing column is an error naming the record and
  column. A `NULL` for a component not marked `@Nullable` (and not `Optional`) is an error naming
  the column; primitives never accept `NULL`. Uses the canonical constructor through a cached
  `MethodHandle`. (An annotation processor will generate these mappers in the models slice;
  `RecordMapper` then becomes the fallback.)

### Transactions

```java
void transaction(TransactionBody body) throws Exception;              // body: void run() throws Exception
<T> T transactionValue(Callable<T> body) throws Exception;
void transactionWithAttempts(int attempts, TransactionBody body) throws Exception;
void afterCommit(Runnable hook);
```

- The transaction is carried by a `ScopedValue`; every query on the same thread inside the body
  joins it. Commit on normal return, roll back on any exception (which is rethrown).
- A nested `transaction` makes a savepoint; failure rolls back to it and rethrows.
- `transactionWithAttempts` retries the whole body on deadlock or lock timeout only.
- `afterCommit` hooks run after the outermost commit, in order; outside a transaction they run
  immediately. A failing hook is logged and does not undo the commit.
- Tasks started with `Tasks.all` inside a transaction do **not** join it (a JDBC connection is
  not safe to share between threads); they run on their own connections. Say so in the Javadoc.

### Errors

- `QueryException` (unchecked): a failed statement. Message includes the SQL, never the values.
  `failure()` returns `DatabaseFailure`: `UNIQUE_VIOLATION`, `FOREIGN_KEY_VIOLATION`,
  `CHECK_VIOLATION`, `DEADLOCK`, `LOCK_TIMEOUT`, `CONNECTION_FAILURE`, `OTHER`; classified from
  SQLState and, for SQLite, the vendor code.
- `NotFoundException extends io.belac.larajava.http.HttpException`: status 404, message
  `Not Found`. So a handler that calls `first`/`find` on a missing row answers 404 with no code.
- `MultipleRowsException` (unchecked) for `sole`.

### Query logging

At debug level, one event per statement: message `query ran`, key-values `sql`, `duration_ms`,
`connection`. Never the bound values.

## 2. Query builder (package `io.belac.larajava.database.query`)

`DB.table("posts")` returns a `Query`. It is a mutable builder used by one thread; terminal
methods run it. SQL is produced by a `Grammar` per dialect (identifier quoting: `"x"` on
Postgres and SQLite, `` `x` `` on MySQL/MariaDB). **Every value is bound, never inlined.**
Column and table names are validated (`[A-Za-z_][A-Za-z0-9_]*`, optional `table.column`,
optional ` as alias` in selects, `*`) and quoted; anything else → `IllegalArgumentException`.
Raw fragments go through the `…Raw` methods only.

Operators accepted by `where`/`having`/`join`: `=`, `!=`, `<>`, `<`, `<=`, `>`, `>=`, `like`,
`not like`. Anything else → `IllegalArgumentException`.

In scope for this slice (names exactly as below):

- **Columns:** `select(cols...)`, `selectRaw(sql, args...)`, `distinct()`.
- **Where:** `where(col, op, val)`, `orWhere(col, op, val)`; `whereEq/Ne/Lt/Le/Gt/Ge(col, val)`
  and `orWhereEq/…`; `whereLike(col, pattern, caseSensitive)`, `whereNotLike(...)`;
  `whereNull`, `whereNotNull`; `whereIn(col, collection)`, `whereNotIn(col, collection)` (empty
  collection: `whereIn` matches no rows, `whereNotIn` matches all); `whereBetween(col, lo, hi)`;
  `whereColumn(col1, op, col2)`; `whereGroup(q -> …)`, `orWhereGroup(q -> …)`;
  `whereRaw(sql, args...)`, `orWhereRaw(sql, args...)`; `when(condition, q -> …)`.
- **Order:** `orderBy(col)`, `orderByDesc(col)`, `latest(col)`, `oldest(col)`,
  `inRandomOrder()`, `orderByRaw(sql, args...)`, `reorder()`.
- **Group:** `groupBy(cols...)`, `having(col, op, val)`, `havingRaw(sql, args...)`.
- **Limit:** `limit(n)`, `offset(n)`, `forPage(page, perPage)` (1-based).
- **Joins:** `join(table, col1, op, col2)`, `leftJoin(...)`, `rightJoin(...)`, `crossJoin(table)`.
- **Read:** `get(Class<T>)`, `first(Class<T>)`, `find(Class<T>, id)`, `sole(Class<T>)`,
  `value(Class<V>, col)`, `pluck(Class<V>, col)`, `exists()`. `first`, `find`, `sole` and
  `value` throw `NotFoundException` when there is no row; `sole` throws
  `MultipleRowsException` when there are several. `get` and `pluck` return empty lists.
  Each `Class<T>` method has a `RowMapper<T>` twin.
- **Aggregates:** `count()` (long), `countDistinct(col)`, `sum(Class<T>, col)` (zero when no
  rows), `avg/min/max(Class<T>, col)` (null when no rows; return type `@Nullable T`).
- **Chunks:** `chunkById(Class<T>, size, col, Consumer<List<T>>)`, `lazyById(Class<T>, size, col)`
  returning a `Stream<T>` that pages by key.
- **Write:** `insert(Values... rows)`, `insertGetId(Values)` (long), `insertOrIgnore(Values...)`
  (rows inserted), `upsert(List<Values> rows, List<String> uniqueCols, @Nullable List<String>
  updateCols)` (null updates every non-unique column), `updateOrInsert(Values attrs, Values
  values)`, `update(Values)` (rows changed), `increment(col, amount)`, `decrement(col, amount)`,
  `delete()` (rows deleted), `truncate()`.
- **Locks:** `lockForUpdate()`, `sharedLock()` (ignored on SQLite, which locks the database).
- **Debug:** `toSql()` returning a `@ValueBased` record `Sql(String sql, List<Object> args)`.

`Values` (in `io.belac.larajava.database`): an ordered column→value list, `Values.of("title",
"x", "votes", 1)` and `Values.of(Map)`. A value may be `DB.raw("votes + ?", 1)`.

Not in this slice (record them in `docs/parity.md` as missing): subqueries (`TableSub`,
`SelectSub`, `WhereSub`, `WhereExists`, `JoinSub`, `OrderBySub`), `JoinOn`, unions, JSON
operators, date helpers, full-text, vectors, `InsertUsing`, `UpsertSet`, `Cursor`, `Chunk`,
`LimitPer`, `InOrderOf`, `SkipLocked`/`NoWait`, pagination, read replicas, named connections.

## 3. Schema builder (package `io.belac.larajava.database.schema`)

`Schema` is a final class of static methods using the bound `Database`:
`create(table, t -> …)`, `alter(table, t -> …)`, `rename(from, to)`, `drop(table)` (error if
missing), `dropIfExists(table)`, `hasTable(table)`, `hasColumn(table, column)`,
`hasColumns(table, cols...)`, `tables()`, `columns(table)`.

`Blueprint` column methods (each returns a `ColumnDefinition` for modifiers):
`id()`, `increments`, `bigIncrements`, `integer`, `bigInteger`, `smallInteger`, `tinyInteger`,
`floatColumn`, `doubleColumn`, `decimal(name, total, places)`, `bool(name)`, `string(name)`
(255; `.length(n)`), `charColumn`, `text`, `mediumText`, `longText`, `enumeration(name,
values...)`, `json`, `jsonb`, `date`, `time`, `dateTime`, `timestamp`, `timestamps()`,
`softDeletes()`, `binary`, `uuid`, `ulid`, `foreignId(name)`, `rememberToken()`.
(`float`, `double`, `char`, `boolean`, `enum` and `default` are Java keywords, hence the names.)

Modifiers: `nullable()` (columns are NOT NULL by default), `defaultValue(value)` (string,
number, boolean or `DB.raw`), `useCurrent()`, `unsigned()` (MySQL/MariaDB only, ignored
elsewhere), `length(n)`, `comment(text)`, `primary()`, `unique()`, `index()`.

Foreign keys: `foreignId("user_id").constrained()` (infers `users.id`), `.references(table)` /
`.references(table, column)`, actions `cascadeOnDelete()`, `restrictOnDelete()`,
`nullOnDelete()`, `noActionOnDelete()` and the `…OnUpdate()` set;
`foreign(cols...).references(table, column)` on existing columns.

Table level: `primary(cols...)`, `unique(cols...)`, `index(cols...)`, each with `.name(n)`.
Default names: `{table}_{columns}_{kind}`: `users_email_unique`,
`users_team_id_created_at_index`, `posts_user_id_foreign`.

In `alter`: adding columns and indexes, `renameColumn(old, new)`, `dropColumn(names...)`,
`dropIndex(name)`, `dropUnique(name)`, `dropForeign(name)`, `dropTimestamps()`,
`dropSoftDeletes()`.

Type mapping must be right for SQLite and PostgreSQL and reasonable for MySQL/MariaDB.
`timestamp` is `timestamp` on PostgreSQL and `datetime` elsewhere. `id()` is
`bigserial primary key` on PostgreSQL, `integer primary key autoincrement` on SQLite, `bigint
unsigned auto_increment primary key` on MySQL/MariaDB.

Not in this slice (record in `docs/parity.md`): `change()`, SQLite table rebuilds (so on SQLite,
adding a foreign key to an existing table is unsupported and throws a clear error), generated
columns, full-text/spatial/vector indexes, morphs, views, `WithoutForeignKeyConstraints`,
`Online()`, checks, schema dumps.

## 4. Migrations (package `io.belac.larajava.database.migrations`)

Forward-only, compiled into the jar, listed explicitly (no scanning):

```java
public final class Migrations {
  public static final List<Migration> ALL = List.of(
      Migration.of("2026_11_10_120000_create_posts_table", CreatePostsTable::run));
}
```

- `Migration` is a `@ValueBased` record `(String name, MigrationBody body, boolean
  transactional)`; `MigrationBody` is `void run() throws Exception`.
- `Migrator` (constructed with the `Database` and the list): `migrate()` runs pending
  migrations in name order, each with its row in the `migrations` table (columns `id`,
  `migration`, `batch`) in one transaction, and stops on the first failure. A
  non-transactional migration runs statement by statement and records itself afterwards.
  Duplicate names → refuse to run. Returns the names it ran.
- `fresh()` drops every table, then migrates.
- `status()` returns rows of `(migration, batch, status)` with status `ran`, `pending`,
  `pending, out of order` or `ran, not registered`.
- Console commands (picocli, one top-level class each, registered through
  `DatabaseCommands.register(Console console, Supplier<List<Migration>> migrations)`):
  `migrate [--force]`, `migrate:fresh [--force]`, `migrate:status`. When `APP_ENV` is
  `production` or unset, `migrate` and `migrate:fresh` refuse to run without `--force` (there is
  no prompt). Output goes to the command's `PrintWriter` from picocli's spec, as
  `RouteListCommand` in `larajava-console` does.

Not in this slice: `make:migration`, `schema:dump`, `--database`, `--seed`.
