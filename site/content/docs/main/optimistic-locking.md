---
title: Optimistic Locking
lead: Prevent silent lost updates automatically with @Version / versionColumn, HTTP 409 Conflict, automatic retry helpers, and ETag / If-Match preconditions.
---

## Why Optimistic Locking?

When two users—or two background workers—load the same row and save changes concurrently, a plain `UPDATE ... WHERE id = ?` silently overwrites the first writer's changes. Pessimistic `SELECT ... FOR UPDATE` locks only work within a single short database transaction and cannot span an HTTP read-edit-submit cycle.

Tarva builds optimistic locking directly into the Schema Builder, ORM, and HTTP layer so stale writes are caught automatically without manual boilerplate.

## Enabling Optimistic Locking

### 1. Add a `version` Column in Your Migration

Both Java and TypeScript Blueprints include a `.version()` helper that creates a `BIGINT NOT NULL DEFAULT 1` column (named `"version"` by default, or pass a custom name):

:::tabs
```java Java 27
schema.create("accounts", table -> {
    table.id();
    table.string("owner");
    table.bigInteger("balance").defaultValue(0);
    table.version(); // BIGINT NOT NULL DEFAULT 1
    table.timestamps();
});
```
```ts TypeScript
await schema.create("accounts", (t) => {
  t.id();
  t.string("owner");
  t.bigInteger("balance").default(0);
  t.version(); // BIGINT NOT NULL DEFAULT 1
  t.timestamps();
});
```
:::

### 2. Mark the Version Field on Your Model

- **Java 27:** Annotate a non-nullable `long` or `int` component with `@Version`. A model may have at most one `@Version` column (and it cannot be `id`, `createdAt`, or `updatedAt`).
- **TypeScript:** Set `versionColumn: "version"` in `defineModel<T>({ ... })`.

:::tabs
```java Java 27
import dev.tarva.database.model.Model;
import dev.tarva.database.model.Version;
import java.time.Instant;

@Model
public record Account(
    long id,
    String owner,
    long balance,
    @Version long version,
    Instant createdAt,
    Instant updatedAt) {}
```
```ts TypeScript
import { defineModel } from "@tarvajs/database";

export type Account = {
  readonly id: number;
  readonly owner: string;
  readonly balance: number;
  readonly version: number;
  readonly created_at: string;
  readonly updated_at: string;
};

export const Accounts = defineModel<Account>({
  table: "accounts",
  versionColumn: "version",
  timestamps: true,
});
```
:::

## How Conflict Detection Works

1. **On `create`:** Tarva initializes the version column to `1` automatically.
2. **On `update` (and in Java, also `save`, `increment`, `decrement`, and `delete`):** Tarva appends `AND version = ?` with the record's current version and atomically sets `version = expectedVersion + 1`:

```sql
UPDATE "accounts"
SET "balance" = ?, "updated_at" = ?, "version" = ?
WHERE "id" = ? AND "version" = ?
```

3. **When 0 rows are affected:**
   - **Java:** Tarva checks whether the row still exists by primary key. If it exists with a newer version, it throws **`OptimisticLockException`** (which extends `HttpException` with status **`409 Conflict`**); if the row was deleted, it throws `NotFoundException` (`404`).
   - **TypeScript:** Tarva throws **`OptimisticLockException`** (which extends `HttpException` with status **`409 Conflict`**) carrying `table`, `id`, and `expectedVersion`.

Attempting to manually overwrite the version column in an update payload is rejected (Java throws `IllegalArgumentException`; TypeScript ignores the version key in the patch).

## Handling Conflicts & Retry Patterns

For server-side operations where re-reading the latest row and re-applying the business computation is safe (such as debiting a balance or claiming inventory), use `updateWithRetry` instead of bubbling `409 Conflict` to the caller.

:::tabs
```java Java 27
import dev.tarva.database.OptimisticLockException;
import dev.tarva.database.Values;
import dev.tarva.database.model.Models;

// Reload -> compute patch -> update, retrying up to 5 attempts on OptimisticLockException:
Account saved = Models.updateWithRetry(Account.class, accountId, 5, current ->
    Values.of(Account_.BALANCE, current.balance() - 100));

// Retry an arbitrary multi-step block (e.g. an entire transaction) on OptimisticLockException:
Account transferred = Models.retryOnConflict(5, () ->
    DB.transactionValue(() -> {
        Account fresh = Models.find(Account.class, accountId);
        if (fresh.balance() < amount) {
            throw new HttpException(422, "Insufficient funds");
        }
        return Models.update(fresh, Values.of(Account_.BALANCE, fresh.balance() - amount));
    }));

// Or catch OptimisticLockException explicitly in a handler:
try {
    return Response.json(Models.update(account, Values.of(Account_.OWNER, form.owner())));
} catch (OptimisticLockException e) {
    return Response.json(409, Map.of(
        "error", "conflict",
        "key", e.key(),
        "expected_version", e.expectedVersion()));
}
```
```ts TypeScript
import { OptimisticLockException } from "@tarvajs/database";
import { TarvaResponse } from "@tarvajs/core";

// Reload -> compute patch -> update, retrying up to maxAttempts (default 3):
const saved = await Accounts.updateWithRetry(
  accountId,
  (current) => ({ balance: current.balance - 100 }),
  5,
);

// Or catch OptimisticLockException explicitly:
try {
  const updated = await Accounts.update(account, { owner: body.owner });
  return TarvaResponse.json(updated);
} catch (err) {
  if (err instanceof OptimisticLockException) {
    return TarvaResponse.json(
      { error: "conflict", table: err.table, id: err.id, expected_version: err.expectedVersion },
      409,
    );
  }
  throw err;
}
```
:::

:::warning Keep `updateWithRetry` Mutators Pure & Side-Effect Free
Your `mutator` callback may run multiple times when contention occurs. Avoid sending emails, charging external APIs, or dispatching jobs inside the mutator—schedule side effects with `DB.afterCommit(...)` or after `updateWithRetry` succeeds.
:::

## HTTP `ETag` & `If-Match` Preconditions

To carry optimistic concurrency all the way to browser forms and REST clients, emit an `ETag` header on `GET` responses and validate the client's `If-Match` header on `PUT` / `PATCH` / `DELETE` requests before writing.

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.model.Models;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

// GET /accounts/{id} — emits ETag: W/"42-v3"
public Response show(Request req) {
    Account account = Models.fromRoute(Account.class, "id");
    return Models.withEtag(Response.json(account), account);
}

// PATCH /accounts/{id} — validates If-Match against current version
public Response update(Request req) {
    Account account = Models.fromRoute(Account.class, "id");
    UpdateAccount form = req.validate(UpdateAccount.class);
    Models.checkIfMatch(account, req); // throws OptimisticLockException (409) if stale
    Account updated = Models.update(account, Values.of(Account_.OWNER, form.owner()));
    return Models.withEtag(Response.json(updated), updated);
}
```
```ts TypeScript
import { TarvaResponse, type TarvaRequest } from "@tarvajs/core";
import { OptimisticLock } from "@tarvajs/database";

// GET /accounts/:id — emits ETag: "v3"
async function show(req: TarvaRequest) {
  const account = await Accounts.findOrFail(Number(req.param("id")));
  return OptimisticLock.withEtag(TarvaResponse.json(account), account.version);
}

// PATCH /accounts/:id — validates If-Match against current version
async function update(req: TarvaRequest) {
  const account = await Accounts.findOrFail(Number(req.param("id")));
  // Throws 412 Precondition Failed if stale; pass `true` as 3rd arg to require If-Match (428 if missing):
  OptimisticLock.checkIfMatch(req, account.version);
  const body = await req.json<{ owner: string }>();
  const updated = await Accounts.update(account, { owner: body.owner });
  return OptimisticLock.withEtag(TarvaResponse.json(updated), updated.version);
}
```
:::

:::note ETag & `If-Match` Interop Between Java and TypeScript
- **Java (`Models.etag` / `Models.withEtag` / `Models.checkIfMatch`):** Emits a weak ETag `W/"<id>-v<version>"`. `Models.checkIfMatch(model, request)` is a no-op if `If-Match` is absent or `*`, and throws `OptimisticLockException` (`409 Conflict`) if the header carries a stale or unparseable version.
- **TypeScript (`OptimisticLock.etag` / `OptimisticLock.withEtag` / `OptimisticLock.checkIfMatch`):** Emits `"v<version>"` (or weak `W/"<id>-v<version>"` when an ID is supplied for cross-stack interop). `OptimisticLock.checkIfMatch(req, currentVersion, requireHeader = false)` accepts both strong `"v<n>"` and weak `W/"<id>-v<n>"` comma-separated ETags, throws HTTP `412 Precondition Failed` on mismatch, and throws HTTP `428 Precondition Required` when `requireHeader` is `true` and `If-Match` is missing.
:::

## Testing Concurrent Conflicts

Simulating a stale write in unit tests is straightforward: load the same record twice (representing two concurrent requests), update the first copy, and assert that updating the stale second copy throws `OptimisticLockException`.

:::tabs
```java Java 27
@Test
void detects_concurrent_modification() {
    Account initial = Models.create(Account.class, Values.of(Account_.OWNER, "Ada", Account_.BALANCE, 1000L));
    assertEquals(1L, initial.version());

    Account copyA = Models.find(Account.class, initial.id());
    Account copyB = Models.find(Account.class, initial.id());

    // First writer succeeds and bumps version -> 2:
    Account updatedA = Models.update(copyA, Values.of(Account_.BALANCE, 900L));
    assertEquals(2L, updatedA.version());

    // Second writer holds version 1 and fails with 409 Conflict:
    OptimisticLockException err = assertThrows(
        OptimisticLockException.class,
        () -> Models.update(copyB, Values.of(Account_.BALANCE, 800L)));
    assertEquals(409, err.status());
    assertEquals(1L, err.expectedVersion());
}
```
```ts TypeScript
import { OptimisticLockException } from "@tarvajs/database";

const initial = await Accounts.create({ owner: "Ada", balance: 1000 });
const copyA = await Accounts.findOrFail(initial.id);
const copyB = await Accounts.findOrFail(initial.id);

// First writer succeeds and bumps version -> 2:
const updatedA = await Accounts.update(copyA, { balance: 900 });
expect(updatedA.version).toBe(2);

// Second writer holds version 1 and fails with OptimisticLockException (409):
await expect(Accounts.update(copyB, { balance: 800 })).rejects.toThrow(OptimisticLockException);
```
:::
