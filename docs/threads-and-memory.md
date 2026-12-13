# Threads and memory

Seroni is built to run small. These are the rules the code follows, and the ones new code
should follow too.

## Which thread does what

| Work | Thread | Where it comes from |
|---|---|---|
| Socket I/O, HTTP framing, gathering request bodies | Vert.x event loops (platform): two on a machine with four or more cores, one below that; `HTTP_EVENT_LOOPS` | `VertxHttpServer` |
| Each request, from routing to response | One virtual thread | started by `VertxHttpServer` |
| Waiting: database, HTTP calls, files, sleeps | The same virtual thread | nothing extra |
| Several waits side by side | One virtual thread each | `Tasks.all(…)` |
| Long CPU-bound computation | Platform pool, at most one thread per core | `Tasks.compute(…)` / `Threads.compute(…)` |
| Work after the response | One virtual thread | `Tasks.background(…)` |
| Timers and periodic work | One scheduler whose worker is virtual | `Threads.scheduler()` |

The only platform threads are the event loops and the CPU pool. One loop is the limit only for
small responses at a high rate: on four cores a second loop raised those routes by half or
more for about 3 MB, a third added nothing, and routes that query a database were the same
with one or two ([performance.md](performance.md)). CPU threads are created on demand
and stop after 30 seconds idle, so an app that never computes never has one.

## Fewest hand-offs

A request crosses threads twice: event loop → virtual thread, then virtual thread → event loop
for the write. The virtual thread does not wait for the write to finish; it ends as soon as it has
handed the response back.

`Tasks.compute` is the only deliberate hop onto a platform thread. Use it for work that computes
for a long time without blocking — password hashing, image resizing, compression of large
payloads. Anything that waits stays on its virtual thread.

## Libraries get their threads from `Threads`

A library that starts its own platform threads defeats the point. Pass it ours instead, or
do without the library: the database connection pool is Seroni's own
([design/database.md](design/database.md)), with no thread of its own and its housekeeping
on `threads.scheduler()`. A test checks that opening the pool and running a query starts no
platform thread.

The same goes for HTTP clients (`HttpClient.newBuilder().executor(threads.io())`), Redis
clients, and anything else that takes an executor or thread factory. Logging is synchronous
([design/logging.md](design/logging.md)): an asynchronous appender would start a platform
thread.

Vert.x's own worker pool and internal blocking pool are cut to one thread each, since nothing
here runs on them.

## Native access is not optional

Start the JVM with `--enable-native-access=ALL-UNNAMED`. On Java 25 and later, Netty without
it frees each direct buffer by closing a shared memory arena, and every close stops all of the
process's threads at a handshake. A route that returned a page of rows through the Vert.x SQL
backend ran at a third of its speed that way, with every thread idle
([performance.md](performance.md), rule 5). `seroni`, the generated launch scripts and the test
JVMs all pass the flag, and Seroni warns at start-up when it is missing.

## No per-thread state

Request context, services and the request id live in `ScopedValue`s (`Current`, `ServiceKey`),
never in `ThreadLocal`s. Nothing is left behind per thread, and a binding ends with its scope.
Tasks re-bind the caller's scope on their own threads, because scoped values only cross threads
by themselves inside `StructuredTaskScope`, which is still a preview API.

## Memory

- **Value-ready records.** Small immutable types (`Header`, `Response`, `RouteFound`,
  `ServerConfig`, …) are plain records today and become `value record`s once JEP 401 is final,
  which lets the JVM flatten them. Each carries `@ValueBased`, whose contract is: never use `==`, `synchronized`, weak
  references or identity hash maps on them. `ValueBasedContractTest` fails the build when a
  record lacks the annotation or a marked type has a non-final field, so the later switch is one
  keyword per type and breaks no code that keeps to the contract.
- **Compact object headers** (8-byte headers instead of 12) are the default on Java 27
  (`UseCompactObjectHeaders = true` in `java -XX:+PrintFlagsFinal`). `seroni`, the scaffold and the
  example app still pass `-XX:+UseCompactObjectHeaders`, so a JDK that changes the default
  cannot switch them off unnoticed, and the benchmark harness records what the running JVM
  reports.
- **Serial GC** in the example app and tests: the lowest overhead for heaps of a few hundred MB.
  Switch to G1 (the JDK default) or ZGC for large heaps.
- **A young generation of at least 32 MB** (`-XX:NewSize=32m`). Serial GC starts with 3 MB
  for new objects and grows it only when objects survive, and a server's requests leave
  nothing behind: without the floor the benchmark app collected 290 times a second and
  spent 18% of its time stopping threads for it. With it the plain route is 20% faster and
  the tail a third shorter, for about 5 MB more idle ([performance.md](performance.md),
  "The young generation").
- **Two JIT compiler threads** (`-XX:CICompilerCount=2`). The JVM sizes itself from the machine
  it is on, not from the app: on a 14-core, 48 GB laptop it picks four compiler threads and a
  12 GB heap limit. The heap limit costs nothing until it is used, but the compiler threads do:
  while the app warms up their arenas reach tens of megabytes, they free it, and the system
  allocator keeps most of it, so that is what the process's memory peaks at. Two is what the JVM
  itself picks on a two-core server, and costs no throughput once warm
  ([performance.md](performance.md)).
- **`MallocSpaceEfficient=1` on macOS**, set by `seroni` unless the environment already sets it: the
  system allocator then gives freed memory back instead of keeping it.
- **`MALLOC_ARENA_MAX=2` and `-XX:TrimNativeHeapInterval=1000` on Linux**, set by `seroni` the
  same way. glibc keeps a separate pool for each of up to eight times as many threads as there
  are cores and rarely returns what is freed into them; two pools are enough for a JVM, whose
  Java heap does not come from `malloc`, and the JVM can ask glibc once a second to hand free
  memory back. Together they took the benchmark app from 95 MB idle and 174 MB at its peak
  to 63 MB and 113 MB on four CPUs, with no loss of throughput.
- **One JSON mapper** (`Json.mapper()`); each extra mapper keeps its own caches.
- **Headers** are one flat array per request, not a map of lists.
- **Request bodies** are capped by `HTTP_MAX_BODY` (default 2 MB) and read into one exactly
  sized array; anything larger is refused with 413 before it is buffered.
- **Routes and middleware chains** are built once at boot, not per request.

To see where memory goes, run with `-XX:NativeMemoryTracking=summary` and read it with
`jcmd <pid> VM.native_memory summary`; its `peak=` figures show what the compiler used and gave
back. On macOS, `vmmap -summary <pid>` shows what the allocator is still holding (`FRAG SIZE`).

What was tried on the benchmark app and made no difference to its footprint: a smaller heap
limit (32, 48, 64, 96 and 256 MB all peak within about 15 MB of each other, because the heap
is not where the memory is), `-Xms`, heap free ratios, Netty's unpooled allocator, and
mapping the AOT cache without relocation. A young generation of a few megabytes makes it much
worse: request data outlives it, is promoted, and the old generation fills to the limit.
