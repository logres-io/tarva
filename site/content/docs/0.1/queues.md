---
title: Queues & Jobs
lead: Offload background work across Memory, Database, Redis, and SQS drivers with automatic Context propagation, AfterCommit, chains, batches, and retry backoff.
---

## Dispatching Jobs

Jobs automatically snapshot the active `Context` (both visible and hidden keys) on dispatch and restore it inside the worker. Setting `afterCommit: true` / `implements AfterCommit` defers enqueueing until the enclosing database transaction commits.

:::tabs
```java Java 27
public record SendInvoiceEmail(long invoiceId) implements Job, AfterCommit {
    @Override public int maxAttempts() { return 3; }
    @Override public Duration backoff() { return Duration.ofSeconds(30); }
    @Override public void handle() {
        Mail.to(loadEmail(invoiceId)).subject("Invoice ready").send();
    }
}

Queue.dispatch(new SendInvoiceEmail(42));
Queue.chain(List.of(new ChargeCard(42), new SendInvoiceEmail(42)));
```
```ts TypeScript
const SendInvoiceEmail: JobHandler<{ invoiceId: number }> = {
  name: "SendInvoiceEmail",
  afterCommit: true,
  maxAttempts: 3,
  backoffSeconds: 30,
  async handle({ invoiceId }) {
    await mailer.send({ to: [await loadEmail(invoiceId)], subject: "Invoice ready", text: "..." });
  },
};

await queue.dispatch(SendInvoiceEmail, { invoiceId: 42 });
await queue.dispatchChain([
  { handler: ChargeCard, payload: { invoiceId: 42 } },
  { handler: SendInvoiceEmail, payload: { invoiceId: 42 } },
]);
```
:::

## Dedicated Isolated Queue Worker (TypeScript)

Running heavy job bursts on the same JS event loop as your HTTP server can inflate HTTP p99 latency. Tarva lets you isolate queue consumption into either a **dedicated worker thread** (`isolate: "thread"`, separate `node:worker_threads` isolate with its own event loop and DB connection) or a **dedicated worker process** (`isolate: "process"`, Bun AOT single-binary safe):

```ts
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
    const handle = await queue.worker({ queues: ["high", "default"] }).start(signal);
    await new Promise<void>((r) => signal.addEventListener("abort", () => r(), { once: true }));
    await handle.close();
    await db.close();
  },
});
```

### Multi-Worker HTTP Coordination

When `HTTP_WORKERS > 1`, `app.queue()`, `startQueueWorker()`, `QueueWorker.start()`, and `Scheduler.start()` automatically detect `TARVA_HTTP_WORKER_ID` and **skip inside HTTP workers** so background jobs and cron tasks run **once** on a dedicated worker rather than duplicating across all `N` HTTP workers. Calling `app.close()` cleanly drains and stops both HTTP and queue workers.

## Failed Jobs & Live Dashboard Retry

Jobs exhausting `maxAttempts` are recorded in `tarva_failed_jobs`. Inspect, retry, or flush failed jobs via `tarva queue:retry` / `queue:flush` or directly from the built-in [TarvaDashboard](../dashboard/).
