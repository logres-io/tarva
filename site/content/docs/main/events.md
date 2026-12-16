---
title: Events
lead: Decouple domain workflows with typed events and transaction-safe AfterCommit delivery.
---

## Dispatching & Listening

Events can fire synchronously or defer automatically until the enclosing `DB.transaction(...)` commits (preventing listeners from observing uncommitted rows or firing after a rollback). In Java, register listeners on `EventDispatcher.builder()` during application boot — inside a database transaction, regular listeners automatically wait until commit (use `listenAtDispatch(...)` to run immediately).

:::tabs
```java Java 27
var app = Application.configure(env)
    .withServices(EventDispatcher.KEY, EventDispatcher.builder()
        .listen(OrderPlaced.class, event -> sendReceipt(event.orderId()))
        .boot())
    .build();

// Inside a request or service:
DB.transaction(() -> {
    Order order = Models.create(Order.class, attrs);
    Events.dispatch(new OrderPlaced(order.id())); // deferred until commit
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
