---
title: Database Getting Started
lead: Configure SQLite, PostgreSQL 18, and MySQL 8.4 with ambient transactions, nested savepoints, read replicas, and named connections.
---

## Supported Dialects & Drivers

All three SQL dialects are live-tested across both stacks:
- **SQLite:** `sqlite-jdbc` (Java), built-in `node:sqlite` (Node 22.5+/26), native Zig `bun:sqlite` (Bun).
- **PostgreSQL 18:** Seroni's own virtual-thread JDBC pool OR non-blocking Vert.x 5 SQL (`seroni-database-vertx`) in Java; `postgres.js` (Node) and native Zig `Bun.SQL` (Bun).
- **MySQL 8.4:** JDBC pool (Java), `mysql2` (Node), and `Bun.SQL` (Bun).

## Transactions, Savepoints & `afterCommit`

Nested `DB.transaction(...)` calls automatically create and roll back SQL `SAVEPOINT`s. `DB.afterCommit(...)` defers callbacks until the outermost transaction commits.

:::tabs
```java Java 27
DB.transaction(() -> {
    Order order = Models.create(Order.class, attrs);
    DB.afterCommit(() -> Queue.dispatch(new SendReceipt(order.id())));
});

// Switch named connections cleanly:
DB.using("analytics", () -> DB.table("events").insert(Map.of("kind", "signup")));
```
```ts TypeScript
await DB.transaction(async () => {
  const order = await Orders.create(attrs);
  await DB.afterCommit(() => queue.dispatch(SendReceipt, { orderId: order.id }));
});

// Switch named connections cleanly:
await DB.using("analytics", () => DB.table("events").insert({ kind: "signup" }));
```
:::
