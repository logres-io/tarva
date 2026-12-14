---
title: Events
lead: Decouple domain workflows with typed events and transaction-safe AfterCommit delivery.
---

## Dispatching & Listening

Events can fire synchronously or defer automatically until the enclosing `DB.transaction(...)` commits (preventing listeners from observing uncommitted rows or firing after a rollback!):

:::tabs
```java Java 27
Events.listen(OrderPlaced.class, event -> sendReceipt(event.orderId()));

DB.transaction(() -> {
    Order order = Models.create(Order.class, attrs);
    Events.dispatchAfterCommit(new OrderPlaced(order.id()));
});
```
```ts TypeScript
const events = new EventBus();
events.listen<{ orderId: number }>(
  "order.placed",
  (e) => sendReceipt(e.orderId),
  { afterCommit: true },
);

await DB.transaction(async () => {
  const order = await Orders.create(attrs);
  await events.dispatch("order.placed", { orderId: order.id });
});
```
:::
