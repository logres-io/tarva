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
  client with prepared-statement caching (`VertxDatabase::boot` in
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

## 5. Start the JVM with native access

**Every Larajava JVM is started with `--enable-native-access=ALL-UNNAMED`.** Leaving it out
does not fail and prints nothing useful, and it can cost two thirds of an app's throughput.

On Java 25 and later Netty 4.2 no longer uses `sun.misc.Unsafe` to manage direct buffers. It
has two other ways to free one:

| | How Netty frees a direct buffer | Cost |
|---|---|---|
| With native access | Calls `free` through the foreign-function API | A function call |
| Without it | Closes a shared `Arena` | The JVM stops **every thread** at a handshake, for each buffer freed |

Small buffers are recycled and never freed, so plain routes and single-row queries hide the
problem. A buffer too large to recycle is freed after use: a database result of a few
kilobytes, a larger response, an upload. Then every such operation pauses the whole process
for a moment, and no thread is busy while it happens, so it looks like an idle server that
is slow.

Measured on four pinned CPUs, `GET /api/posts?page=N` (15 rows a page), Vert.x SQL backend,
64 connections, one 10-second run each:

| JVM start | Requests/s | p99 | App CPU | PostgreSQL CPU |
|---|---:|---:|---:|---:|
| No flag | 6,800 | 19.7 ms | 1.4 cores | 1.4 cores |
| `--enable-native-access=ALL-UNNAMED` | 19,100 | 7.5 ms | 2.4 cores | 3.6 cores |
| No flag, Netty's pooled allocator (`-Dio.netty.allocator.type=pooled`), which keeps large buffers instead of freeing them | 20,200 | 7.3 ms | 2.4 cores | 3.7 cores |

How it was found: with the app at 1.4 of its 4 cores and PostgreSQL at 1.4 of 5, nothing was
short of CPU, all 16 connections were in use, and each statement held its connection three
times as long as on JDBC. Three thread dumps under load each showed the SQL client's event
loop in `Arena.close()` (`ScopedMemoryAccess.closeScope0`).

Where the flag is set: `lj` (`runner.go`), the `applicationDefaultJvmArgs` of a scaffolded
app and of `examples/hello` (so `gradlew run` and the scripts `lj build` produces have it),
the test JVMs, and every JVM manifest in `bench/`. A JVM started some other way gets a
warning from Larajava when the HTTP server or the Vert.x SQL backend starts. A GraalVM native
image cannot link to `free` this way at all; see the native-image results below.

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
  latency**. The reason given when this was first measured was pipelining; that was wrong.
  The pool leases one connection per statement and never pipelines across statements
  (pipelining limits of 1, 16 and 256 measure the same). What the Vert.x pool does differently
  is hand a freed connection to the next waiter in order on the event loop, where HikariCP's
  waiters race for it.
- Both share the exact same blocking `DB` / `Query` / `Models` API, so apps can keep JDBC for
  SQLite/low-concurrency workloads or switch to `VertxDatabase::boot` in one line for
  high-concurrency PostgreSQL/MySQL services.

## Against Laravel Go, Rust and PHP

The same six-route posts API built on all four frameworks, one PostgreSQL 18 server, one
harness, one machine (Apple M4 Pro, 14 cores, 48 GB). Each route gets a 5-second run from a
cold start, a 20-second warm-up, then a measured `wrk -t4 -c64 -d15s`; figures are medians of
three rounds, and no run had an error. The contract is
[design/benchmarks.md](design/benchmarks.md), every round is in
[bench/results/results.json](../bench/results/results.json), and the full tables are in
[bench/results/results.md](../bench/results/results.md). Measured 12 December 2026 against
`go.laravel.com` 0.3.0, `laravel-rust` 0.3.0 and Laravel 13.46 on Octane 2.27 with Swoole.

Larajava appears four times: on JDBC and on the Vert.x SQL client with the JVM settings below
("lean"), on JDBC with no JVM flags at all, and on JDBC compiled to a native binary by GraalVM.

| | Larajava JDBC | Larajava Vert.x SQL | Larajava, no JVM flags | Larajava native image | Laravel Go | Laravel Rust | Laravel PHP (Octane) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `GET /api/text`, requests/s | 110,577 | **133,297** | 127,019 | 88,666 | 108,723 | 131,045 | 18,067 |
| CPU cores used for it | **1.5** | **1.5** | **1.5** | **1.5** | 6.0 | 2.8 | — |
| `GET /api/posts/{post}`, requests/s | 40,827 | **45,536** | 41,216 | 37,267 | 36,752 | 44,509 | 6,570 |
| p99 | 3.56 ms | 2.15 ms | 3.41 ms | 5.55 ms | 6.85 ms | **2.01 ms** | 83.43 ms |
| `GET /api/posts?page=N`, requests/s | 9,800 | 8,233 | 9,949 | 8,319 | 9,052 | **11,080** | 1,891 |
| p99 | 19.72 ms | 16.96 ms | 19.97 ms | 25.43 ms | 15.37 ms | **8.00 ms** | 77.53 ms |
| `POST /api/posts/{post}/comments`, requests/s | **4,868** | 4,113 | 3,925 | 4,134 | 4,032 | 4,192 | 2,085 |
| p99 | **96.53 ms** | 98.16 ms | 153.25 ms | 117.30 ms | 120.03 ms | 135.67 ms | 119.17 ms |
| Memory idle | 64 MB | 63 MB | 125 MB | **9 MB** | 10 MB | 10 MB | 857 MB |
| Memory, peak under load | 143 MB | 129 MB | 212 MB | **29 MB** | 34 MB | 41 MB | 983 MB |
| Threads idle / peak | 24 / 39 | 26 / 38 | 39 / 58 | 8 / 25 | 9 / 26 | 16 / 16 | 51 / 51 (33 processes) |
| Start-up to first response | 165 ms | 153 ms | 440 ms | 28 ms | 29 ms | **26 ms** | 550 ms |
| …on the first launch after the other apps ran | 269 ms | 260 ms | 518 ms | 196 ms | 90 ms | **81 ms** | 1,133 ms |
| Full build from source | 33.6 s | 32.2 s | 4.7 s | 65.9 s | 9.8 s | 57.2 s | **2.8 s** |
| Package | 68 MB + runtime | 67 MB + runtime | 15 MB + runtime | 66 MB | 49 MB | 48 MB | 29 MB + runtime |

Memory is the physical footprint (macOS `phys_footprint`): the dirty and compressed pages the
process is charged for. Resident size is in the full tables; it was not used as the headline
because the machine was swapping (see the limits below), and resident size falls when the
system compresses a process's memory.

### Throughput, cold and warm

- **Warm: level with Rust, ahead of Go, several times PHP.** Reading one post, Larajava on the
  Vert.x SQL client is 2% ahead of Laravel Rust and 24% ahead of Laravel Go; on JDBC it is 8%
  behind Rust and 11% ahead of Go. On the paginated read it is 12% behind Rust and 8% ahead of
  Go (JDBC). On the write it is ahead of both (JDBC), though the write is the noisiest route:
  the same configuration gave 5,613 requests/s in an earlier run. Against Laravel PHP on Octane
  it is five to seven times faster on reads and about 2.3 times on the write.
- **Differences under about 10% are noise here.** `GET /api/text` on JDBC and on Vert.x SQL
  runs identical code and measured 110,577 and 133,297; an earlier run gave 121,558 and 128,848.
- **Cold: the JVM is at full speed within three seconds.** The first five seconds after
  start-up measure between 84% and 114% of the warm figure on every read route for every JVM
  variant, which is inside the noise. (The write route's first five seconds are 20–35% lower
  for Go and Rust as well as Larajava, so that is the database, not the runtime.) In
  one-second windows from a cold start (one run each):

  | Requests/s in second… | 1 | 2 | 3 | 4 | 5 | 6–12 (mean) |
  |---|---:|---:|---:|---:|---:|---:|
  | `GET /api/text`, lean JVM with AOT cache | 84,931 | 108,703 | 115,048 | 105,053 | 98,872 | 122,912 |
  | `GET /api/text`, same without the AOT cache | 64,501 | 105,402 | 133,507 | 134,950 | 119,782 | 125,982 |
  | `GET /api/text`, no JVM flags | 94,000 | 111,391 | 114,783 | 114,438 | 135,436 | 116,074 |
  | `GET /api/text`, native image | 87,517 | 85,662 | 90,248 | 97,222 | 95,681 | 93,631 |
  | `GET /api/posts/{post}`, lean JVM with AOT cache | 27,742 | 36,087 | 35,789 | 39,215 | 40,691 | 38,728 |
  | `GET /api/posts/{post}`, same without the AOT cache | 25,459 | 35,171 | 40,931 | 41,763 | 38,678 | 41,468 |
  | `GET /api/posts/{post}`, no JVM flags | 25,269 | 40,348 | 40,722 | 39,441 | 41,718 | 41,157 |
  | `GET /api/posts/{post}`, native image | 29,972 | 36,541 | 35,946 | 36,593 | 38,932 | 39,648 |

  The JVM's first second runs at 50–80% of its warm rate and its second at 85–100%. The native image
  has no compiler to wait for and still starts the database route at 76% of its own warm rate,
  so part of that first second is the connection pool filling and PostgreSQL preparing
  statements, not the JIT. The AOT cache helps the first second (85,000 against 64,500 on the
  plain route) and nothing after it.
- **The native image is slower once warm**: about 80% of the same app's rate on the JVM on
  the routes without a database and 85–91% on the database reads; the write is within the
  noise. It was built without profile-guided optimisation.

### CPU, context switches and system calls

Counted by the kernel for the server process over the measured run, divided by the requests
served (macOS `proc_pidinfo`; PHP is left out because its 33 processes come and go).

| Per request | Larajava JDBC | Larajava Vert.x SQL | Larajava native image | Laravel Go | Laravel Rust |
|---|---:|---:|---:|---:|---:|
| Context switches, `GET /api/text` | 0.8 | 0.8 | 1.2 | 2.2 | **0.7** |
| Context switches, `GET /api/posts/{post}` | 4.5 | 2.3 | 4.9 | 4.9 | **1.8** |
| Context switches, `GET /api/posts?page=N` | 16.3 | 9.7 | 18.0 | 19.2 | **5.4** |
| Context switches, `POST …/comments` | 19.0 | 13.5 | 21.1 | 29.1 | **10.9** |
| System calls, `GET /api/text` | 3.9 | 3.8 | 4.8 | 7.0 | **3.7** |
| System calls, `GET /api/posts/{post}` | 15.6 | 11.1 | 16.3 | 14.1 | **7.9** |
| System calls, `GET /api/posts?page=N` | 50.8 | 38.7 | 54.5 | 42.7 | **20.7** |
| System calls, `POST …/comments` | 61.2 | 55.6 | 67.0 | 61.2 | **32.5** |

- **Without a database Larajava switches less than once per request**, level with Rust and a
  third of Go. Two hand-offs per request (rule 1) would be two switches if each woke a
  sleeping thread; under load they do not, because the event loop is already awake when the
  next request arrives.
- **Larajava uses few cores because it has one event loop, and on the plain routes that loop
  is the limit.** Per-thread CPU under load (`jcmd Thread.print`, five seconds): on
  `GET /api/text` the event loop thread uses 1.05 cores, which is all of one, and fourteen
  carrier threads share another 0.5. So about 120,000 requests per second is what one event
  loop does here, not what the machine does; Rust reaches the same rate on 2.8 cores and Go
  on 6.0 because they spread it. More throughput on plain routes needs a second event loop,
  which Larajava has had since this run (`HTTP_EVENT_LOOPS`, measured in the next section). On `GET /api/posts/{post}` the event loop uses
  0.7 of a core and the carriers 2.5 between them, each one busy 18% of the time.
- **That 18% is where JDBC's context switches come from.** The JVM starts one carrier thread
  per core, fourteen here. A virtual thread that parks on database I/O is resumed on whichever
  carrier is free, and with fourteen mostly idle carriers that one is usually asleep and has
  to be woken. With fewer carriers each stays busy and takes the next virtual thread without
  the kernel being involved. One round each, same app, `GET /api/posts/{post}`:

  | Carrier threads | Requests/s | Context switches / request | CPU cores |
  |---|---:|---:|---:|
  | 14 (the default on this machine) | 40,056 | 4.6 | 3.6 |
  | 4 (`-Djdk.virtualThreadScheduler.parallelism=4`) | 45,927 | 3.2 | 3.1 |
  | 4 (`-XX:ActiveProcessorCount=4`) | 44,495 | 3.2 | 3.0 |
  | 4, with virtual-thread pollers (`-Djdk.pollerMode=2`) | 43,733 | 2.9 | 2.9 |
  | 2 | 45,961 | 2.4 | 2.9 |

  With four carriers JDBC serves one post as fast as the Vert.x SQL client and Laravel Rust do
  (about 45,000), on less CPU than with fourteen. The paginated read goes from 16.0 switches
  per request to 11.1 and from 9,580 to 10,521 requests/s. A machine with four cores gets
  this by itself; the numbers in the tables above are what a 14-core machine does to an app
  that needs three.
- **Each JDBC statement costs four to five context switches and twelve to sixteen system
  calls** with fourteen carriers (the database routes less the plain route, divided by the
  statements issued). A virtual thread that waits for the database parks, the JDK's poller
  thread wakes it, and a carrier thread picks it up; it also parks waiting for one of the 16
  pooled connections, since 64 requests are in flight. The Vert.x SQL client does its I/O on the event loop and
  roughly halves the switches (2.3 against 4.5 for one query, 9.7 against 16.3 for three).
  That is rule 2 measured: reactive inside pays where a request waits several times.
- **Laravel Rust does a database request in about half the system calls and switches of
  anything else.** Why has not been looked into; it is the clearest target the benchmark
  shows for the Vert.x SQL backend.
- **Laravel Go switches the most on writes** (29 per request) and uses the most CPU on plain
  routes.

### Memory

- **Lean settings halve the idle memory and cut the peak by a third**: 64 MB idle and 143 MB
  peak against 125 MB and 212 MB with no JVM flags, at the same throughput. With the settings
  the earlier run used (Serial GC, 256 MB heap cap, nothing else) the same app measured about
  82 MB idle and 200–220 MB peak.
- **On a JVM it is still several times Go and Rust**: six times idle (64 MB against 10 MB)
  and three to four times at peak (129–143 MB against 34 and 41 MB). It is a seventh of PHP
  under Octane at peak.
- **The native image uses less than both**: 9 MB idle and 29 MB at peak. So the memory is the
  JVM's, not the framework's: the same code and the same libraries fit in less than Laravel
  Go once there is no JIT compiler, no class metadata and no interpreter.
- **Where the JVM's memory goes.** Not the heap: limits of 32, 48, 64, 96 and 256 MB peak
  within about 15 MB of each other. Native memory tracking shows the JIT compiler's arenas
  reaching 45 MB while the app warms up (60 MB of `malloc` at the peak) and then being freed;
  `vmmap` shows the macOS allocator still holding about 97 MB afterwards, 79% of it free
  space it has not returned. The JVM starts four compiler threads here because the machine
  has 14 cores, and each has its own arena.
- **What the lean settings are**, and what each buys:

  | Setting | Effect |
  |---|---|
  | `-XX:CICompilerCount=2` | About 50 MB off the peak. Two is what the JVM picks on a two-core server; no throughput lost once warm. |
  | `MallocSpaceEfficient=1` (macOS environment variable) | About 35 MB more off the peak: the allocator returns freed memory. No throughput lost. |
  | AOT cache (`-XX:AOTCacheOutput=` in a training run, then `-XX:AOTCache=`) | Start-up from 440 ms to 165 ms; idle from 82 MB to about 65 MB (classes come mapped from the cache file instead of being parsed into memory). Adds 53 MB to the package and half a minute to the build. |
  | `-XX:+UseSerialGC -Xmx64m` | The heap cannot grow past what the app needs. Small effect on its own. |
  | `-XX:+UseCompactObjectHeaders` | Already the default on Java 27 (the JVM reports `true` with no flag given); passed anyway so that it cannot go off unnoticed. |

  `lj`, the scaffold and the example app now pass the compiler-thread and compact-header
  flags, and `lj` sets `MallocSpaceEfficient=1` on macOS.
- **What did not help**: `-Xms`, heap free ratios, Netty's unpooled allocator,
  `-XX:ActiveProcessorCount=4`, mapping the AOT cache without relocation. C1-only compilation
  (`-XX:TieredStopAtLevel=1`) lowers memory further but cuts the plain routes from about
  120,000 to 78,000 requests/s. A young generation of a few megabytes is harmful: request
  data is promoted and the old generation fills to its limit.

### Start-up, build and package

- **Start-up, launched repeatedly: 28 ms as a native image, 29 ms for Go, 26 ms for Rust;
  165 ms on the JVM with the AOT cache and 440 ms without.** (Medians of seven relaunches in
  each of two rounds.) The first launch after the other apps have run is slower for all of
  them (196 ms native, 80–90 ms Go and Rust, 269 ms JVM) because the program file has to be
  read back in; on a machine this short of memory that is most of a first launch, and it is
  what the benchmark's earlier start-up column showed. The harness now reports both.
- **What the JVM did in those 440 ms** (no AOT cache, one cold run, milliseconds; measured
  when the app still logged through Logback, which `larajava-logging` has since replaced):

  | Phase | Time |
  |---|---:|
  | JVM to `main` | 35 |
  | Logback reading `logback.xml` | 80–90 |
  | Building the Jackson mapper | 55–70 |
  | Config, services, routes, the connection pool (`App.create`) | 35–50 |
  | picocli building its command model from annotations | 33 (41 before it was limited to the command being run) |
  | Vert.x and Netty until the port is open | 100–140 |
  | First request that touches the database | 180–210 |

  Nearly all of it is class loading and first-time initialisation, which is what the AOT
  cache and the native image remove; the same work takes the native image under 30 ms.
- **What is done at compile time and what at start.** `@Model`, `@Input` and their relatives
  are processed at compile time by `larajava-processor`, which writes plain source; nothing
  reads them when the app runs. Three things still look at classes at run time: picocli reads
  `@Command` and `@Option` by reflection whenever a command runs (33 ms cold on the JVM, most
  of it loading picocli itself); `Models` and the input binder find the generated
  `<Model>_.META` field by name the first time a type is used; and Jackson inspects a record
  the first time it writes one. Logback, in use when this was measured, cost more parsing
  its XML file than any of them; it has since been replaced.
- **Build.** The AOT cache costs a training run: about 33 s against 4.7 s. The native image
  takes 66 s, close to Laravel Rust's 57 s.
- **Package.** 15 MB of jars, plus 53 MB of AOT cache when one is built. A `jlink` runtime
  with just the modules the app needs is another 54 MB (measured earlier; the app boots and
  serves on it). The native image is one 66 MB file with nothing else needed, against 49 MB
  for Go and 48 MB for Rust.

### Limits

- The load generator, the apps and the database share one Mac, and PostgreSQL runs in Docker's
  VM. The figures compare the frameworks with each other here; they are not capacity figures.
- **The Mac was short of memory throughout**: 67.8 GB of its 68.6 GB of swap was in use when
  the run began. That adds noise to every figure and is why memory is reported as physical
  footprint. A rerun with other programs closed would be cleaner.
- For the paginated route Larajava and Laravel PHP issue three statements; Laravel Go and
  Laravel Rust issue four (they count comments in a separate query).
- The native image was compiled from the same source at Java 25 class-file level, because
  Oracle GraalVM 25 is the newest release and cannot read Java 27 class files. It used the
  default optimisation level and no profile-guided optimisation.
- `MallocSpaceEfficient` is a macOS setting. On Linux the allocator is glibc's, measured in
  the next section.
- PHP ran with Octane's defaults, which on 14 cores means 33 processes; fewer task workers
  would lower its memory.
- **Four times the connections change nothing.** One round at `wrk -t8 -c256` (not in the
  results file) gave the same throughput as `-t4 -c64` for every app: plain routes 111,000
  for Larajava, 114,000 for Go, 126,000 for Rust; one post 40,000–44,000, 39,000 and 45,000.
  For Larajava the limit on plain routes is its one event loop (above). Go and Rust stop at
  about the same rate with cores to spare, so for them it is the load generator or loopback.
  Peak memory with 256 connections: Larajava 141 MB (unchanged), native image 37 MB, Go
  51 MB, Rust 69 MB.
- **Nothing is pinned to cores.** macOS has no way to do it. Every runtime sized itself for
  14 cores, and the load generator and PostgreSQL had the rest. A run with each app held to
  four fixed cores needs Linux (a cpuset); that run is the next section.

## On four fixed CPUs (Linux)

The same apps, harness and load (`wrk -t4 -c64`, 5 s cold, 20 s warm-up, 15 s measured), but
each app in a Linux container held to four CPUs, with the load generator on four others and
PostgreSQL on five more (cpusets in one 14-CPU Linux VM on the same Mac). This is what each
framework does with a small server's CPU, which the Mac run above cannot show. Every app has a
pool of 16 database connections. Figures are medians of three rounds; no run had an error.
Measured 12 December 2026; every round is in
[bench/results/linux-4cpu/results.json](../bench/results/linux-4cpu/results.json) and the full
tables in [results.md](../bench/results/linux-4cpu/results.md).

Larajava appears five times: the four of the Mac run, and the native image built a second
time with profile-guided optimisation and `-march=native`.

| | Larajava JDBC | Larajava Vert.x SQL | Larajava, no JVM flags | Native image | Native image, profile-guided | Laravel Go | Laravel Rust | Laravel PHP (Octane) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `GET /api/text`, requests/s | 333,444 | 356,370 | **483,816** | 259,200 | 341,419 | 106,810 | 392,196 | 8,696 |
| p99 | 3.58 ms | 3.60 ms | 570 µs | 1.59 ms | 1.92 ms | 15.29 ms | **446 µs** | 155.92 ms |
| CPU cores used (of 4) | 2.2 | 2.3 | 2.6 | 2.6 | 2.6 | 1.7 | 3.2 | 4.0 |
| `GET /api/posts/{post}`, requests/s | 111,785 | 89,827 | **154,580** | 116,360 | 133,060 | 65,769 | 96,879 | 5,307 |
| p99 | 4.00 ms | 3.71 ms | **1.24 ms** | 2.37 ms | 2.07 ms | 6.86 ms | 1.31 ms | 129.09 ms |
| Context switches / request | 1.3 | 1.7 | 1.4 | 1.4 | 1.5 | **0.1** | **0.1** | — |
| `GET /api/posts?page=N`, requests/s | 23,200 | 18,629 | **26,500** | 18,992 | 20,673 | 10,079 | 22,731 | 1,622 |
| p99 | 11.76 ms | 7.45 ms | 9.64 ms | 13.66 ms | 12.67 ms | 16.41 ms | **4.80 ms** | 109.72 ms |
| CPU cores used | 3.1 | 2.4 | 3.2 | 3.0 | 2.9 | 1.8 | 3.1 | 3.9 |
| Context switches / request | 10.6 | 4.6 | 10.2 | 9.6 | 9.8 | 0.8 | **0.4** | — |
| `POST /api/posts/{post}/comments`, requests/s | 5,319 | **6,366** | 4,328 | 4,533 | 5,399 | 5,112 | 5,300 | 2,131 |
| Memory idle | 60 MB | 60 MB | 136 MB | 7 MB | 7 MB | **3 MB** | 16 MB | 405 MB |
| Memory, peak under load | 168 MB | 111 MB | 533 MB | 30 MB | **29 MB** | **29 MB** | 30 MB | 514 MB |
| Threads idle | 23 | 25 | 30 | 9 | 9 | 7 | **6** | 39 (23 processes) |
| Start-up to first response | 176 ms | 179 ms | 439 ms | 41 ms | **40 ms** | **40 ms** | **40 ms** | 385 ms |
| Full build from source | 34.2 s | 30.2 s | **2.9 s** | 74.0 s | 160.0 s | 8.7 s | 51.4 s | 3.9 s |
| Package | 65 MB + runtime | 64 MB + runtime | 14 MB + runtime | 67 MB | 48 MB | **47 MB** | 55 MB | source + runtime |

Memory is the Linux counterpart of the Mac figure: the anonymous, shared-memory and swapped
pages the process tree is charged for (`Pss_Anon + Pss_Shmem + SwapPss` from `smaps_rollup`).
Start-up includes starting the container, which is most of the 40 ms.

- **On the JVM, Larajava is level with Laravel Rust and 1.7 to 3 times Laravel Go.**
  With the lean settings on JDBC: 15% behind Rust on the plain routes, 15% ahead reading one
  post, level on the paginated read. Rust has the better tail on every read (p99 of 0.4, 1.3
  and 4.8 ms against 3.6, 4.0 and 11.8 ms).
- **With no JVM flags it is the fastest of the eight on every read**, 23% ahead of Rust on
  the plain routes and 60% reading one post, and uses the most memory after PHP: 136 MB idle
  and 533 MB at the peak.
- **The lean settings cost throughput here, which they did not on the Mac**: 31% on the plain
  routes, 28% reading one post and 12% on the paginated read, for under half the idle
  memory and a third of the peak.
  Which of the settings is responsible has not been separated; the allocator settings were
  measured on their own and cost nothing (below), so it is among Serial GC, the 64 MB heap,
  two compiler threads and the AOT cache.
- **Profile-guided optimisation closes most of the native image's gap**: 32% more on the plain
  routes (259,000 to 341,000), 14% reading one post and 9% on the paginated read, from a
  binary 19 MB smaller, with the same memory. It is then ahead of the lean JVM on the plain
  routes and the single read while using 7 MB idle and 29 MB at the peak, the same as Laravel
  Go and Rust. Against Rust it is 13% behind on the plain routes, 37% ahead reading one post
  and 9% behind on the paginated read. It takes 160 s to build, because it compiles twice and
  runs the routes in between.
- **JDBC is ahead of the Vert.x SQL client on four CPUs**, by 24% on both reads. The Vert.x
  SQL client does the paginated read in fewer than half the context switches (4.6 against
  10.6), on less CPU (2.4 cores against 3.1), with the better tail (p99 7.5 ms against
  11.8 ms) and a lower peak (111 MB against 168 MB).
- **Laravel Go and Rust barely switch at all**: 0.1 context switches per request reading one
  post and under one on the paginated read, where Larajava has 1.3–1.7 and 4.6–10.6. That is
  the clearest thing left to learn from them.
- **Laravel Go stops at 1.7 of its four cores on the plain routes**, with a p99 of 15 ms. It
  ran with Go's stock garbage-collector settings; `GOGC=400` doubled its rate in a one-round
  check and is not in these figures.
- **The JVM's peak moves between rounds**: Larajava on JDBC peaked at 168 MB in two rounds
  and 128 MB in the third at the same throughput. The other apps' peaks are within 3 MB.
- **The write route is noise at this pool size**: every app's p99 is between 100 and 310 ms
  and one app's rounds differ by a factor of two (Vert.x SQL: 9,313, 3,632 and 6,366), so
  it is PostgreSQL, not the frameworks.

### Event loops

A Vert.x HTTP server runs on one event loop however many the instance has; to use more, one
server per loop has to listen on the same port. Larajava does that (`HTTP_EVENT_LOOPS`),
and starts two on a machine with four or more cores and one below that. One round each on
four CPUs:

| Event loops | Lean JVM, `GET /api/text` | No JVM flags | Native image | Routes with a database |
|---|---:|---:|---:|---|
| 1 | about 180,000 | 290,000 | 125,000 | |
| 2 | about 300,000 | 470,000 | 225,000 | unchanged from one loop |
| 3 or 4 | no further gain | | | unchanged |

The second loop costs about 3 MB. A third takes CPU from the virtual threads' carriers, which
on four CPUs are doing the rest of the work.

### Buffers, native access and the native image

Rule 5 above in full, through the harness (one round, lean JVM; "pooled" is
`-Dio.netty.allocator.type=pooled` without native access):

| `GET /api/posts?page=N` | JDBC, requests/s | p99 | Peak memory | Vert.x SQL, requests/s | p99 | Peak memory |
|---|---:|---:|---:|---:|---:|---:|
| No flag | 21,470 | 12.39 ms | 131 MB | 7,072 | 18.34 ms | 115 MB |
| `--enable-native-access=ALL-UNNAMED` | 20,740 | 12.67 ms | 128 MB | 17,652 | 7.07 ms | 122 MB |
| Pooled allocator | 20,419 | 13.61 ms | 130 MB | 18,556 | 6.91 ms | 130 MB |

- JDBC is unaffected (its three figures are within the noise): pgjdbc reads results into
  the Java heap, and the HTTP buffers are small enough to be recycled.
- For the Vert.x SQL client either fix is worth a factor of 2.5. Native access is the default
  because it costs nothing; the pooled allocator peaked 8 MB higher.
- **A native image has no such flag**, and Netty there can only close the arena. So in a
  native image Larajava selects the pooled allocator itself (unless
  `io.netty.allocator.type` is set). One 10-second run each, native image:

  | Native image, `GET /api/posts?page=N` | Requests/s | p99 |
  |---|---:|---:|
  | JDBC | 12,452 | 21.25 ms |
  | JDBC, pooled allocator | 13,392 | 19.09 ms |
  | Vert.x SQL | 9,668 | 114.10 ms |
  | Vert.x SQL, pooled allocator | 11,731 | 13.75 ms |

What else was measured while looking for the cause, and ruled out:

| Suspect | Result |
|---|---|
| The pipelining limit (1, 16, 256) | No change. The pool leases one connection per statement and never pipelines across statements. |
| Vert.x's pooled client, which does pipeline | The whole load lands on one PostgreSQL backend (0.9 of a core); no gain. Not used. |
| Two or four event loops for the SQL client | No gain. |
| Parking the virtual thread directly instead of through a `CompletableFuture` | Same throughput, fewer objects. Kept. |

### Socket transports

`IO_TRANSPORT` chooses how Netty talks to the kernel, for the HTTP server and the Vert.x SQL
client: `nio` (the default, the JDK's own), or on Linux `epoll` or `io_uring`, which need
Netty's native library for the platform on the class path. A choice that cannot be used falls
back to `nio` with a warning. One round each, lean JVM with native access:

| Requests/s | NIO | epoll | io_uring |
|---|---:|---:|---:|
| JDBC, `GET /api/text` | 271,115 | 290,022 | 335,993 |
| JDBC, `GET /api/posts/{post}` | 101,048 | 99,393 | 111,439 |
| JDBC, `GET /api/posts?page=N` | 20,740 | 17,967 | 16,272 |
| Vert.x SQL, `GET /api/text` | 350,005 | 383,448 | 374,218 |
| Vert.x SQL, `GET /api/posts/{post}` | 95,067 | 96,783 | 112,576 |
| Vert.x SQL, `GET /api/posts?page=N` | 17,652 | 16,675 | 18,053 |

- **epoll is within the noise of NIO.**
- **io_uring is 10–18% ahead reading one post** on both backends, which a separate pair of
  runs repeated (121,500 against 108,500 on JDBC, 106,700 against 92,000 on Vert.x SQL). On
  the other routes it is not consistently ahead, and on the paginated read over JDBC it was
  behind in this round.
- io_uring needs Linux 5.10 or later with `io_uring_disabled` at 0, and Docker's default
  seccomp profile blocks it (`--security-opt seccomp=unconfined`). With that and one clear
  gain on one route, the default stays NIO.

### Memory on Linux

glibc's allocator is the Linux counterpart of the macOS finding above: it keeps a pool per
thread, up to eight times the core count, and rarely gives freed memory back. One round each
on the lean JVM, at the same throughput:

| Settings | Idle | Peak under load |
|---|---:|---:|
| The lean JVM flags alone | 95 MB | 174 MB |
| …with `MALLOC_ARENA_MAX=2` | 63 MB | 130 MB |
| …and `-XX:TrimNativeHeapInterval=1000` | 63 MB | 113 MB |
| …and `-XX:+UnlockDiagnosticVMOptions -XX:ArchiveRelocationMode=0` | 43 MB | about 95 MB |

`lj` sets the first two on Linux, as it sets `MallocSpaceEfficient=1` on macOS. The last maps
the AOT cache at a fixed address, so its pages stay shared with the file instead of being
copied to be relocated; it is a diagnostic flag and gives up address randomisation for the
cache, so it is not a default.

### Limits of the pinned run

- The four CPUs are virtual CPUs of a VM on the same Mac, which macOS schedules over its
  performance and efficiency cores as it likes. The figures compare the frameworks with each
  other on equal terms; they are not what four cores of a server do.
- The load generator has four CPUs too. The three fastest apps on the plain routes use
  2.6–3.2 of their four cores, so on those routes it may be the generator that sets the limit.
- The profile for the profile-guided native image was recorded on the routes it is then
  measured on, and `-march=native` ties the binary to this kind of CPU.
- An earlier attempt at this run was thrown away: a macOS daemon (`fseventsd`) had grown to
  68 GB and was using a core. Check `sysctl vm.swapusage` and the load average before a run.
- The paginated route is three statements for Larajava and PHP and four for Go and Rust, and
  the native images are compiled at Java 25 class-file level, as in the Mac run.

## Still to measure

- Which of the lean JVM settings costs up to 30% of the throughput on four Linux CPUs, and
  whether a larger heap or another collector gets it back without the memory.
- On PostgreSQL, eager loading with `where id = any($1)` instead of `in (?, ?, …)`: one
  prepared statement for every number of keys, on both backends.
- A connection pool made for virtual threads in place of HikariCP, and pgjdbc's
  `prepareThreshold` and `assumeMinServerVersion`.
- Why Laravel Go and Rust need a tenth of the context switches on database routes.
- The Vert.x SQL client on the HTTP server's own event loops instead of its own.
- What `lj build` should produce by default: an AOT cache, a `jlink` runtime, a native image,
  or a choice.
