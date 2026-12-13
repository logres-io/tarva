# Vert.x SQL Backend (`larajava-database-vertx`)

## Purpose

Provide a non-blocking, Netty/Vert.x 5 SQL client backend behind Larajava's `SqlExecutor` seam so
PostgreSQL, MySQL, and MariaDB applications can switch between JDBC/HikariCP and Vert.x SQL with a
one-line bootstrap change — keeping the exact same blocking `DB`, `Query`, `Schema`, `Migrator`,
and `Models` API on virtual threads, with zero reactive types exposed to user code.

## Module & Dependencies

- New module: `larajava-database-vertx` (keeps `larajava-database` free of Netty/Vert.x for
  SQLite/JDBC-only apps, mirroring `larajava-http-vertx`).
- Dependencies:
  - `api(project(":larajava-database"))`
  - `implementation(libs.vertx.pg.client)` (`io.vertx:vertx-pg-client:5.2.3`)
  - `implementation(libs.vertx.mysql.client)` (`io.vertx:vertx-mysql-client:5.2.3`)
- Public package: `io.belac.larajava.database.vertx` (`@NullMarked` `package-info.java`).

## Wiring

```java
// Default (JDBC + HikariCP):
Application.configure(env)
    .withServices(Database.KEY, Database::boot)

// Vert.x SQL client (PostgreSQL, MySQL, MariaDB):
Application.configure(env)
    .withServices(Database.KEY, VertxDatabase::boot)

// Direct programmatic use (e.g. benchmarks or tests):
try (Database db = VertxDatabase.open(DatabaseConfig.of(url), threads, clock)) {
  ...
}
```

SQLite is rejected with a clear `ConfigException` (Vert.x SQL clients speak wire protocols for
PostgreSQL, MySQL, and MariaDB; SQLite stays on `JdbcExecutor`).

## SPI Exposed by `larajava-database`

To avoid reflection or duplicate abstractions, `larajava-database` makes its existing internal
backend seam `public`:

- `SqlRunner`, `SqlExecutor`, `SqlSession`, `RowSink`
- `Row`: `protected Row()`, `protected abstract @Nullable Object raw(int index)`, `protected`
  primitive read hooks (`readLong`, `readLongOrNull`, `readDouble`, `readDoubleOrNull`,
  `readBool`, `readBoolOrNull`), and `public static Row detached(String[] names, @Nullable Object[] values)`.
- `Database.open(SqlExecutor executor, Dialect dialect, InstantSource clock)`
- `DatabaseFailure.classifySqlState(@Nullable String sqlState, int vendorCode, Dialect dialect)`
- `QueryLog.ran(String sql, long startedNanos, String connection)`

## Design Details

### Threading & Memory

- Owns a minimal `Vertx` instance configured identically to `VertxHttpServer`:
  `eventLoopPoolSize = 1`, `workerPoolSize = 1`, `internalBlockingPoolSize = 1`, file caching &
  classpath resolving disabled (or accepts an externally managed `Vertx` without closing it).
- All I/O executes on the single Netty event loop. The calling virtual thread parks
  (`LockSupport.park`) and the statement's `Future` unparks it when it completes; there is no
  `CompletableFuture` in between, and no carrier thread is pinned.
- `IO_TRANSPORT` (`nio`, `epoll`, `io_uring`) chooses the socket transport of the instance
  `VertxDatabase::boot` makes, as it does for the HTTP server. An unusable choice falls back
  to `nio` with a warning.
- **Prepared statement caching** (`setCachePreparedStatements(config.statementCacheSize() > 0)`,
  `setPreparedStatementCacheMaxSize(config.statementCacheSize())`) is on by default.
- **Pipelining does not decide throughput here.** `PgConnectOptions.setPipeliningLimit(256)`
  is set, but it only applies to statements sent on the same connection, which means inside a
  transaction. Outside one, the pool leases a connection per statement, so statements spread
  over as many PostgreSQL backends as the pool has connections; limits of 1, 16 and 256
  measured the same. Vert.x's pooled client (`PgBuilder.client()`) does pipeline across
  statements, and when tried it put the whole load on a single PostgreSQL backend for no
  gain in throughput, so it is not used.
- **Returning a transaction's connection does not block:** `close()` hands it back on the
  event loop and the virtual thread carries on.
- **Start the JVM with `--enable-native-access=ALL-UNNAMED`.** Without it Netty frees each
  result-set buffer by closing a shared memory arena, which stops every thread; a paginated
  read ran at a third of its speed ([performance.md](../performance.md), rule 5). A native
  image cannot use the flag, so there Larajava selects Netty's pooled allocator.
- **One reusable `VertxRow` wrapper** per query iterates the `RowSet`, avoiding per-row wrapper
  allocations and unwrapping Vert.x `Numeric` -> `BigDecimal` and `Buffer` -> `byte[]`.

### Placeholder Rewriting (`PlaceholderRewriter`)

- Larajava emits `?` placeholders across all dialects; PostgreSQL's Vert.x wire protocol requires
  `$1, $2, ...` positional placeholders (MySQL/MariaDB keep `?`).
- `PlaceholderRewriter` scans SQL in one pass, skipping `'...'`, `"..."`, `-- ...`, `/* ... */`,
  and PostgreSQL `$tag$...$tag$` dollar-quoted strings, and caches rewritten SQL strings in a
  bounded `ConcurrentHashMap` (up to 1,024 entries) so repeated queries allocate zero strings.

### Type Binding (`VertxTuples`)

Matches `Jdbc.bind` semantics:
- `null`, `String`, `Integer`, `Long`, `Short`, `Byte`, `Double`, `Float`, `BigDecimal`, `Boolean`,
  `LocalDate`, `LocalDateTime`, `LocalTime`, `UUID` bound natively.
- `BigInteger` -> `new BigDecimal(bi)`.
- `Instant` -> `LocalDateTime.ofInstant(t.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)`
  (matching Larajava's `timestamp` column grammar and `Jdbc.bind`).
- `byte[]` -> `Buffer.buffer(bytes)`.
- `Enum<?>` -> `e.name()`.

### Transactions & Savepoints (`VertxSqlSession`)

- `begin()` checks out a `SqlConnection` from `Pool` and calls `conn.begin()`.
- `savepoint(name)`, `rollbackToSavepoint(name)`, `releaseSavepoint(name)` run directly on the
  held `SqlConnection`.
- `commit()` / `rollback()` end the Vert.x `Transaction`; `close()` returns the connection to the
  pool (rolling back first if still open).

### Error Translation (`VertxExceptions`)

- `PgException` -> `DatabaseFailure.classifySqlState(pg.getSqlState(), 0, Dialect.POSTGRES)`
- `MySQLException` -> `DatabaseFailure.classifySqlState(my.getSqlState(), my.getErrorCode(), dialect)`
- Connection / closed-pool errors -> `DatabaseFailure.CONNECTION_FAILURE`
- Never logs or includes bound parameter values in exception messages.
