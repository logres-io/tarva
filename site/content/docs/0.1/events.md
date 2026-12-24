---
title: Events
lead: Decouple domain workflows with typed events, polymorphic interface listeners, transaction-safe AfterCommit delivery, background virtual-thread dispatch, and scoped test fakes.
---

## Defining & Registering Listeners

Tarva provides an in-process event dispatcher in both Java 27 (`EventDispatcher` + `Events` static facade) and TypeScript (`EventBus`).

In Java, events are plain immutable records or classes, and listeners are registered on `EventDispatcher.builder()` during application boot. Listeners can target concrete classes, shared interfaces (such as `DomainEvent`), or `Object.class` to observe every dispatched event.

In TypeScript, events are identified by string event names (including wildcard patterns like `"order.*"` or `"*"`) with typed payloads via `EventBus#listen<T>(eventName, listener, opts?)`.

:::tabs
```java Java 27
import dev.tarva.event.EventDispatcher;
import dev.tarva.event.Events;
import dev.tarva.foundation.Application;

public sealed interface DomainEvent permits OrderPlaced, OrderRefunded {}
public record OrderPlaced(long orderId, long userId, long totalCents) implements DomainEvent {}
public record OrderRefunded(long orderId, String reason) implements DomainEvent {}

Application app = Application.configure(env)
    .withServices(EventDispatcher.KEY, EventDispatcher.builder()
        // Concrete event listener
        .listen(OrderPlaced.class, event -> sendReceipt(event.orderId()))
        .listen(OrderPlaced.class, event -> updateAnalytics(event.userId(), event.totalCents()))
        // Interface / wildcard listener matching any DomainEvent (or Object.class for all events)
        .listen(DomainEvent.class, event -> auditLog.record(event))
        .boot())
    .build();
```
```ts TypeScript
import { EventBus } from "@tarvajs/async";

interface OrderPlaced {
  readonly orderId: number;
  readonly userId: number;
  readonly totalCents: number;
}

const events = new EventBus();

events
  .listen<OrderPlaced>("order.placed", async (event) => {
    await sendReceipt(event.orderId);
  })
  .listen<OrderPlaced>("order.placed", async (event) => {
    await updateAnalytics(event.userId, event.totalCents);
  })
  // Wildcard listener matching any "order.*" event (or "*" for all events):
  .listen("order.*", async (payload, eventName) => {
    await auditLog.record(eventName, payload);
  });
```
:::

Listeners run in registration order. Outside a database transaction, synchronous listeners execute immediately and any uncaught exception stops the remaining listeners and propagates to the caller.

## Dispatching Events

Use `Events.dispatch(...)` in Java or `events.dispatch(...)` in TypeScript. In Java, you can also offload listeners onto a background virtual thread with `Events.dispatchInBackground(...)` (which still respects transaction commit boundaries).

:::tabs
```java Java 27
import dev.tarva.event.Events;

// Synchronous dispatch (or after-commit if inside a DB transaction)
Events.dispatch(new OrderPlaced(order.id(), order.userId(), order.totalCents()));

// Non-blocking background virtual-thread dispatch (after commit if inside a DB transaction)
Events.dispatchInBackground(new OrderPlaced(order.id(), order.userId(), order.totalCents()));
```
```ts TypeScript
await events.dispatch("order.placed", {
  orderId: order.id,
  userId: order.userId,
  totalCents: order.totalCents,
});
```
:::

### Offloading Expensive Listeners to a Queue

For listeners that perform slow I/O, call third-party APIs, or need automatic retries across restarts, dispatch a queued job directly from the listener (see [Queues & Jobs](../queues/)):

:::tabs
```java Java 27
EventDispatcher.builder()
    .listen(OrderPlaced.class, event -> Queue.dispatch(new SendOrderReceipt(event.orderId())))
    .boot();
```
```ts TypeScript
events.listen<OrderPlaced>(
  "order.placed",
  async (event) => {
    await queue.dispatch(SendOrderReceipt, { orderId: event.orderId });
  },
  { afterCommit: true },
);
```
:::

## Transactional Events (`AfterCommit`)

Dispatching an event inside a database transaction carries two classic bugs: listeners can read uncommitted data from another connection, or side effects (emails, webhooks, cache invalidation) can fire even when the transaction rolls back.

Tarva solves this with built-in `AfterCommit` transaction awareness:

- **Java 27**: Regular `.listen(...)` listeners **automatically defer** until the outermost `DB.transaction(...)` commits and are silently discarded on rollback. To opt out for a specific listener (such as an in-transaction validator or audit hook), register it with `.listenAtDispatch(...)` or mark the event record with `implements AtDispatchEvent`.
- **TypeScript**: Pass `{ afterCommit: true }` to `events.listen(...)` to defer execution via `DB.afterCommit(...)` until the enclosing transaction commits (or run immediately when no transaction is active).

:::tabs
```java Java 27
import dev.tarva.database.DB;
import dev.tarva.event.AtDispatchEvent;
import dev.tarva.event.EventDispatcher;
import dev.tarva.event.Events;

// Marker interface for events that must fire immediately even inside a transaction:
public record InventoryReserved(long skuId, int qty) implements AtDispatchEvent {}

EventDispatcher.builder()
    // Deferred until commit when dispatched inside DB.transaction(...)
    .listen(OrderPlaced.class, event -> sendReceipt(event.orderId()))
    // Runs immediately at dispatch time even inside DB.transaction(...)
    .listenAtDispatch(OrderPlaced.class, event -> validateInventory(event.orderId()))
    .boot();

DB.transaction(() -> {
    Order order = Models.create(Order.class, attrs);
    Events.dispatch(new OrderPlaced(order.id(), order.userId(), order.totalCents()));
    // If anything throws here, OrderPlaced's regular listeners never run.
});
```
```ts TypeScript
import { EventBus } from "@tarvajs/async";
import { DB } from "@tarvajs/database";

const events = new EventBus();

// Runs immediately even inside a transaction:
events.listen<OrderPlaced>("order.placed", (e) => validateInventory(e.orderId));

// Deferred until the enclosing DB.transaction(...) commits; discarded on rollback:
events.listen<OrderPlaced>(
  "order.placed",
  (e) => sendReceipt(e.orderId),
  { afterCommit: true },
);

await DB.transaction(async () => {
  const order = await Orders.create(attrs);
  await events.dispatch("order.placed", {
    orderId: order.id,
    userId: order.userId,
    totalCents: order.totalCents,
  });
});
```
:::

When a deferred after-commit or background listener throws in Java, the error is logged with structured metadata (`event` class name and cause) rather than rolling back an already-committed transaction.

## Testing with `EventFake`

Replace real listener execution with `EventFake` to assert which events were dispatched without triggering downstream side effects.

In Java, `EventFake` is scoped per `Application` instance and implements `AutoCloseable` (restoring real listeners automatically when closed), supports partial faking via `EventFake.only(...)` and `EventFake.except(...)`, and honors `AfterCommit` so rolled-back transactions do not record fake events.

In TypeScript, `EventFake` extends `EventBus` and supports full or partial faking via `new EventFake()`, `EventFake.only("order.placed")`, and `EventFake.except("audit.logged")`.

:::tabs
```java Java 27
import dev.tarva.event.EventFake;
import dev.tarva.testing.TestClient;

try (EventFake events = EventFake.on(app)) {
    TestClient.of(app)
        .postJson("/api/orders", Map.of("sku", "pro-plan", "qty", 1))
        .assertStatus(201);

    events.assertDispatched(OrderPlaced.class);
    events.assertDispatched(OrderPlaced.class, e -> e.totalCents() == 4900);
    events.assertDispatchedTimes(OrderPlaced.class, 1);
    events.assertNotDispatched(OrderRefunded.class);
    events.assertNotDispatched(OrderPlaced.class, e -> e.totalCents() == 0);

    // Inspect all recorded payloads directly:
    List<OrderPlaced> placed = events.dispatched(OrderPlaced.class);
}

// Fake only specific events (all others still run their real listeners):
try (EventFake events = EventFake.only(app, OrderPlaced.class)) {
    // ...
}

// Fake everything except specific events:
try (EventFake events = EventFake.except(app, InventoryReserved.class)) {
    // ...
}

// Verify zero events were dispatched:
try (EventFake events = EventFake.on(app)) {
    // ...
    events.assertNothingDispatched();
}
```
```ts TypeScript
import { EventFake } from "@tarvajs/async";

// Fake all events:
const events = new EventFake();

await events.dispatch("order.placed", { orderId: 42, userId: 7, totalCents: 4900 });

events.assertDispatched("order.placed");
events.assertDispatched("order.placed", (p) => (p as OrderPlaced).totalCents === 4900);
events.assertDispatched("order.placed", 1); // count shorthand
events.assertDispatchedTimes("order.placed", 1);
events.assertNotDispatched("order.refunded");
events.assertNotDispatched("order.placed", (p) => (p as OrderPlaced).orderId === 999);

// Inspect recorded payloads directly or reset between test cases:
const placed = events.dispatchedFor<OrderPlaced>("order.placed");
events.reset();
events.assertNothingDispatched();

// Partial faking — fake only "order.placed", or everything except "audit.logged":
const partial = EventFake.only("order.placed");
const most = EventFake.except("audit.logged");
partial.listen("audit.logged", (p) => recordAudit(p));
```
:::
