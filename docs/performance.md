# Performance rules

Larajava aims to be the leanest Laravel: lowest memory, fewest thread hand-offs, least garbage.
These are the rules, the reasons, and the numbers that hold us to them. Thread roles are in
[threads-and-memory.md](threads-and-memory.md).

## 1. Count thread hand-offs, and keep the count at two

Every hand-off between threads risks a context switch and moves work to a cold cache. A request
makes exactly two: event loop → its virtual thread, and virtual thread → event loop for the
write. Nothing in between may add one unless it buys more than it costs.

- The virtual thread is started directly (`Thread.startVirtualThread`), not through an executor.
- It does not wait for the write; it ends as soon as it hands the response back.
- A request with no body starts its thread immediately, without waiting for an end-of-body event.
- One object (`RequestTask`) is both the thread's task and the event loop's write task.

**`Tasks.compute` is a hand-off pair.** Use it only when the computation is long enough to pay
for two hops and for holding a carrier thread hostage otherwise: roughly a millisecond or more.
Short CPU work runs inline on the request's thread.

**The remaining cost** is that the event loop and the virtual-thread scheduler are different
platform threads. Running virtual threads on the event loop itself removes both hops. The JDK's
custom-scheduler support (`jdk.virtualThreadScheduler.implClass`) is still an experimental
prototype in the Loom repository, and Micronaut's "loom carrier" does it today only through
internal JDK APIs. `VertxHttpServer.dispatch` is the single place that starts request threads, so
it is the seam to switch when a supported API ships. Until then: stock scheduler, no internals.

## 2. Reactive inside, blocking outside

Handlers and services are plain blocking code on virtual threads. Where a non-blocking client
does better, the framework uses it internally and parks the caller's virtual thread on the
result; the caller never sees a future.

- **One event loop group for all I/O.** A client that brings its own selector threads (the JDK
  `HttpClient`, Lettuce, some drivers) adds platform threads and buffers. Prefer clients that
  run on the Vert.x event loop already in the process.
- **Vert.x futures directly, no Mutiny or Reactor.** A reactive wrapper is a second object per
  operation and a deeper stack to debug, and its API would never be shown to users anyway.
- **Chosen by measurement.** Both backends sit behind the same blocking `SqlExecutor` seam:
  JDBC with HikariCP on virtual threads (`Database::boot`), and the non-blocking Vert.x 5 SQL
  client with prepared-statement caching and PostgreSQL pipelining (`VertxDatabase::boot` in
  `larajava-database-vertx`). See the PostgreSQL 18 benchmark below.

## 3. Generate code ahead of time; never weave at run time

Where ergonomics or speed need more than plain Java, the answer is an annotation processor that
writes ordinary source files during `javac`: model metadata, validators, route references.

- Generated code is readable source in `build/generated`, with real line numbers. A debugger
  steps through it and a stack trace points into it.
- No runtime proxies, no bytecode rewriting, no classpath scanning, no reflection on hot paths.
- Used only where essential. If a lambda or an interface does the job, that is the answer.

## 4. Allocation rules for the request path

- Build once at boot: route tables, middleware chains, error boundaries, literal-route matches.
- No collections per request where an array will do: headers are one flat array, route
  parameters are one array of values sharing the route's names.
- Do not copy bytes: the request body is one exactly sized array, the response body is wrapped
  for the socket rather than copied, header names are kept as sent.
- Do not split strings to inspect them: paths are matched in place.
- One scoped binding per request, not one per layer.
- Virtual threads are unnamed: a name is a string per thread.
- Check before assuming a library is thread-per-request friendly. Jackson 3's buffer recycling
  was measured on fresh virtual threads and holds up; a pool keyed on `ThreadLocal` would not.

## Measured

Bytes allocated per request inside `Application.handle` (scope, one global middleware, routing,
handler, request id). Java 27's compact object headers (8 bytes instead of 12) lowered every row
from the earlier JDK 21 numbers.

| Request | First version (JDK 21) | JDK 21 | Java 27 |
|---|---|---|---|
| Literal route, prebuilt response | 511 B | 211 B | 177 B |
| Literal route, `Response.text` | 544 B | 320 B | 272 B |
| Route with two parameters | 1,275 B | 555 B | 457 B |
| `Response.json` of a two-entry map | 1,176 B | 880 B | 808 B |
| 404 rendered as HTML | 1,762 B | 1,376 B | 1,256 B |

`AllocationBudgetTest` fails the build if the first or third row passes about twice its current
figure.

### Database

Bytes allocated per query on SQLite (Java 27, one warm thread), beside plain JDBC preparing a
statement per call. With the per-connection prepared-statement cache (`StatementCache`, default
256 statements via `DB_STATEMENT_CACHE_SIZE`), Larajava allocates **less** than uncached plain
JDBC on raw queries, `Models.find`, `DB.exec`, and `Models.save`.

| Query | Plain JDBC (uncached) | First version (JDK 21) | Before stmt cache (Java 27) | Now (Java 27 + stmt cache) |
|---|---|---|---|---|
| One row by id, raw SQL into a record (`DB.selectOne`) | 1,610 B | 2,584 B | 1,824 B | 930 B |
| One row by id through the builder (`table().whereEq().first()`) | 1,610 B | 3,472 B | 2,728 B | 1,888 B |
| Ten rows through the builder (`get`) | 3,272 B | 5,568 B | 4,976 B | 4,112 B |
| One model by id (`Models.find`) | 1,610 B | 5,808 B | 1,952 B | 1,008 B |
| Ten models (`Models.query().whereEq().get()`) | 3,272 B | 7,480 B | 4,184 B | 3,408 B |
| `table().count()` | — | — | 960 B | 600 B |
| Update by id (`DB.exec`) | 680 B | — | 784 B | 496 B |
| Update by id through the builder | 680 B | 1,912 B | 1,240 B | 944 B |
| `Models.save` | 680 B | 2,648 B | 872 B | 544 B |

What made the difference:

- **Per-connection prepared-statement cache (`StatementCache`):** SQLite's JDBC driver has no
  built-in cache; Larajava keeps an LRU cache per physical connection with zero-allocation
  borrow/release slots, automatic invalidation on DDL/schema changes, and safe fallback on
  re-entrant execution within a transaction. PostgreSQL (`preparedStatementCacheQueries`) and
  MySQL/MariaDB (`cachePrepStmts`, `prepStmtCacheSize`, `prepStmtCacheSqlLimit`) enable their
  native driver caches via `DB_STATEMENT_CACHE_SIZE`.
- Model statements (`find`, `save`, `delete`, the select list) are built once per model class
  and dialect, then reused.
- Generated row mappers read columns by index with no boxing, and bind to a result without
  asking the driver for column names when the statement starts with the model's own columns.
- The builder writes quoted identifiers straight into one buffer and creates each part of a
  query only when it is used.
- Column labels and types are read from the driver lazily; on SQLite each label costs a native
  call and 136 B.

What is left: HikariCP's connection proxy, the driver's own boxing, and for `select *` through
the builder the column labels the driver must be asked for (544 B), which is why that row stays
highest. Selecting named columns, or using a model, avoids it.

`QueryAllocationBudgetTest` compares each Larajava call against reused-statement plain JDBC and
fails the build if the framework's overhead regresses.

### PostgreSQL 18: JDBC (HikariCP + pgjdbc) vs Vert.x 5 PG Client

Measured on live Docker `postgres:18-alpine` (Java 27, Apple Silicon, pool size 10, statement cache
256, Vert.x PG 1 event loop + pipelining limit 256) via
`mise exec -- ./gradlew :larajava-database-vertx:test -Dlarajava.benchmark=true`:

| Workload | JDBC (HikariCP + pgjdbc) | Vert.x 5 PG Client | Comparison |
|---|---:|---:|---|
| 1T `Models.find(PgUser)` | 8,510 ops/s (p50 107 µs, p99 233 µs, 2,220 B/op) | 6,294 ops/s (p50 149 µs, p99 312 µs, 1,768 B/op caller) | JDBC +35% single-thread (no VT↔event-loop hop) |
| 1T `Models.query(100 rows)` | 5,665 ops/s (p50 151 µs, p99 541 µs, 67,145 B/op) | 4,162 ops/s (p50 225 µs, p99 644 µs, 15,899 B/op caller) | JDBC +36% single-thread |
| 64 VT `Models.find(PgUser)` | 32,132 ops/s (p50 303 µs, p95 10.6 ms, **p99 23.7 ms**) | **35,031 ops/s** (p50 1.77 ms, p95 **2.49 ms**, **p99 2.94 ms**) | **Vert.x +9% ops/s, 8.1× lower p99** |
| 64 VT `Models + with(articles)` | 14,724 ops/s (p50 1.91 ms, p95 15.0 ms, **p99 23.0 ms**) | **19,445 ops/s** (p50 3.24 ms, p95 **3.95 ms**, **p99 4.44 ms**) | **Vert.x +32% ops/s, 5.2× lower p99** |
| 16 VT `tx(update)` | 11,212 ops/s (p50 783 µs, p95 4.55 ms, **p99 10.9 ms**) | **11,294 ops/s** (p50 1.39 ms, p95 **1.87 ms**, **p99 2.12 ms**) | **Same ops/s, 5.1× lower p99** |

Takeaways:

- **Single-threaded / uncontended:** JDBC wins by ~35% (~40 µs lower p50) because pgjdbc writes
  straight to the socket on the caller thread without hopping to a Netty event loop and back.
- **Concurrent virtual-thread load exceeding pool size (typical web traffic):** Vert.x 5 PG
  delivers up to **+32% higher throughput** on multi-query eager loads and **5×–8× lower p99 tail
  latency** because pipelining + single-event-loop FIFO multiplexing avoids HikariCP pool-wait
  starvation spikes.
- Both share the exact same blocking `DB` / `Query` / `Models` API, so apps can keep JDBC for
  SQLite/low-concurrency workloads or switch to `VertxDatabase::boot` in one line for
  high-concurrency PostgreSQL/MySQL services.

## Still to measure

End-to-end numbers against Laravel Go, Rust and PHP on the same demo app: requests per second,
resident memory idle and under load, start-up time, build time and package size. These need
Java 27 and the other three runtimes on one machine.
