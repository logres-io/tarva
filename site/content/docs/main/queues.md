---
title: Queues & Jobs
lead: Offload background work across Sync, Memory, Database, Redis, SQS, and Discard drivers with automatic Context propagation, AfterCommit deferral, retry backoff, job chains, batches, and isolated workers.
---

## Queue Drivers & Configuration

Tarva supports multiple queue backends behind one unified API:

| Driver | Java 27 | TypeScript | Notes |
| --- | --- | --- | --- |
| `sync` | `SyncQueueDriver` (built-in default) | `SyncQueueDriver` | Executes immediately in-process |
| `memory` | `MemoryQueueDriver` (built-in) | `MemoryQueueDriver` | In-memory FIFO + delayed queue for dev & tests |
| `database` | `DatabaseQueueDriver` (`DatabaseQueue::driver`) | `DatabaseQueueDriver` | `SELECT ... FOR UPDATE SKIP LOCKED` atomic claim |
| `redis` | `RedisQueueDriver` (`RedisQueue::driver`) | `RedisQueueDriver` | Hash-tagged `{queue}` keys + atomic Lua promotion & attempt fencing |
| `sqs` | `SqsQueueDriver` (auto-wired via AWS/SQS config) | `SqsQueueDriver` | Pure Java/TS AWS SigV4 over SQS JSON protocol (`AmazonSQS.*`) |
| `discard` / `null` | `DiscardQueueDriver` (built-in) | `DiscardQueueDriver` | Silently drops dispatched jobs |

:::tabs
```java Java 27
import dev.tarva.database.queue.DatabaseQueue;
import dev.tarva.database.queue.QueueSchema;
import dev.tarva.foundation.Application;
import dev.tarva.queue.Backoff;
import dev.tarva.queue.QueueManager;
import dev.tarva.redis.RedisQueue;
import java.time.Duration;

// Register drivers, batch repository, and job handlers at application boot:
Application app = Application.configure(env)
    .withServices(QueueManager.KEY, QueueManager.builder()
        .driver("database", DatabaseQueue::driver)
        .driver("redis", RedisQueue::driver)
        .batchRepository(DatabaseQueue::batches)
        .defaultConnection("database") // or set QUEUE_CONNECTION in .env
        .defaultQueue("default")       // or set QUEUE_DEFAULT in .env
        .afterCommit(true)             // or set QUEUE_AFTER_COMMIT in .env
        .job(SendInvoiceEmail.class, job -> job
            .name("billing.send_invoice")
            .queue("mail")
            .tries(4)
            .maxExceptions(3)
            .backoff(Backoff.exponential(Duration.ofSeconds(10), Duration.ofMinutes(5)))
            .retryUntil(Duration.ofHours(2))
            .handle(SendInvoiceEmail::handle)
            .failed((payload, err) -> alertBillingTeam(payload.invoiceId(), err)))
        .handle(GenerateReport.class, GenerateReport::handle)
        .boot())
    .build();
```
```ts TypeScript
import {
  DatabaseQueueDriver,
  MemoryQueueDriver,
  QueueManager,
  RedisClient,
  RedisQueueDriver,
  SqsQueueDriver,
} from "@tarvajs/async";

// Database driver (creates "tarva_jobs" and "tarva_failed_jobs" tables):
const dbDriver = new DatabaseQueueDriver(db);
await dbDriver.ensureTables();

// Redis driver (hash-tagged keys under "queues:" namespace):
const redis = new RedisClient(process.env.REDIS_URL ?? "redis://127.0.0.1:6379/0");
const redisDriver = new RedisQueueDriver(redis, "queues:");

// Amazon SQS driver (zero AWS SDK dependency, pure SigV4):
const sqsDriver = new SqsQueueDriver({
  queueUrl: process.env.SQS_QUEUE_URL!,
  region: process.env.AWS_REGION ?? "us-east-1",
  credentials: {
    accessKeyId: process.env.AWS_ACCESS_KEY_ID!,
    secretAccessKey: process.env.AWS_SECRET_ACCESS_KEY!,
  },
  waitTimeSeconds: 20,
  // Optional: one SQS queue per queue name; the others use queueUrl
  queueUrls: { emails: process.env.SQS_EMAILS_URL! },
  // SQS cannot store failed jobs, so keep them in a table
  failedJobs: new DatabaseQueueDriver(db, "tarva_jobs", "sqs_failed_jobs"),
});

const queue = new QueueManager(dbDriver);
```
:::

In Java, create the database queue tables in a migration using `QueueSchema.createTables()` (creates `jobs` and `failed_jobs`) and `QueueSchema.createBatchesTable()` (creates `job_batches`). SQS is auto-registered under the `"sqs"` connection whenever AWS credentials and `SQS_PREFIX` (`sqs.prefix`) are configured (with optional `SQS_ENDPOINT` and `SQS_WAIT_TIME_SECONDS`, default `20`).

SQS has no place for failed jobs. Unless another driver keeps them, they stay in the worker's memory and are lost when it stops, and `queue:failed` in another process does not see them. In Java, choose that driver with `QueueManager.builder().sqsFailedJobs(ctx -> new DatabaseQueueDriver(ctx.service(Database.KEY), ctx.clock(), "jobs", "sqs_failed_jobs"))`; in TypeScript, with the `failedJobs` option. Give it a failed-jobs table of its own, so that a retry goes back to SQS. SQS delays a message by 15 minutes at most, so Tarva sends a job with a longer delay again until it is due.

## Defining & Dispatching Jobs

In Java, job payloads are plain serializable records (no base class required) paired with a handler registered on `QueueManager.builder()`. In TypeScript, implement `JobHandler<P>` and register it with `queue.register(handler)` (or let `queue.dispatch(...)` auto-register it).

:::tabs
```java Java 27
import dev.tarva.queue.JobContext;
import dev.tarva.queue.Queue;
import java.time.Duration;

public record SendInvoiceEmail(long invoiceId) {
    public static void handle(SendInvoiceEmail job) {
        int attempt = JobContext.current().attempts();
        Mail.to(loadEmail(job.invoiceId())).subject("Invoice ready").send();
    }
}

// Basic dispatch using registered defaults:
Queue.dispatch(new SendInvoiceEmail(42));

// Synchronous execution in the current call stack:
Queue.dispatchSync(new SendInvoiceEmail(42));

// Delayed dispatch:
Queue.dispatchAfter(Duration.ofMinutes(5), new SendInvoiceEmail(42));

// Fluent per-dispatch customization:
Queue.of(new SendInvoiceEmail(42))
    .onConnection("redis")
    .onQueue("high")
    .delay(Duration.ofSeconds(30))
    .afterCommit() // or .beforeCommit()
    .dispatch();
```
```ts TypeScript
import type { JobHandler } from "@tarvajs/async";

const SendInvoiceEmail: JobHandler<{ invoiceId: number }> = {
  name: "SendInvoiceEmail",
  queue: "mail",
  maxAttempts: 3,
  backoffSeconds: 30,
  afterCommit: true,
  async handle({ invoiceId }) {
    await mailer.send({
      to: [await loadEmail(invoiceId)],
      subject: "Invoice ready",
      text: `Invoice #${invoiceId} is ready.`,
    });
  },
};

queue.register(SendInvoiceEmail);

// Basic dispatch:
const jobId = await queue.dispatch(SendInvoiceEmail, { invoiceId: 42 });

// Override queue, delay, or commit deferral per dispatch:
await queue.dispatch(
  SendInvoiceEmail,
  { invoiceId: 42 },
  { queue: "high", delaySeconds: 300, afterCommit: true },
);
```
:::

## Retries, Backoff & `JobContext`

When a job throws an uncaught exception and has attempts remaining, the worker releases it back to the queue after the configured backoff delay.

- **Java 27** supports fixed delays (`Backoff.fixed(Duration)`), progressive steps (`Backoff.steps(Duration...)` or `.backoff(Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofMinutes(5))`), exponential backoff (`Backoff.exponential(base, max)`), `tries(n)`, `maxExceptions(n)` (separate from rate-limit releases), and `retryUntil(Duration)` time windows. Inside a handler, `JobContext.current()` exposes `jobId()`, `name()`, `queue()`, `attempts()`, `exceptions()`, `maxAttempts()`, `createdAt()`, `retryUntil()`, plus manual `release()`, `release(Duration)`, and `fail(Throwable | String)`. When a handler throws `TooManyAttemptsException`, the worker automatically releases the job for the exception's `retryAfter()` duration without counting against `maxExceptions`.
- **TypeScript** supports `Backoff` strategies (`Backoff.fixed`, `Backoff.steps`, `Backoff.exponential`), `maxAttempts`, `retryUntil` deadlines, and automatic release on `TooManyAttemptsException` using its `retryAfterSeconds` delay.

```java Java 27
public static void handle(SyncAccount job) {
    JobContext ctx = JobContext.current();
    if (upstreamMaintenance()) {
        // Put back on the queue without treating this as an exception
        ctx.release(Duration.ofMinutes(2));
        return;
    }
    if (accountDeleted(job.accountId())) {
        // Immediately mark permanently failed without further retries
        ctx.fail("Account " + job.accountId() + " no longer exists");
        return;
    }
    syncRemoteAccount(job.accountId());
}
```

## Transactional `AfterCommit` & `Context` Propagation

- **Automatic `Context` Propagation**: Both Java and TypeScript automatically snapshot the caller's active `Context` (both visible and hidden keys — plus the active OpenTelemetry `TraceContext` in Java) at dispatch time and restore it inside the worker before running the job. Correlation IDs, tenant IDs, and trace IDs flow seamlessly from HTTP requests into background workers.
- **Transaction-Safe `AfterCommit`**: In Java, `QUEUE_AFTER_COMMIT` defaults to `true` — jobs dispatched inside `DB.transaction(...)` wait until the outermost transaction commits and are discarded on rollback. Override globally via `.afterCommit(false)`, per job via `.beforeCommit()`, per payload class via `implements AtDispatchJob`, or per call via `Queue.of(job).beforeCommit()`. In TypeScript, enable commit deferral with `afterCommit: true` on the `JobHandler` or dispatch options.

## Job Chains & Batches

### Sequential Chains

Use chains when step `N + 1` must only run after step `N` succeeds. If any step permanently fails, the remaining steps are never dispatched. Each step keeps the tries, backoff and queue of its own job, and retrying a failed step also runs the steps after it.

:::tabs
```java Java 27
Queue.chain(
        new ChargeCard(orderId),
        new IssueLicense(orderId),
        new SendInvoiceEmail(orderId)
    )
    .onQueue("billing")
    .delay(Duration.ofSeconds(5))
    .afterCommit()
    .onFailure(err -> notifyOrderFailure(orderId, err))
    .dispatch();
```
```ts TypeScript
await queue.dispatchChain(
  [
    { handler: ChargeCard, payload: { orderId } },
    { handler: IssueLicense, payload: { orderId } },
    { handler: SendInvoiceEmail, payload: { orderId } },
  ],
  "billing",
);
```
:::

### Parallel Batches

Dispatch a group of parallel jobs with progress tracking, callbacks (`then`, `onFailure`, `finallyDo` and `progress`), `allowFailures()`, and runtime cancellation in both Java (`Queue.batch(...)`) and TypeScript (`queue.batch(...)` backed by `MemoryBatchRepository` or `DatabaseBatchRepository`):

:::tabs
```java Java 27
import dev.tarva.queue.Batch;
import dev.tarva.queue.Queue;

Batch batch = Queue.batch(
        new ImportCsvChunk(importId, 1),
        new ImportCsvChunk(importId, 2),
        new ImportCsvChunk(importId, 3)
    )
    .name("csv-import-" + importId)
    .onQueue("imports")
    .allowFailures()
    .progress(b -> log.info("Import progress: {}%", b.progress()))
    .then(b -> markImportComplete(importId))
    .onFailure((b, err) -> log.warn("Chunk failed in batch {}", b.id(), err))
    .finallyDo(b -> cleanupTempFiles(importId))
    .dispatch();

// Inspect or cancel a running batch from any handler:
Batch status = Queue.findBatch(batch.id()); // processedJobs(), progress(), finished(), hasFailures()
Queue.cancelBatch(batch.id());
```
```ts TypeScript
import { DatabaseBatchRepository } from "@tarvajs/async";

const batchRepo = new DatabaseBatchRepository(db);
await batchRepo.ensureTable();
queue.setBatchRepository(batchRepo);

const batch = await queue
  .batch([
    { handler: ImportCsvChunk, payload: { importId, chunk: 1 } },
    { handler: ImportCsvChunk, payload: { importId, chunk: 2 } },
    { handler: ImportCsvChunk, payload: { importId, chunk: 3 } },
  ])
  .name(`csv-import-${importId}`)
  .onQueue("imports")
  .allowFailures()
  .progress((b) => console.info(`Import progress: ${b.progress()}%`)) // after each job that succeeds
  .then(() => markImportComplete(importId))
  .onFailure((b, err) => console.warn(`Chunk failed in batch ${b.id}`, err))
  .finallyDo(() => cleanupTempFiles(importId))
  .dispatch();

// Inspect or cancel a running batch:
const status = await queue.findBatch(batch.id); // progress(), finished(), hasFailures()
await queue.cancelBatch(batch.id);
```
:::

> **Callbacks run in the process that dispatched the batch**, and so does the `onFailure` of a Java chain. When separate workers run the jobs, no callback is called. Use a `DatabaseBatchRepository`, and check `findBatch(id)` where you need the result.

The jobs of a batch also keep their own tries and backoff; the batch counts a job as failed after its last try. A failed job that you retry later runs on its own, outside the batch.

## Running Workers & CLI Commands

### CLI Commands (`tarva-console` & `@tarvajs/console`)

Run workers and manage failed jobs from the CLI in both Java and TypeScript (`@tarvajs/console`):

```bash
# Consume queues in priority order ("high" before "default") with 8 virtual-thread workers
tarva queue:work --queue=high,default --concurrency=8 --sleep=1 --retry-after=90

# Process a single job or drain until empty (ideal for serverless / cron containers)
tarva queue:work --once
tarva queue:work --stop-when-empty --max-jobs=500 --max-time=3600

# Inspect, retry, and flush failed jobs (recorded in failed_jobs / tarva_failed_jobs)
tarva queue:failed
tarva queue:retry <uuid>
tarva queue:retry all
tarva queue:flush
```

In Java, all `queue:*` commands also accept `--connection=<name>` to target a non-default connection; a TypeScript console works with the one `QueueManager` it was given. `--sleep` is in seconds in Java and in milliseconds in TypeScript, where `--concurrency` runs jobs side by side on one event loop: it helps jobs that wait for a database or an API, not jobs that compute. You can also inspect and retry failed jobs directly from the built-in [TarvaDashboard](../dashboard/).

### Dedicated Isolated Queue Worker (TypeScript)

Running heavy job bursts on the same JS event loop as your HTTP server can inflate HTTP p99 latency. Tarva lets you consume queues via `queue.worker(...)` inline or isolate queue consumption into either a **dedicated worker thread** (`isolate: "thread"`, separate `node:worker_threads` isolate with its own event loop and DB connection) or a **dedicated worker process** (`isolate: "process"`, Bun AOT single-binary safe):

```ts TypeScript
// 1. Dedicated worker thread (keeps HTTP p99 flat on a separate isolate + DB connection)
await app.queue({
  isolate: "thread",
  entry: new URL("./queue-worker.ts", import.meta.url),
  workerData: { databaseUrl: process.env.DATABASE_URL, queues: ["high", "default"] },
});

// 2. Or single-binary dedicated queue process (works in `bun build --compile --bytecode`)
const running = await app.serve({ workers: "auto" });
await app.queue({
  isolate: "process",
  run: async ({ signal }) => {
    const db = await openDatabase(process.env.DATABASE_URL!);
    const queue = new QueueManager(new DatabaseQueueDriver(db));
    queue.register(SendInvoiceEmail);
    const handle = await queue.worker({
      queues: ["high", "default"],
      pollIntervalMs: 100,
    }).start(signal);
    await new Promise<void>((r) => signal.addEventListener("abort", () => r(), { once: true }));
    await handle.close();
    await db.close();
  },
});
```

### Multi-Worker HTTP Coordination (TypeScript)

When `HTTP_WORKERS > 1`, `app.queue()`, `startQueueWorker()`, `QueueWorker.start()`, and `Scheduler.start()` automatically detect `TARVA_HTTP_WORKER_ID` and **skip inside HTTP workers** so background jobs and cron tasks run **once** on a dedicated worker rather than duplicating across all `N` HTTP workers. Calling `app.close()` cleanly drains and stops both HTTP and queue workers.

## Testing with `QueueFake`

Use `QueueFake` to intercept dispatched jobs without executing them and assert payloads, target queues, delays, and counts. To execute queued jobs deterministically in integration tests, use `MemoryQueueDriver` with `QueueWorker.of(app).drain()` (Java) or `await queue.drain()` (TypeScript).

:::tabs
```java Java 27
import dev.tarva.queue.QueueFake;
import java.time.Duration;

try (QueueFake queue = QueueFake.on(app)) {
    TestClient.of(app)
        .post("/api/invoices/42/send", "")
        .assertStatus(202);

    queue.assertPushed(SendInvoiceEmail.class);
    queue.assertPushed(SendInvoiceEmail.class, job -> job.invoiceId() == 42);
    queue.assertPushedOn("mail", SendInvoiceEmail.class);
    queue.assertPushedOn("mail", SendInvoiceEmail.class, job -> job.invoiceId() == 42);
    queue.assertPushedWithDelay(SendInvoiceEmail.class, Duration.ofSeconds(30));
    queue.assertPushedTimes(SendInvoiceEmail.class, 1);
    queue.assertNotPushed(GenerateReport.class);
}

// Partial faking (QueueFake.only / QueueFake.except) and zero-dispatch assertions:
try (QueueFake queue = QueueFake.only(app, SendInvoiceEmail.class)) {
    // ...
    queue.assertNothingPushed();
}
```
```ts TypeScript
import { MemoryQueueDriver, QueueFake, QueueManager } from "@tarvajs/async";

// Zero-execution fake assertions:
const fake = new QueueFake();
fake.dispatch(SendInvoiceEmail, { invoiceId: 42 }, "mail");
fake.assertPushed("SendInvoiceEmail", (p) => (p as { invoiceId: number }).invoiceId === 42);

// Full worker execution in tests using MemoryQueueDriver:
const driver = new MemoryQueueDriver();
const queue = new QueueManager(driver);
queue.register(SendInvoiceEmail);

await queue.dispatch(SendInvoiceEmail, { invoiceId: 42 });
const processed = await queue.drain("mail");
expect(processed).toBe(1);
expect(await driver.failedJobs()).toHaveLength(0);
```
:::
