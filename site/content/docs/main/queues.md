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

## Failed Jobs & Live Dashboard Retry

Jobs exhausting `maxAttempts` are recorded in `seroni_failed_jobs`. Inspect, retry, or flush failed jobs via `seroni queue:retry` / `queue:flush` or directly from the built-in [SeroniDashboard](../dashboard/).
