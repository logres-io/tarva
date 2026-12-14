---
title: Eloquent / Models
lead: Immutable record-based models with compile-time column metadata, soft deletes, timestamps, and lifecycle observers.
---

## Defining Immutable Models

Seroni models are immutable value records (`@Model` in Java 27; `defineModel<T>` in TypeScript). Updates return a freshly reloaded record rather than mutating shared state.

:::tabs
```java Java 27
@Model
@SoftDeletes
public record Author(
    long id,
    String name,
    String email,
    @Version long version,
    @Nullable Instant createdAt,
    @Nullable Instant updatedAt,
    @Nullable Instant deletedAt) {}

Author ada = Models.create(Author.class, Values.of(
    Author_.NAME, "Ada Lovelace",
    Author_.EMAIL, "ada@seroni.dev"));
```
```ts TypeScript
const Authors = defineModel<Author>({
  table: "authors",
  versionColumn: "version",
  softDeletes: true,
  timestamps: true,
});

const ada = await Authors.create({ name: "Ada Lovelace", email: "ada@seroni.dev" });
```
:::

## Soft Deletes

Enabled models automatically filter out rows where `deleted_at IS NOT NULL`. Query deleted rows explicitly with `withTrashed()`, `onlyTrashed()`, `restore(id)`, and `forceDelete(id)`.
