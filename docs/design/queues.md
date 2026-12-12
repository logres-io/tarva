# Design: Queues & Jobs (phase 7a)

Reference: Laravel Go (`go.laravel.com/queue`, `queuetest`), Laravel Rust (`laravel::queue`), and
Laravel PHP (`Illuminate\Queue`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; virtual
threads (`Threads.io()`); SLF4J structured key-value logging (never logging job payloads or secrets);
no `ThreadLocal`; no reflection/classpath scanning for wiring; no mocks.

## Configuration

| Variable | Config Key | Default | Notes |
|---|---|---|---|
| `QUEUE_CONNECTION` | `queue.connection` | `sync` | Default queue connection (`sync`, `memory`, `discard`, `database`, `redis`, …) |
| `QUEUE_DEFAULT` | `queue.default` | `default` | Default queue name when a job does not specify one |
| `QUEUE_AFTER_COMMIT` | `queue.after_commit` | `true` | Defer queue pushes until outermost DB transaction commits |
| `QUEUE_RETRY_AFTER` | `queue.retry_after` | `90` (seconds) | Visibility timeout before a reserved job is reclaimed |
| `DB_QUEUE_TABLE` | `db.queue.table` | `jobs` | Jobs table for `DatabaseQueueDriver` |
| `DB_QUEUE_FAILED_TABLE` | `db.queue.failed_table` | `failed_jobs` | Failed jobs table for `DatabaseQueueDriver` |
| `REDIS_QUEUE_PREFIX` | `redis.queue.prefix` | `queues:` | Key prefix for `RedisQueueDriver` |

## Core (`larajava-core`, package `io.belac.larajava.queue`)

### Job Registration & Handlers

- **`JobHandler<P>`** (`@FunctionalInterface`): `void handle(P payload) throws Exception`
- **`JobFailureHandler<P>`** (`@FunctionalInterface`): `void failed(P payload, Throwable error) throws Exception`
- **`AtDispatchJob`**: marker interface (mirroring `AtDispatchEvent`) for payloads that should dispatch
  immediately even inside a database transaction unless `.afterCommit()` is explicitly requested.
- **`Backoff`** (`@ValueBased` record):
  - `Backoff.none()` — zero delay
  - `Backoff.fixed(Duration delay)` — constant retry delay
  - `Backoff.steps(Duration... delays)` / `Backoff.steps(List<Duration>)` — per-attempt schedule
    (attempt 1 failure uses index 0, clamping to last element)
  - `Backoff.exponential(Duration base, Duration max)` — `base * 2^(attempt - 1)` capped at `max`
  - `Duration delayForAttempt(int attempt)` (1-based attempt number)
- **`JobRegistration<P>`** (`@ValueBased` record):
  - `String name`, `Class<P> payloadType`, `String queue`, `@Nullable String connection`,
    `int maxAttempts` (default 3), `int maxExceptions` (0 = unlimited), `Backoff backoff`,
    `@Nullable Duration retryUntil`, `@Nullable Boolean afterCommit`,
    `JobHandler<P> handler`, `@Nullable JobFailureHandler<P> failureHandler`
- **`JobDefinitionBuilder<P>`**: fluent per-job builder used in `QueueManager.builder().job(Class<P>, Consumer<JobDefinitionBuilder<P>>)`.

### Runtime Context (`JobContext`)

- Bound via `ScopedValue<JobContext> CURRENT` during job execution (both `sync` and `QueueWorker`).
- Exposes `jobId()`, `name()`, `queue()`, `attempts()`, `exceptions()`, `maxAttempts()`, `createdAt()`,
  `retryUntil()`, `release()`, `release(Duration delay)`, `fail(Throwable error)`, `isReleased()`,
  `isFailed()`.
- Static accessors `JobContext.current()` and `JobContext.isBound()`.

### Envelopes & Failed Jobs

- **`QueuedJob`** (`@ValueBased` record):
  - `String id`, `String queue`, `String name`, `String payloadJson`, `int attempts`,
    `int exceptions`, `Instant createdAt`, `Instant availableAt`, `@Nullable Instant retryUntil`
- **`FailedJob`** (`@ValueBased` record):
  - `String uuid`, `String connection`, `String queue`, `String name`, `String payloadJson`,
    `String exception`, `Instant failedAt`
- **`QueueException`** (unchecked) and **`MaxAttemptsExceededException`** (extends `QueueException`).

### Drivers (`QueueDriver`)

Interface in `io.belac.larajava.queue`:
- `String driverName()`
- `String push(String queue, String jobName, String payloadJson, Instant availableAt, @Nullable Instant retryUntil)` -> job ID
- `@Nullable QueuedJob pop(String queue, Duration retryAfter)` — atomically reserves the next due job
  (or reclaims an expired reservation) and increments `attempts`
- `void delete(QueuedJob job)` — acknowledges successful completion
- `void release(QueuedJob job, Duration delay, int exceptions)` — returns job to queue with new `availableAt`
- `void fail(QueuedJob job, Throwable error)` — removes from active queue and records in failed jobs
- `long size(String queue)` — number of pending/delayed/reserved jobs on `queue`
- `void clear(String queue)` — empties `queue`
- `List<FailedJob> failedJobs()`
- `@Nullable FailedJob findFailed(String uuid)`
- `boolean retryFailed(String uuid)` — re-enqueues a failed job (resetting attempts & exceptions) and removes from failed store
- `boolean forgetFailed(String uuid)`
- `long flushFailed()`

Built-in core drivers:
1. **`SyncQueueDriver`** (`"sync"`): executes immediately in-process when dispatched (invoking failure
   hook and rethrowing on exception).
2. **`MemoryQueueDriver`** (`"memory"`): thread-safe in-memory async queue with delayed jobs,
   visibility-timeout reclamation, release/retry, and failed-job storage.
3. **`DiscardQueueDriver`** (`"discard"` / `"null"`): silently discards all pushes.

### Manager, Facade & Pending Dispatch

- **`QueueManager`** (`ServiceKey<QueueManager> KEY`, auto-booted in `ApplicationBuilder`):
  - Built via `QueueManager.builder()`:
    - `.driver(String name, Function<BootContext, QueueDriver> factory)`
    - `.handle(Class<P> type, JobHandler<P> handler)`
    - `.job(Class<P> type, Consumer<JobDefinitionBuilder<P>> configure)`
    - `.defaultConnection(String connection)`
    - `.defaultQueue(String queue)`
    - `.afterCommit(boolean enabled)`
    - `.boot()` -> `Function<BootContext, QueueManager>`
  - Dispatch respects `AfterCommit.isActive()` / `AfterCommit.runOrDefer(...)` unless disabled via
    config, job definition, `AtDispatchJob`, or `.beforeCommit()`.
- **`PendingDispatch`**: fluent builder from `Queue.of(payload)` with `.onQueue(String)`,
  `.onConnection(String)`, `.delay(Duration)`, `.afterCommit()`, `.beforeCommit()`, `.dispatch()`.
- **`Queue`** static facade: `dispatch(Object)`, `dispatchSync(Object)`,
  `dispatchAfter(Duration, Object)`, `of(Object)`, `size(String)`, `driver()`, `driver(String)`.

### Worker (`QueueWorker` & `WorkerOptions`)

- `QueueWorker.of(Application app)` / `QueueWorker.of(Application app, WorkerOptions options)`.
- Polls queues in priority order (`options.queues()`).
- Runs each job inside `app.run(...)` with `JobContext.CURRENT` bound.
- **Retry / backoff & `TooManyAttemptsException` release:**
  - If handler calls `JobContext.current().fail(err)` -> record failed job + invoke `failureHandler`.
  - If handler calls `JobContext.current().release(delay)` -> release with `delay` (or fail if attempts / `retryUntil` exhausted).
  - If handler throws **`TooManyAttemptsException`**:
    - Releases job back onto queue with `delay = e.retryAfter()` WITHOUT incrementing `exceptions`
      and WITHOUT using normal backoff.
    - Fails only if `retryUntil` would be exceeded or `attempts >= maxAttempts` (when `retryUntil` is null).
  - If handler throws any other exception:
    - Increments `exceptions`.
    - Fails (records in failed store + invokes `failureHandler`) if `maxExceptions` reached, `attempts >= maxAttempts` (when `retryUntil` is null), or `now + backoffDelay > retryUntil`.
    - Otherwise releases job with `reg.backoff().delayForAttempt(job.attempts())`.
- `processNext()` (one job, deterministic for tests), `drain()` (until empty), `run()` (loop on
  virtual threads when `concurrency > 1`, graceful `stop()`).

### Testing Fake (`QueueFake`)

- Per-app fake matching `EventFake`:
  - `QueueFake.on(Application)`, `QueueFake.only(Application, Class<?>...)`, `QueueFake.except(Application, Class<?>...)`.
  - Respects `AfterCommit` (rolled-back transactions never record pushed jobs).
  - `pushed(Class<P>)`, `dispatched(Class<P>)`, `assertPushed`, `assertPushedOn`,
    `assertPushedWithDelay`, `assertPushedTimes`, `assertNotPushed`, `assertNothingPushed`.

## Database Driver (`larajava-database`, package `io.belac.larajava.database.queue`)

- **`QueueSchema.createTables()`**: creates `jobs` (`id`, `queue`, `name`, `payload`, `attempts`,
  `exceptions`, `reserved_at_ms`, `available_at_ms`, `created_at_ms`, `retry_until_ms`, composite
  index `(queue, reserved_at_ms, available_at_ms)`) and `failed_jobs` (`id`, `uuid` unique,
  `connection`, `queue`, `name`, `payload`, `exception`, `failed_at_ms`).
- **`DatabaseQueueDriver`**: implements `QueueDriver` with transactional `lockForUpdate()` atomic pop,
  visibility timeout reclamation, release, delete, fail, and failed-job management.
- **`DatabaseQueue`**: `driver(BootContext)` for `QueueManager.builder().driver("database", DatabaseQueue::driver)`
  and `boot(BootContext)` convenience helper.

## Redis Driver (`larajava-redis`, package `io.belac.larajava.redis`)

- **`RedisQueueDriver`**: implements `QueueDriver` on `RedisClient` using atomic Lua scripts:
  - Per-queue keys: `<prefix><queue>:data` (Hash: `id -> JSON`), `<prefix><queue>:attempts` (Hash),
    `<prefix><queue>:exceptions` (Hash), `<prefix><queue>:ready` (List),
    `<prefix><queue>:delayed` (ZSET scored by `availableAtMs`),
    `<prefix><queue>:reserved` (ZSET scored by `reservedUntilMs`).
  - Failed jobs stored in `<prefix>failed:data` (Hash: `uuid -> JSON`) + `<prefix>failed:ids` (List).
  - Atomic `LUA_PUSH`, `LUA_POP` (migrates due delayed & expired reserved jobs, pops ready, reserves,
    increments attempts), `LUA_DELETE`, `LUA_RELEASE`, `LUA_SIZE`, `LUA_CLEAR`, `LUA_FAIL`.
- **`RedisQueue`**: `driver(BootContext)` and `driver(RedisClient, InstantSource, String prefix)` helpers.
