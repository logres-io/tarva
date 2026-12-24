---
title: Models & ORM
lead: Immutable record-based models with compile-time column metadata, hydration and casts, timestamps, soft deletes, global scopes, lifecycle observers, and secure JSON serialization.
---

## Defining Immutable Models

Tarva models are **immutable data records**, never mutable ActiveRecord objects with hidden dirty state or surprise lazy queries. Every write (`create`, `update`, `save`, `restore`) returns a new record instance.

- **Java 27 (`@Model` + `tarva-processor`):** Declare a top-level Java `record` annotated with `@Model`. At compile time, `tarva-processor` generates `<Name>_` (holding SQL column constants like `Post_.TITLE`, typed column descriptors like `Post_.title`, and a zero-reflection `ModelMeta<Post>` row mapper). Tables default to the snake_case plural of the record name (`BlogPost` → `blog_posts`), or pass `@Model(table = "custom_table")`.
- **TypeScript (`defineModel`):** Declare a TypeScript interface and pass a `ModelConfig<T>` to `defineModel<T>(...)` to obtain a typed `ModelRepository<T>`.

:::tabs
```java Java 27
import dev.tarva.database.Column;
import dev.tarva.database.model.DbDefault;
import dev.tarva.database.model.JsonColumn;
import dev.tarva.database.model.Model;
import dev.tarva.database.model.SoftDeletes;
import dev.tarva.database.model.Version;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@Model
@SoftDeletes
public record Post(
    long id,
    long userId,
    @Column("headline") String title,
    String body,
    @DbDefault int views,
    @JsonColumn List<String> tags,
    @Version long version,
    Instant createdAt,
    Instant updatedAt,
    @Nullable Instant deletedAt) {}
```
```ts TypeScript
import { defineModel, type SqlRow } from "@tarvajs/database";

export type Post = {
  readonly id: number;
  readonly user_id: number;
  readonly title: string;
  readonly body: string;
  readonly views: number;
  readonly published: boolean;
  readonly version: number;
  readonly created_at: string;
  readonly updated_at: string;
  readonly deleted_at: string | null;
};

export const Posts = defineModel<Post>({
  table: "posts",
  primaryKey: "id",
  versionColumn: "version",
  timestamps: true,
  softDeletes: true, // or a custom column name like "archived_at"
  hydrate: (row: SqlRow): Post => ({
    id: Number(row["id"]),
    user_id: Number(row["user_id"]),
    title: String(row["title"]),
    body: String(row["body"]),
    views: Number(row["views"] ?? 0),
    published: Boolean(row["published"]),
    version: Number(row["version"]),
    created_at: String(row["created_at"]),
    updated_at: String(row["updated_at"]),
    deleted_at: row["deleted_at"] == null ? null : String(row["deleted_at"]),
  }),
});
```
:::

### Primary Keys: Auto-Increment, UUID v7 & ULID

In Java, every `@Model` record requires an `id` component:
- `long id` — auto-increment primary key assigned by the database.
- `UUID id` — client-assigned time-ordered **UUID v7** generated automatically via `UuidV7.next(db.clock())` on `Models.create` (unless explicitly provided).
- `@UlidKey String id` — client-assigned 26-character Crockford Base32 **ULID** generated automatically via `Str.ulid(db.clock())` on `Models.create`.

In TypeScript, `primaryKey` defaults to `"id"`. If `attributes[primaryKey]` is provided on `create(...)`, Tarva inserts it directly; otherwise it calls `insertGetId(...)`.

## Creating, Reading, Updating & Deleting

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.model.Models;
import java.util.List;

// Create (validates required columns & types before executing SQL):
Post post = Models.create(Post.class, Values.of(
    Post_.USER_ID, userId,
    Post_.HEADLINE, "Introducing Tarva",
    Post_.BODY, "Write once in Java 27 or TypeScript.",
    Post_.TAGS, List.of("java", "tarva")));

// Create or update directly from a validated @Input(fills = Post.class) form record:
Post fromForm = Models.create(Post.class, validatedForm, Values.of(Post_.USER_ID, user.id()));
Post patched  = Models.update(post, validatedPatchForm);

// Partial updates with Sometimes<T> fields via Values.ofPresent(...):
Post updated = Models.update(post, Values.ofPresent(
    Post_.HEADLINE, form.title(),
    Post_.BODY, form.body()));

// Read by ID, route parameter, or batch IDs (chunked by 1,000):
Post found    = Models.find(Post.class, post.id());          // throws NotFoundException (404)
List<Post> many = Models.findMany(Post.class, List.of(1L, 2L, 3L));
Post fromRoute = Models.fromRoute(Post.class, "post");       // parses /posts/{post}
Post bySlug   = Models.fromRouteBy(Post.class, "slug", Post_.SLUG);
Post fresh    = Models.refresh(post);                        // reloads from DB

// Convenience upserts, atomic counters, cloning, and bulk writes:
Post existing = Models.firstOrCreate(Post.class, Values.of(Post_.SLUG, "welcome"), Values.of(Post_.TITLE, "Welcome"));
Post upserted = Models.updateOrCreate(Post.class, Values.of(Post_.SLUG, "welcome"), Values.of(Post_.TITLE, "Hello"));
Post bumped   = Models.increment(post, Post_.VIEWS);         // also decrement(post, col, amount)
Post clone    = Models.replicate(post, Values.of(Post_.HEADLINE, "Copy of " + post.title()));
int inserted  = Models.insertMany(Post.class, rows);         // bulk inserts in chunks of 500 (no observers)
Models.upsert(Post.class, rows, List.of(Post_.SLUG), List.of(Post_.HEADLINE));

// Delete, force-delete, restore, and destroy by IDs:
Models.delete(post);
Models.destroy(Post.class, 1L, 2L, 3L);
```
```ts TypeScript
// Create single or multiple records:
const post = await Posts.create({
  user_id: userId,
  title: "Introducing Tarva",
  body: "Write once in Java 27 or TypeScript.",
  views: 0,
  published: true,
});
const batch = await Posts.createMany([
  { user_id: userId, title: "Part 1", body: "..." },
  { user_id: userId, title: "Part 2", body: "..." },
]);

// Read records:
const all   = await Posts.all();
const maybe = await Posts.find(post.id);        // Post | undefined
const exact = await Posts.findOrFail(post.id);  // throws HTTP 404 when absent

// Update (returns a new hydrated record; automatically bumps updated_at & version):
const updated = await Posts.update(post, { title: "Tarva 1.0" });

// Upsert and clone (omits primary key, version, timestamps, and deleted_at):
await Posts.upsert({ id: post.id, title: "Updated" }, ["id"], ["title"]);
const clone = await Posts.replicate(post, { title: "Copy" });

// Delete (soft-deletes when softDeletes is enabled):
await Posts.delete(post);      // accepts a record or an ID
await Posts.delete(post.id);
```
:::

:::tip Mass-Assignment Protection
Because Java models are updated with explicit `Values.of(...)`, `Values.ofPresent(...)`, or compile-time-checked `@Input(fills = Post.class)` records (where `@Fill(skip = true)` excludes sensitive fields), untrusted request payloads can never silently overwrite primary keys, `created_at`, or `@Version` columns. Both Java (`Models.update`) and TypeScript (`repo.update`) refuse or ignore primary-key and version-column mutations in patches.
:::

## Type-Safe Model Queries & Casts

### Java Typed Columns, Predicates & Built-In Casts

In Java, `tarva-processor` generates both SQL column string constants (`Post_.TITLE`) and **typed column descriptors** (`Post_.title`, `Post_.views`, `Post_.publishedAt`) on `<Model>_`:

- `TypedColumn<M, T>`: `eq`, `ne`, `lt`, `le`, `gt`, `ge` (against values or another column of the same type), `in`, `notIn`, `between`, `isNull`, `isNotNull`, `asc`, `desc`, `set`, `incrementBy`.
- `StringColumn<M>`: adds `like`, `notLike`, `likeCaseSensitive`, `startsWith`, `endsWith`, `contains` (automatically escaping `%` and `_`).
- `TemporalColumn<M>`: for `Instant` columns, adds SARGable UTC clock predicates `isPast()`, `isFuture()`, `isToday()`, `isBeforeToday()`, `isAfterToday()`.
- `EncryptedColumn<M>`: for `Encrypted<T>` and `PasswordHash` columns, intentionally exposes **only** `isNull()` and `isNotNull()` so filtering on ciphertext fails at compile time.

```java Java 27
List<Post> recent = Models.query(Post.class)
    .where(Post_.title.contains("Tarva")
        .and(Post_.views.ge(100))
        .and(Post_.createdAt.isToday()))
    .orderBy(Post_.views.desc())
    .get();

// Type-checked bulk update with relative increments:
Models.query(Post.class)
    .where(Post_.userId.eq(userId))
    .update(Post_.views.incrementBy(1), Post_.title.set("Archived"));
```

Java models also support rich column casts automatically at compile time:
- **`@JsonColumn`:** Transparently serializes/deserializes any Jackson-supported DTO, `List<T>`, or `Map<String, T>` via `dev.tarva.json.Json`.
- **`Encrypted<T>` & `PasswordHash`:** Transparently encrypts on write, decrypts on read, automatically detects when a value was encrypted with a rotated previous key (`needsReencrypt`), and omits the column from JSON output.
- **`@DbDefault`:** Omits the column from `INSERT` when not supplied in `Values`, then reloads the row so database defaults appear on the returned record.
- **`Enum`:** Persisted by `Enum.name()` and mapped back automatically.

### TypeScript Hydration, Column Casts & Queries

In TypeScript, `repo.query()` returns a `ModelQuery<T>` (extending `QueryBuilder<T>`) pre-filtered for soft deletes (if enabled) with relationship existence filters (`has`, `doesntHave`, `whereHas`, `whereDoesntHave`, `whereRelation`).

Declare declarative column casts via `casts` in `defineModel` (including `"encrypted"`, `"hashed"`, or custom `{ get, set }` casts paired with `castOptions: { cipher: encrypter, hasher }`), and provide an optional `hydrate` function for custom driver-specific coercion (such as SQLite `0`/`1` booleans):

```ts TypeScript
export const Users = defineModel<User>({
  table: "users",
  timestamps: true,
  casts: {
    api_token: "encrypted",
    password: "hashed",
  },
  castOptions: { cipher: encrypter, hasher: Hasher },
});
```

## Timestamps & Soft Deletes

### Automatic Timestamps

- **Java:** Any `@Model` record declaring `Instant createdAt` and/or `Instant updatedAt` automatically stamps both on `create` and refreshes `updatedAt` on `update`, `save`, `increment`, `decrement`, `delete` (soft), and `restore`, using `db.clock()` truncated to `DB_TIME_PRECISION` (`micros` by default).
- **TypeScript:** Set `timestamps: true` in `defineModel` to automatically manage ISO-8601 `created_at` and `updated_at` strings using `Current.app().clock.now()` (or `new Date()` outside an app scope).

### Soft Deletes

:::tabs
```java Java 27
// Add @SoftDeletes (or @SoftDeletes(column = "archived_at")) + @Nullable Instant deletedAt:
Models.delete(post);                         // sets deleted_at = now (and updated_at = now)
boolean isTrashed = Models.trashed(post);    // true

// Default queries exclude soft-deleted rows automatically:
List<Post> active  = Models.query(Post.class).get();
List<Post> all     = Models.query(Post.class).withTrashed().get();
List<Post> deleted = Models.query(Post.class).onlyTrashed().get();

// Restore or permanently remove:
Post restored = Models.restore(post);        // clears deleted_at, refreshes updated_at
Models.forceDelete(post);                    // issues SQL DELETE
Models.forceDestroy(Post.class, 1L, 2L);     // permanently deletes by IDs
```
```ts TypeScript
// Enable softDeletes: true (defaults to "deleted_at") or softDeletes: "archived_at":
await Posts.delete(post);                    // sets deleted_at = nowIso()

// Query active, all, or trashed rows:
const active  = await Posts.query().get();
const all     = await Posts.withTrashed().get();
const deleted = await Posts.onlyTrashed().get();

// Restore or permanently remove:
await Posts.restore(post.id);                // sets deleted_at = null
await Posts.forceDelete(post.id);            // issues SQL DELETE
```
:::

## Local & Global Query Scopes

In Java, compose reusable local scopes with `.scope(UnaryOperator<ModelQuery<T>>)` and register database-scoped global scopes (such as multi-tenant isolation) with `Models.addGlobalScope(...)`.

```java Java 27
// Reusable local scope:
UnaryOperator<ModelQuery<Post>> published = q -> q.whereNotNull(Post_.PUBLISHED_AT);
List<Post> posts = Models.query(Post.class).scope(published).latest().get();

// Register a named global scope (applied to every ModelQuery and Models.find):
Models.addGlobalScope(Post.class, "tenant",
    q -> q.whereEq(Post_.TENANT_ID, TenantContext.currentId()));

// Bypass a specific global scope or all global scopes for admin/maintenance queries:
List<Post> crossTenant = Models.query(Post.class)
    .withoutGlobalScope("tenant")
    .get();
List<Post> unscoped = Models.query(Post.class)
    .withoutGlobalScopes()
    .get();

// Remove scopes programmatically:
Models.removeGlobalScope(Post.class, "tenant");
Models.clearGlobalScopes(Post.class);
```

In TypeScript, compose reusable query filters as plain helper functions over `QueryBuilder<T>` (for example `published(Posts.query())`).

## Lifecycle Observers, Hooks & Events

Hook into model writes for auditing, slug generation, cache invalidation, or search indexing. Both languages support suppressing hooks/events cleanly inside a scoped `withoutEvents(...)` block (useful for bulk imports and migrations).

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.model.ModelObserver;
import dev.tarva.database.model.Models;

// Register a typed ModelObserver on the active Database:
// Available hooks: creating, created, updating, updated, saving, saved,
//                  deleting, deleted, forceDeleting, forceDeleted, restoring, restored.
Models.observe(Post.class, new ModelObserver<>() {
    @Override
    public Values creating(Values values) {
        if (!values.has(Post_.SLUG)) {
            return values.with(Post_.SLUG, Str.slug((String) values.get(Post_.TITLE)));
        }
        return values;
    }

    @Override
    public void updated(Post previous, Post current) {
        SearchIndex.reindex(current);
    }
});

// When an EventDispatcher is bound, Models also dispatches typed ModelEvent records:
// ModelCreated<T>, ModelUpdated<T>, ModelDeleted<T>, ModelForceDeleted<T>, ModelRestored<T>.

// Suppress both observers and ModelEvents inside a scope:
Models.withoutEvents(() -> {
    Models.update(post, Values.of(Post_.VIEWS, 0));
});
```
```ts TypeScript
export const Posts = defineModel<Post>({
  table: "posts",
  timestamps: true,
  hooks: {
    creating(attributes) {
      if (!attributes["slug"] && typeof attributes["title"] === "string") {
        attributes["slug"] = attributes["title"].toLowerCase().replace(/\s+/g, "-");
      }
    },
    async created(record) {
      await SearchIndex.index(record);
    },
    updating(record, patch) {
      // Mutate `patch` before UPDATE runs, or throw to abort
    },
    updated(record) {},
    deleting(recordOrId) {},
    deleted(id) {},
  },
});

// Suppress hooks within an AsyncLocalStorage scope:
await Posts.withoutEvents(async () => {
  await Posts.update(post, { views: 0 });
});
```
:::

## JSON Serialization

In Java, opening a `Database` installs `ModelJsonModule` into Tarva's Jackson `Json` mapper automatically so every `@Model` record serializes via its generated `ModelMeta.writeJson(...)` with zero reflection:

- Column fields are written using their **snake_case** SQL column names (`null` values are written as `null`).
- **Secret columns (`Encrypted<T>` and `PasswordHash`) are automatically omitted** from JSON output—they can never leak accidentally in an API response.
- **Unloaded relationships, `@Count`, and aggregate components (`@Sum`, `@Avg`, `@Min`, `@Max`, `@Exists`) are omitted** when `null`, and included cleanly when loaded (including `[]` for a loaded empty to-many relationship).

In TypeScript, models are plain readonly objects serialized directly by `TarvaResponse.json(record)`—omit sensitive columns in a DTO projection or mapper before returning responses.
