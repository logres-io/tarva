---
title: Optimistic Locking
lead: Prevent silent lost updates automatically with @Version / versionColumn, HTTP 409 Conflict, automatic retry helpers, and ETag / If-Match (412).
---

## Automated Version Checking

Declare a `version` column in your migration (`t.version()`) and mark `@Version` (Java) or `versionColumn: "version"` (TypeScript). Every update automatically generates:

```sql
UPDATE "authors"
SET "name" = ?, "version" = ?
WHERE "id" = ? AND "version" = ?
```

If another request modified or deleted the row concurrently (`affectedRows === 0`), Seroni throws **`OptimisticLockException`**, which renders directly as HTTP **`409 Conflict`**.

:::tabs
```java Java 27
// Automatic conflict detection (409) & HTTP ETag / If-Match (412):
Author author = Models.findOrFail(Author.class, id);
OptimisticLock.checkIfMatch(request, author.version());
Author updated = Models.update(author, Values.of(Author_.NAME, form.name()));
return OptimisticLock.withEtag(Response.json(updated), updated.version());

// Or retry automatically on concurrent contention:
Author saved = Models.updateWithRetry(Author.class, id, current ->
    Values.of(Author_.BALANCE, current.balance() - 100));
```
```ts TypeScript
// Automatic conflict detection (409) & HTTP ETag / If-Match (412):
const author = await Authors.findOrFail(id);
OptimisticLock.checkIfMatch(req, author.version);
const updated = await Authors.update(author, { name: body.name });
return OptimisticLock.withEtag(SeroniResponse.json(updated), updated.version);

// Or retry automatically on concurrent contention:
const saved = await Authors.updateWithRetry(id, (curr) => ({
  balance: curr.balance - 100,
}));
```
:::
