---
title: Durable Workflows
lead: Orchestrate multi-step sagas with automatic step memoization and idempotent crash recovery.
---

## Step-Memoized Execution

When a multi-step business workflow fails halfway (for example, payment succeeded in step 1, but the shipping carrier timed out in step 2), `WorkflowEngine` replays step 1's persisted result from `DatabaseWorkflowStore` without double-charging the card and resumes cleanly at step 2:

:::tabs
```java Java 27
WorkflowResult<String> res = Workflows.run("order-fulfillment", orderId, (ctx, id) -> {
    Receipt receipt = ctx.step("charge-card", () -> billing.charge(id));
    return ctx.step("create-shipment", () -> shipping.dispatch(receipt.id()));
});
```
```ts TypeScript
const engine = new WorkflowEngine(new DatabaseWorkflowStore(db));

const { output } = await engine.run(
  "order-fulfillment",
  { orderId: "42" },
  async (ctx, input) => {
    const receipt = await ctx.step("charge-card", () => billing.charge(input.orderId));
    return ctx.step("create-shipment", () => shipping.dispatch(receipt.id));
  },
  "wf-order-42",
);
```
:::
