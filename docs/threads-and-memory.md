# Threads and memory

Larajava is built to run small. These are the rules the code follows, and the ones new code
should follow too.

## Which thread does what

| Work | Thread | Where it comes from |
|---|---|---|
| Socket I/O, HTTP framing, gathering request bodies | One Vert.x event loop (platform) | `VertxHttpServer` |
| Each request, from routing to response | One virtual thread | started by `VertxHttpServer` |
| Waiting: database, HTTP calls, files, sleeps | The same virtual thread | nothing extra |
| Several waits side by side | One virtual thread each | `Tasks.all(…)` |
| Long CPU-bound computation | Platform pool, at most one thread per core | `Tasks.compute(…)` / `Threads.compute(…)` |
| Work after the response | One virtual thread | `Tasks.background(…)` |
| Timers and periodic work | One scheduler whose worker is virtual | `Threads.scheduler()` |

The only platform threads are the event loop and the CPU pool. CPU threads are created on demand
and stop after 30 seconds idle, so an app that never computes never has one.

## Fewest hand-offs

A request crosses threads twice: event loop → virtual thread, then virtual thread → event loop
for the write. The virtual thread does not wait for the write to finish; it ends as soon as it has
handed the response back.

`Tasks.compute` is the only deliberate hop onto a platform thread. Use it for work that computes
for a long time without blocking — password hashing, image resizing, compression of large
payloads. Anything that waits stays on its virtual thread.

## Libraries get their threads from `Threads`

A library that starts its own platform threads defeats the point. Pass it ours instead:

```java
// larajava-database, JdbcExecutor
hikari.setThreadFactory(Threads.virtual("hikari"));
hikari.setScheduledExecutor(threads.scheduler());
```

A test checks that opening the pool and running a query starts no platform thread.

The same goes for HTTP clients (`HttpClient.newBuilder().executor(threads.io())`), Redis
clients, and anything else that takes an executor or thread factory. Logback stays synchronous:
an `AsyncAppender` starts a platform thread.

Vert.x's own worker pool and internal blocking pool are cut to one thread each, since nothing
here runs on them.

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
- **Compact object headers** (8-byte headers instead of 12) are the default on Java 27.
- **Serial GC** in the example app and tests: the lowest overhead for heaps of a few hundred MB.
  Switch to G1 (the JDK default) or ZGC for large heaps.
- **One JSON mapper** (`Json.mapper()`); each extra mapper keeps its own caches.
- **Headers** are one flat array per request, not a map of lists.
- **Request bodies** are capped by `HTTP_MAX_BODY` (default 2 MB) and read into one exactly
  sized array; anything larger is refused with 413 before it is buffered.
- **Routes and middleware chains** are built once at boot, not per request.

To see where memory goes, run with `-XX:NativeMemoryTracking=summary` and read it with
`jcmd <pid> VM.native_memory summary`. For tiny containers, Netty's pooled allocator can be
traded for less retained memory with `-Dio.netty.allocator.type=unpooled`.
