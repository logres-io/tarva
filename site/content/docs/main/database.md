---
title: Database Getting Started
lead: Configure SQLite, PostgreSQL, and MySQL/MariaDB with virtual-thread or Vert.x reactive pools, ambient transactions, nested savepoints, read/write replicas, raw SQL, query logging, and transactional testing.
---

## Supported Dialects & Drivers

Tarva runs the same SQL dialect suite across both stacks with zero external ORM bloat:

- **SQLite:** `sqlite-jdbc` in Java; built-in `node:sqlite` (`DatabaseSync`) on Node.js (`@tarvajs/runtime-node`) and native Zig `bun:sqlite` on Bun (`@tarvajs/runtime-bun`). Both TypeScript drivers automatically enable `PRAGMA foreign_keys = ON`, plus `PRAGMA journal_mode = WAL` and `PRAGMA busy_timeout = 5000` for file-backed databases.
- **PostgreSQL:** Tarva's own virtual-thread JDBC `ConnectionPool` or the non-blocking Vert.x 5 SQL client (`tarva-database-vertx`) in Java; `postgres.js` on Node.js and native Zig `Bun.SQL` on Bun.
- **MySQL & MariaDB:** Tarva's JDBC pool or `tarva-database-vertx` in Java; `mysql2/promise` on Node.js and `Bun.SQL` on Bun.

## Configuration & Booting

### Connection URLs & Pool Settings

Tarva reads a standard `DATABASE_URL` and translates it cleanly into the underlying driver's format. Positional `?` placeholders work identically across every dialect (Tarva rewrites `?` to `$1, $2, ...` on PostgreSQL while skipping string literals, identifiers, and comments).

| URL Scheme | Dialect | Java `DatabaseUrl` | TypeScript `openSqlDriver` |
| --- | --- | --- | --- |
| `postgres://user:pass@host:5432/app` (or `postgresql://`) | PostgreSQL | `jdbc:postgresql://...` | `postgres.js` / `Bun.SQL` |
| `mysql://user:pass@host:3306/app` | MySQL | `jdbc:mysql://...` | `mysql2` / `Bun.SQL` |
| `mariadb://user:pass@host:3306/app` | MariaDB | `jdbc:mariadb://...` | `mysql2` / `Bun.SQL` |
| `sqlite:database/app.db` or `sqlite:///var/data/app.db` | SQLite | `jdbc:sqlite:...` | `node:sqlite` / `bun:sqlite` |

:::note SQLite `:memory:` in Java vs TypeScript
Java's `DatabaseUrl.parse(...)` intentionally rejects `:memory:` and `file:` URIs because each pooled JDBC connection would see its own isolated in-memory database; always use a file path (such as a temporary file in tests). TypeScript's `openSqlite()` defaults to `":memory:"` because `node:sqlite` and `bun:sqlite` hold a single handle.
:::

In Java, `DatabaseConfig.from(config)` binds all pool, replica, and reliability settings from environment variables or config keys:

| Environment Variable | Config Key | Default | Description |
| --- | --- | --- | --- |
| `DATABASE_URL` | `database.url` | *(required)* | Primary connection URL |
| `DB_MAX_CONNECTIONS` | `db.max-connections` | `10` (Java), `16` (TS) | Maximum open connections in the pool |
| `DB_MIN_IDLE` | `db.min-idle` | `0` | Minimum idle connections kept warm (Java) |
| `DB_CONNECTION_TIMEOUT` | `db.connection-timeout` | `10s` | Max wait when borrowing a connection (Java) |
| `DB_IDLE_TIMEOUT` | `db.idle-timeout` | `60s` | Idle time before closing surplus connections (Java) |
| `DB_STATEMENT_CACHE_SIZE` | `db.statement-cache-size` | `256` | Per-connection prepared statement cache (`0` disables, Java) |
| `DB_TIME_PRECISION` | `db.time-precision` | `micros` | Model timestamp truncation: `seconds`, `millis`, or `micros` (Java) |
| `DB_READ_URL` | `db.read-url` | *(none)* | Optional read-replica URL |
| `DB_STICKY` | `db.sticky` | `true` | Pin reads to primary after a write in the same sticky scope |
| `DB_MAX_LIFETIME` | `db.max-lifetime` | `30m` | Connection rotation lifetime; `0s` disables (Java) |
| `DB_KEEPALIVE` | `db.keepalive` | `0s` | Proactive idle connection validation interval (Java) |
| `DB_LEAK_DETECTION` | `db.leak-detection` | `0s` | Warn when a borrowed connection is held longer than threshold (Java) |

In TypeScript multi-worker HTTP servers (`@tarvajs/runtime-node` and `@tarvajs/runtime-bun`), `openDatabase(url)` automatically splits `DB_MAX_CONNECTIONS` evenly across HTTP workers unless `TARVA_DB_POOL_SPLIT=false` or an explicit `{ maxConnections }` option is passed.

### One Limit for Many Databases (Java)

With one pool per tenant, `DB_MAX_CONNECTIONS` limits each tenant but not their sum. Give the pools a `SharedConnectionLimit` to cap them together. Every database can always open its guaranteed connections; the rest of the total is overflow that busy databases share:

```java
import dev.tarva.database.Database;
import dev.tarva.database.SharedConnectionLimit;

// 10 tenants: 4 guaranteed each (40), and 60 for whoever is busy
var limit = new SharedConnectionLimit(100, 4, 10);
Database acme = Database.open(acmeConfig, threads, clock, limit);
Database globex = Database.open(globexConfig, threads, clock, limit);
```

- The guarantee is reserved room, not open connections: quiet databases still close their idle connections.
- When the overflow is used up, an idle overflow connection of another database is closed to make room; if there is none, the borrower waits up to `DB_CONNECTION_TIMEOUT`.
- Each pool's own `maxConnections` still applies, so set it high enough to use the overflow.
- `limit.resize(total, databases)` adjusts the limit while pools are open, for example when a tenant is added.
- The limit is per application instance, and read-replica pools are not counted.

### Registering the Database Service

Register the database once at application boot so every request, job, and command can use the static `DB` facade:

:::tabs
```java Java 27
import dev.tarva.database.Database;
import dev.tarva.foundation.Application;

Application app = Application.configure()
    .withServices(Database.KEY, Database::boot)
    .build();
```
```ts TypeScript
import { Application } from "@tarvajs/core";
import { DB_KEY, DatabaseManager } from "@tarvajs/database";
import { openDatabase } from "@tarvajs/runtime-node"; // or "@tarvajs/runtime-bun"

const primaryDb = await openDatabase(process.env.DATABASE_URL ?? "sqlite:database/app.db");
const manager = new DatabaseManager(primaryDb);

const app = Application.configure()
  .withServices(DB_KEY, (ctx) => {
    ctx.onClose(() => manager.close());
    return manager;
  })
  .build();
```
:::

### Non-Blocking Vert.x 5 SQL Pool (Java)

For PostgreSQL, MySQL, and MariaDB workloads where you want Netty/Vert.x non-blocking SQL transport instead of JDBC, swap `Database::boot` for `VertxDatabase::boot` from `tarva-database-vertx`. Every `DB`, `Query`, `Schema`, `Migrator`, and `Models` call remains identical and blocking on Java 27 virtual threads:

```java Java 27
import dev.tarva.database.Database;
import dev.tarva.database.vertx.VertxDatabase;
import dev.tarva.foundation.Application;

// Owns a dedicated 1-event-loop Vertx instance (honors IO_TRANSPORT):
Application app = Application.configure()
    .withServices(Database.KEY, VertxDatabase::boot)
    .build();

// Or share an existing Vertx instance managed by your application:
Application shared = Application.configure()
    .withServices(Database.KEY, VertxDatabase.boot(sharedVertx))
    .build();
```

## Named Connections & Multi-Database Routing

Use `DatabaseManager` when your application talks to multiple databases (such as `"default"`, `"analytics"`, or `"reporting"`).

In Java, set `DB_CONNECTIONS=analytics,reporting` along with `DB_ANALYTICS_URL` and `DB_REPORTING_URL` (any `DB_<NAME>_*` pool option overrides the global `DB_*` default) and boot `DatabaseManager.KEY`. Both languages expose `DB.connection(name)` and a scoped `DB.using(name, ...)` helper that redirects every `DB.*` and model call inside the block:

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.DatabaseManager;
import dev.tarva.database.Values;
import dev.tarva.foundation.Application;

// Boot from DATABASE_URL + DB_CONNECTIONS=analytics + DB_ANALYTICS_URL:
Application app = Application.configure()
    .withServices(DatabaseManager.KEY, DatabaseManager::boot)
    .build();

// Or assemble programmatically:
DatabaseManager manager = DatabaseManager.builder()
    .defaultConnection(primaryDb)
    .connection("analytics", analyticsDb)
    .build();

// Scope all DB.* and Models.* calls to a named connection:
DB.using("analytics", () -> {
    DB.table("events").insert(Values.of("kind", "signup", "user_id", userId));
});

// Or access a connection directly:
long totalEvents = DB.connection("analytics").table("events").count();
```
```ts TypeScript
import { DB, Database, DatabaseManager } from "@tarvajs/database";
import { openDatabase } from "@tarvajs/runtime-node";

const primaryDb = await openDatabase(process.env.DATABASE_URL!);
const analyticsDb = await openDatabase(process.env.DB_ANALYTICS_URL!);

const manager = new DatabaseManager(primaryDb).add("analytics", analyticsDb);

// Scope all DB.* and model calls to a named connection via AsyncLocalStorage:
await DB.using("analytics", async () => {
  await DB.table("events").insert({ kind: "signup", user_id: userId });
});

// Or query a named connection directly:
const totalEvents = await DB.connection("analytics").table("events").count();
```
:::

## Read / Write Splitting & Sticky Reads

Separate read traffic onto a replica while keeping writes and transactions on the primary.

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.DatabaseConfig;

// Configured automatically when DB_READ_URL is set (or via withReadReplica):
DatabaseConfig cfg = DatabaseConfig.of(primaryUrl)
    .withReadReplica(replicaUrl, true); // sticky = true

// Bind sticky read-after-write consistency per HTTP request:
// Any write pins subsequent reads in the same request to the primary.
router.middleware(DB.stickyMiddleware());

// Or wrap background jobs / commands in an explicit sticky scope:
DB.withStickyScope(() -> {
    DB.table("orders").insert(Values.of("total", 4900));
    // Guaranteed to read from the primary after the write above:
    long count = DB.table("orders").count();
});
```
```ts TypeScript
import { DB, Database, stickyMiddleware, withStickyScope } from "@tarvajs/database";
import { openSqlDriver } from "@tarvajs/runtime-node";

const db = new Database({
  name: "default",
  primary: await openSqlDriver(process.env.DATABASE_URL!),
  readReplica: await openSqlDriver(process.env.DB_READ_URL!),
  sticky: true, // honors DB_STICKY
});

// Bind sticky read-after-write consistency per HTTP request:
router.middleware(stickyMiddleware());

// Or wrap background jobs / commands in an explicit sticky scope:
await withStickyScope(async () => {
  await db.table("orders").insert({ total: 4900 });
  // Guaranteed to read from primary after the write above:
  const count = await db.table("orders").count();
});

// Or force a single read to hit primary explicitly:
const fresh = await db.queryPrimary("SELECT * FROM orders WHERE id = ?", [orderId]);
```
:::

:::note Sticky Read Scopes
Both Java (`DB.stickyMiddleware()` / `DB.withStickyScope(...)`) and TypeScript (`stickyMiddleware()` / `withStickyScope(...)`) automatically route reads to the primary after any write inside that scope when `DB_STICKY=true`. All queries inside `transaction(...)` always hit the primary.
:::

## Transactions, Savepoints & `afterCommit`

Both stacks bind the active transaction to the ambient execution context (`ScopedValue` in Java 27, `AsyncLocalStorage` in TypeScript). Every `DB`, `Query`, Typed SQL, and model call inside `DB.transaction(...)` joins automatically:

- **Automatic rollback:** Any uncaught exception rolls back the transaction and rethrows.
- **Nested savepoints:** Calling `DB.transaction(...)` inside an already-open transaction automatically issues `SAVEPOINT` / `RELEASE SAVEPOINT` / `ROLLBACK TO SAVEPOINT`. Catching an error from a nested transaction rolls back only the inner block while keeping outer changes intact.
- **`afterCommit` hooks:** Callbacks registered with `DB.afterCommit(...)` run in order only after the *outermost* transaction commits (or immediately if no transaction is active). If the transaction or enclosing savepoint rolls back, those hooks are discarded.

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.Values;

// Void transaction with afterCommit side effect:
DB.transaction(() -> {
    long orderId = DB.table("orders").insertGetId(Values.of("user_id", userId, "total", 5000));
    DB.table("accounts").whereEq("id", userId).decrement("balance", 5000);

    DB.afterCommit(() -> Queue.dispatch(new SendReceipt(orderId)));
});

// Returning a value from a transaction:
Order created = DB.transactionValue(() -> {
    Order order = Models.create(Order.class, Values.of(Order_.USER_ID, userId));
    DB.afterCommit(() -> Queue.dispatch(new SendReceipt(order.id())));
    return order;
});

// Automatic deadlock / lock-timeout retry (up to 3 total attempts):
DB.transactionWithAttempts(3, () -> {
    DB.table("inventory").whereEq("sku", sku).lockForUpdate().decrement("qty", 1);
});

// Nested savepoint with partial recovery:
DB.transaction(() -> {
    DB.table("users").insert(Values.of("email", "ada@tarva.dev"));
    try {
        DB.transaction(() -> {
            DB.table("audit_log").insert(Values.of("action", "risky"));
            throw new IllegalStateException("abort inner savepoint only");
        });
    } catch (IllegalStateException ignored) {
        // Inner savepoint rolled back; outer user insert still commits.
    }
});

// Bypass an enclosing transaction (e.g., persist an audit record even if outer rolls back):
DB.outsideTransaction(() ->
    DB.exec("insert into audit_log (event) values (?)", "payment_attempted"));
```
```ts TypeScript
import { DB } from "@tarvajs/database";

// Transaction returning a value, with afterCommit side effect:
const orderId = await DB.transaction(async () => {
  const id = await DB.table("orders").insertGetId({ user_id: userId, total: 5000 });
  await DB.table("accounts").where("id", userId).decrement("balance", 5000);

  await DB.afterCommit(() => queue.dispatch(SendReceipt, { orderId: id }));
  return id;
});

// Automatic deadlock / lock-timeout retry (up to 3 total attempts):
await DB.transactionWithAttempts(3, async () => {
  await DB.table("inventory").where("sku", sku).lockForUpdate().decrement("qty", 1);
});

// Nested savepoint with partial recovery:
await DB.transaction(async () => {
  await DB.table("users").insert({ email: "ada@tarva.dev" });
  try {
    await DB.transaction(async () => {
      await DB.table("audit_log").insert({ action: "risky" });
      throw new Error("abort inner savepoint only");
    });
  } catch {
    // Inner savepoint rolled back; outer user insert still commits.
  }
});

if (DB.current().inTransaction()) {
  // Check whether an ambient transaction is currently open.
}
```
:::

:::warning Transactions & Concurrency
In Java, tasks spawned on separate virtual threads (such as `Tasks.all(...)`) inside `DB.transaction(...)` do **not** inherit the transaction because JDBC connections are not thread-safe. They borrow their own pooled connection and will not see uncommitted writes.
:::

## Raw SQL Queries & Error Classification

Drop down to raw parameterized SQL whenever you need database-specific statements or custom row mapping.

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.DatabaseFailure;
import dev.tarva.database.ExecResult;
import dev.tarva.database.QueryException;
import dev.tarva.database.Row;
import java.util.List;

public record UserSummary(long id, String email) {}

// Map directly to a record (by snake_case column name), Row, or scalar type:
List<UserSummary> users = DB.select(
    UserSummary.class,
    "select id, email from users where id in (?)",
    DB.in(List.of(1L, 2L, 3L)));

// Fetch a single row (throws NotFoundException -> HTTP 404 when absent):
UserSummary user = DB.selectOne(UserSummary.class, "select id, email from users where id = ?", 1L);

// Stream rows one by one without buffering in memory:
DB.selectEach(row -> {
    long id = row.longValue("id");
    String email = row.string("email");
    exportCsv(id, email);
}, "select id, email from users order by id");

// Execute writes and inspect ExecResult(rowsAffected, lastInsertId):
ExecResult res = DB.exec("update users set active = ? where last_seen < ?", false, cutoff);
long updated = res.rowsAffected();

// Run raw DDL or multi-statement scripts (never pass user input!):
DB.unprepared("CREATE INDEX idx_users_email ON users (email)");

// Classify SQL failures portably across SQLite, PostgreSQL, MySQL, and MariaDB:
try {
    DB.exec("insert into users (email) values (?)", email);
} catch (QueryException e) {
    if (e.failure() == DatabaseFailure.UNIQUE_VIOLATION) {
        // Handle duplicate key (also: FOREIGN_KEY_VIOLATION, CHECK_VIOLATION,
        // DEADLOCK, LOCK_TIMEOUT, CONNECTION_FAILURE, OTHER)
    }
}
```
```ts TypeScript
import { DB } from "@tarvajs/database";

// Parameterized SELECT (returns readonly SqlRow[]):
const rows = await DB.query(
  "SELECT id, email FROM users WHERE active = ? ORDER BY id",
  [true],
);

// Parameterized INSERT / UPDATE / DELETE (returns { affectedRows, lastInsertRowid }):
const res = await DB.execute(
  "UPDATE users SET active = ? WHERE last_seen < ?",
  [false, cutoff],
);
console.log(res.affectedRows);
```
:::

## Query Logging & Pool Metrics

- **Java:** Every statement emits a structured SLF4J `DEBUG` log entry (`query ran` with `sql`, `duration_ms`, and `connection`) via `QueryLog` on the `dev.tarva.database.Database` logger—bound parameter values are **never** logged. Inspect live JDBC pool counters anytime with `DB.poolStats()`, which returns a `PoolStats(max, open, active, idle, waiting, totalBorrows, totalTimeouts, totalCreated, totalRetired, totalLeaks)` record (or `null` on non-JDBC backends).
- **TypeScript:** Attach a listener directly to any `Database` instance with `db.onQuery(listener)` to receive `{ sql, params, durationMs, connection }` for every query and execution.

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.database.PoolStats;

PoolStats stats = DB.poolStats();
if (stats != null) {
    LOG.info("DB pool active={} idle={} waiting={} leaks={}",
        stats.active(), stats.idle(), stats.waiting(), stats.totalLeaks());
}
```
```ts TypeScript
import { DB } from "@tarvajs/database";

DB.current().onQuery(({ sql, durationMs, connection }) => {
  if (durationMs > 100) {
    console.warn(`[slow query] (${connection}, ${durationMs.toFixed(1)}ms): ${sql}`);
  }
});

// Clear listener when no longer needed:
DB.current().onQuery(undefined);
```
:::

## Testing Databases

Both stacks ship Laravel-style transactional isolation (`DatabaseTransactions`, `RefreshDatabase`) and expressive database assertions (`DatabaseAssertions`).

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.testing.DatabaseTransactions;
import dev.tarva.database.testing.RefreshDatabase;
import static dev.tarva.database.testing.DatabaseAssertions.*;

private static final RefreshDatabase REFRESH = RefreshDatabase.of(AppMigrations.all());

@Test
void creates_user_and_rolls_back() throws Exception {
    // Runs migrations fresh once per Database instance, then wraps the test in a
    // transaction that always rolls back on completion:
    REFRESH.run(db, () -> {
        DB.table("users").insert(Values.of("email", "ada@tarva.dev"));

        assertDatabaseHas("users", Values.of("email", "ada@tarva.dev"));
        assertDatabaseMissing("users", Values.of("email", "other@tarva.dev"));
        assertDatabaseCount("users", 1);
        assertDatabaseHasCount("users", Values.of("email", "ada@tarva.dev"), 1);
    });
}

// Or wrap a test against an already-migrated schema:
DatabaseTransactions.run(db, () -> {
    // Assert exact or maximum model query counts to prevent N+1 regressions:
    assertQueryCount(2, () -> Models.query(Post.class).with("author").get());
    assertMaxQueryCount(3, () -> loadDashboard());
});
```
```ts TypeScript
import {
  DatabaseAssertions,
  DatabaseTransactions,
  RefreshDatabase,
  assertDatabaseCount,
  assertDatabaseHas,
  assertDatabaseMissing,
  assertSoftDeleted,
} from "@tarvajs/testing";

const refresh = new RefreshDatabase({
  db,
  migrate: async () => {
    await migrator.migrate();
  },
});

await refresh.run(async () => {
  await DB.table("users").insert({ email: "ada@tarva.dev" });

  await assertDatabaseHas(db, "users", { email: "ada@tarva.dev" });
  await assertDatabaseMissing(db, "users", { email: "other@tarva.dev" });
  await assertDatabaseCount(db, "users", 1);

  // Or use the bound assertion facade:
  const assertDb = new DatabaseAssertions(db);
  await assertDb.has("users", { email: "ada@tarva.dev" });
});

// Standalone rollback wrapper without RefreshDatabase:
const tx = new DatabaseTransactions(db);
await tx.run(async () => {
  await DB.table("posts").insert({ title: "Temporary" });
});
```
:::
