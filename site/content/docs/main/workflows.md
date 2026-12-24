---
title: Durable Workflows
lead: Orchestrate multi-step business sagas with deterministic step memoization, crash-safe replay across restarts, durable timers, external signals, and SQL persistence.
---

## How Deterministic Replay Works

Multi-step workflows (checkout fulfillment, KYC onboarding, subscription renewals) often call multiple external services where step 1 succeeds and step 2 times out or the server restarts mid-flight.

Tarva's `WorkflowEngine` solves this with **step memoization**:

1. Every `ctx.step(name, ...)` executes its closure once, serializes the return value as JSON, and immediately persists it to the `WorkflowStore` (`MemoryWorkflowStore` or `DatabaseWorkflowStore`).
2. If a later step fails, the process crashes, or the workflow suspends on a timer or signal, resuming the workflow replays the handler from the top.
3. Previously completed steps immediately return their stored JSON values **without re-executing side effects**, and execution picks up cleanly at the first uncompleted step.

:::warning A step can run again after a crash
If a server stops after a step did its work, but before the result was saved, the step runs again. For work that must not happen twice, such as charging a card, pass the other service an idempotency key built from the workflow id and the step name.
:::

## Configuring Workflow Storage

Use `MemoryWorkflowStore` for tests and ephemeral runs, or `DatabaseWorkflowStore` to persist workflow state across deployments and restarts on SQLite, PostgreSQL, or MySQL.

:::tabs
```java Java 27
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseWorkflowStore;
import dev.tarva.foundation.Application;
import dev.tarva.workflow.WorkflowEngine;

Application app = Application.configure(env)
    .withServices(WorkflowEngine.KEY, ctx -> {
        DatabaseWorkflowStore store = new DatabaseWorkflowStore(ctx.service(Database.KEY))
            .ensureTable(); // creates "workflows" table if missing
        return new WorkflowEngine(ctx.clock(), store);
    })
    .build();
```
```ts TypeScript
import { DatabaseWorkflowStore, MemoryWorkflowStore, WorkflowEngine } from "@tarvajs/async";

// Persistent SQL store (creates "tarva_workflows" table if missing):
const store = new DatabaseWorkflowStore(db);
await store.ensureTable();
const engine = new WorkflowEngine(store);

// Or in-memory store for unit tests:
const memoryEngine = new WorkflowEngine(new MemoryWorkflowStore());
```
:::

## Running on Several Servers

Any number of servers can share one database store, and all of them can call `resumeDueTimers()`:

- **One server runs a workflow at a time.** It holds a lease of 60 seconds and renews it, so a step may take longer than that. `resume(...)` in Java and `run(...)` in TypeScript return the current state if another server is running the workflow.
- **Signals are not lost.** A signal that arrives while a server is running the workflow reaches that run.
- **Work is taken over.** If a server stops while running a workflow, the next `resumeDueTimers()` after its lease ends continues from the last completed step. Schedule that call even if you use no timers.
- **A cancelled workflow stops** after its current step (Java).

Leases compare the clocks of your servers, so keep them in sync.

`ensureTable()` adds the columns this needs to a table from an older version. Stop servers with the older version first, because they save without checking for others. A `WorkflowStore` of your own must now refuse to save over a newer version, and answer whether it saved.

## Defining & Running Workflows

In Java, register named workflows on `WorkflowEngine` (or the `Workflows` static facade) with an input class and handler, then launch instances via `Workflows.start(name, input)`. In TypeScript, pass the workflow definition directly to `engine.run(name, input, definition, workflowId?)` — re-running with the same `workflowId` replays memoized steps or returns the cached final output if already `"completed"`.

:::tabs
```java Java 27
import dev.tarva.workflow.WorkflowInstance;
import dev.tarva.workflow.WorkflowStatus;
import dev.tarva.workflow.Workflows;

public record OrderInput(String orderId, long amountCents) {}
public record ChargeReceipt(String chargeId) {}

Workflows.register("order-fulfillment", OrderInput.class, (ctx, input) -> {
    // Typed memoized step (executes once; replays from store on resume)
    ChargeReceipt receipt = ctx.step(
        "charge-card",
        ChargeReceipt.class,
        () -> billing.charge(input.orderId(), input.amountCents())
    );

    // Step with built-in inline retries (up to 3 attempts)
    String trackingId = ctx.step(
        "create-shipment",
        String.class,
        3,
        () -> shipping.dispatch(input.orderId(), receipt.chargeId())
    );

    // Void side-effect step
    ctx.step("send-confirmation", () -> mailer.sendOrderShipped(input.orderId(), trackingId));

    return trackingId;
});

WorkflowInstance instance = Workflows.start("order-fulfillment", new OrderInput("ord_42", 4900));
if (instance.status() == WorkflowStatus.COMPLETED) {
    String trackingId = Workflows.output(instance.id(), String.class);
}
```
```ts TypeScript
interface OrderInput {
  readonly orderId: string;
  readonly amountCents: number;
}

const workflowId = `wf-order-${order.id}`;

const { id, output, state } = await engine.run<OrderInput, string>(
  "order-fulfillment",
  { orderId: order.id, amountCents: 4900 },
  async (ctx, input) => {
    const receipt = await ctx.step("charge-card", () =>
      billing.charge(input.orderId, input.amountCents),
    );
    const trackingId = await ctx.step("create-shipment", () =>
      shipping.dispatch(input.orderId, receipt.chargeId),
    );
    await ctx.step("send-confirmation", () =>
      mailer.sendOrderShipped(input.orderId, trackingId),
    );
    return trackingId;
  },
  workflowId,
);
```
:::

:::warning Deterministic Step Names & Pure Control Flow
Always give each `ctx.step(...)` a unique, stable name within the workflow, and place non-deterministic operations (API calls, random IDs, database mutations) inside `ctx.step(...)` rather than bare handler code. In Java, read timestamps via `ctx.now()` instead of `Instant.now()` so replay uses the workflow engine's injected clock.
:::

## Durable Timers (`sleep`) & External Signals (`awaitSignal`)

Both Java and TypeScript `WorkflowContext` support long-running durable suspension without holding threads or memory:

- **`ctx.sleep(...)`**: Persists a wake timestamp (`wakeAt`) on first execution and suspends the workflow (`WAITING` in Java, `"waiting_timer"` in TypeScript). Once the clock reaches `wakeAt`, calling `Workflows.resumeDueTimers()` / `engine.resumeDueTimers()` resumes every due workflow right past `sleep(...)`.
- **`ctx.awaitSignal(...)`**: Suspends the workflow waiting on a named external signal (`WAITING` in Java, `"waiting_signal"` in TypeScript). Delivering the signal via `Workflows.signal(workflowId, signalName, payload)` / `engine.signal(workflowId, signalName, payload)` persists (or buffers) the payload and resumes the workflow immediately.
- **Per-step retries:** Both runtimes support inline per-step retry attempts (`ctx.step("name", Type.class, 3, ...)` in Java; `ctx.step("name", fn, { tries: 3, backoffMs: 100 })` in TypeScript).

:::tabs
```java Java 27
public record ApprovalDecision(boolean approved, String reviewer) {}

Workflows.register("expense-approval", String.class, (ctx, expenseId) -> {
    ctx.step("notify-manager", () -> notifyManager(expenseId));

    // Wait durably for an HTTP webhook or admin action to deliver "manager-decision":
    ApprovalDecision decision = ctx.awaitSignal("manager-decision", ApprovalDecision.class);
    if (!decision.approved()) {
        ctx.step("mark-rejected", () -> expenses.reject(expenseId, decision.reviewer()));
        return "rejected";
    }

    // Wait 24 hours before issuing payout (zero threads held while waiting):
    ctx.sleep("cooling-period", Duration.ofHours(24));

    ctx.step("issue-payout", () -> payouts.send(expenseId));
    return "paid";
});

// Start workflow -> suspends in WAITING (waitingForSignal = "manager-decision"):
WorkflowInstance wf = Workflows.start("expense-approval", "exp_99");

// Later, when the manager clicks Approve in an HTTP handler:
WorkflowInstance afterApproval = Workflows.signal(
    wf.id(), "manager-decision", new ApprovalDecision(true, "alice@example.com")
); // now WAITING with wakeAt = now + 24h

// Wake due timers, and take over from servers that stopped, every minute:
schedule.call("workflow-timers", Workflows::resumeDueTimers).everyMinute().onOneServer();
```
```ts TypeScript
interface ApprovalDecision {
  readonly approved: boolean;
  readonly reviewer: string;
}

const expenseApproval = async (ctx: WorkflowContext, expenseId: string) => {
  await ctx.step("notify-manager", () => notifyManager(expenseId), { tries: 3 });

  // Wait durably for an external signal:
  const decision = await ctx.awaitSignal<ApprovalDecision>("manager-decision");
  if (!decision.approved) {
    await ctx.step("mark-rejected", () => expenses.reject(expenseId, decision.reviewer));
    return "rejected";
  }

  // Wait 24 hours before issuing payout (persists wakeAt without holding memory):
  await ctx.sleep(24 * 60 * 60 * 1000, "cooling-period");

  await ctx.step("issue-payout", () => payouts.send(expenseId));
  return "paid";
};

// Register it on every server, so that timers and signals can resume it there:
engine.register("expense-approval", expenseApproval);

// Start workflow -> suspends waiting for signal:
const wf = await engine.run("expense-approval", "exp_99", expenseApproval);

// Deliver signal from an HTTP handler:
await engine.signal(wf.id, "manager-decision", { approved: true, reviewer: "alice@example.com" });

// Wake due timers, and take over from servers that stopped, every minute:
scheduler.task("workflow-timers", () => engine.resumeDueTimers()).everyMinute().onOneServer();
```
:::

## Error Handling, Resumption & Cancellation

When a step fails after exhausting attempts, the workflow transitions to `FAILED` (`"failed"` in TypeScript) while preserving all previously completed steps. Once the transient outage is resolved, resume the workflow without re-running completed steps:

:::tabs
```java Java 27
// Java returns a WorkflowInstance with status == FAILED and error populated (does not throw):
WorkflowInstance failed = Workflows.start("order-fulfillment", input);
if (failed.status() == WorkflowStatus.FAILED) {
    log.warn("Workflow {} failed: {}", failed.id(), failed.error());
}

// Later, resume from the failed step — earlier completed steps are replayed from the store:
WorkflowInstance recovered = Workflows.resume(failed.id());

// Inspect or cancel an in-flight workflow:
WorkflowInstance current = Workflows.find(failed.id());
WorkflowInstance cancelled = Workflows.cancel(failed.id()); // status == CANCELLED
```
```ts TypeScript
// TypeScript persists status = "failed" and rethrows the error:
try {
  await engine.run("order-fulfillment", input, definition, workflowId);
} catch (err) {
  console.warn("Workflow failed, will retry:", err);
}

// Re-run with the same workflowId — previously completed steps replay without re-executing:
const recovered = await engine.run("order-fulfillment", input, definition, workflowId);
```
:::

### Workflow Lifecycle States

| Status | Java `WorkflowStatus` | TypeScript `WorkflowStatus` | Meaning |
| --- | --- | --- | --- |
| Running | `RUNNING` | `"running"` | Actively executing steps |
| Waiting | `WAITING` | `"waiting_timer"` / `"waiting_signal"` | Suspended on `sleep(...)` or `awaitSignal(...)` |
| Completed | `COMPLETED` | `"completed"` | Returned output persisted; further resumes are no-ops |
| Failed | `FAILED` | `"failed"` | Step threw an error; completed steps kept for retry |
| Cancelled | `CANCELLED` | — | Manually terminated via `Workflows.cancel(id)` |

## Testing Workflows

Test crash recovery, retries, signals, and multi-day durable timers in milliseconds using `MemoryWorkflowStore` and fake clocks:

:::tabs
```java Java 27
import dev.tarva.testing.MutableClock;
import dev.tarva.workflow.WorkflowInstance;
import dev.tarva.workflow.WorkflowStatus;
import dev.tarva.workflow.Workflows;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

MutableClock clock = MutableClock.startingAtEpochOf2026();
Application app = Application.configure(env)
    .withClock(clock)
    .withServices(WorkflowEngine.KEY, WorkflowEngine::boot)
    .build();

AtomicInteger chargeCount = new AtomicInteger();

app.run(() -> {
    Workflows.register("retry-demo", String.class, (ctx, orderId) -> {
        String chargeId = ctx.step("charge", String.class, () -> {
            chargeCount.incrementAndGet();
            return "ch_" + orderId;
        });
        ctx.sleep("cooling", Duration.ofHours(24));
        return chargeId + ":shipped";
    });

    WorkflowInstance wf = Workflows.start("retry-demo", "42");
    assertThat(wf.status()).isEqualTo(WorkflowStatus.WAITING);
    assertThat(chargeCount.get()).isEqualTo(1);

    // Advance past the 24-hour timer and resume due timers:
    clock.travel(Duration.ofHours(25));
    assertThat(Workflows.resumeDueTimers()).isEqualTo(1);

    // Charge step was replayed from store, NOT executed a second time:
    assertThat(chargeCount.get()).isEqualTo(1);
    assertThat(Workflows.find(wf.id()).status()).isEqualTo(WorkflowStatus.COMPLETED);
    assertThat(Workflows.output(wf.id(), String.class)).isEqualTo("ch_42:shipped");
});
```
```ts TypeScript
import { MemoryWorkflowStore, WorkflowEngine } from "@tarvajs/async";

const engine = new WorkflowEngine(new MemoryWorkflowStore());
let charges = 0;
let failShipment = true;

const definition = async (ctx: WorkflowContext, orderId: string) => {
  const chargeId = await ctx.step("charge", () => {
    charges++;
    return `ch_${orderId}`;
  });
  return ctx.step("ship", () => {
    if (failShipment) throw new Error("Carrier timeout");
    return `${chargeId}:shipped`;
  });
};

// First attempt fails at step 2:
await expect(engine.run("fulfill", "42", definition, "wf-42")).rejects.toThrow("Carrier timeout");
expect(charges).toBe(1);

// Second attempt replays step 1 and completes step 2 without double-charging:
failShipment = false;
const result = await engine.run("fulfill", "42", definition, "wf-42");
expect(charges).toBe(1);
expect(result.output).toBe("ch_42:shipped");
```
:::
