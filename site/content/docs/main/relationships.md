---
title: Relationships & Eager Loading
lead: Define HasOne, HasMany, BelongsTo, BelongsToMany, HasThrough, and polymorphic relationships with zero N+1 lazy loading, nested eager loading, relation aggregates, and pivot helpers.
---

## No Hidden Lazy Loading (Zero N+1 by Design)

Tarva **never** lazy-loads relationships on property access. An unloaded relationship is simply `null` (Java) or absent from the object (TypeScript), making N+1 query bugs impossible by construction. You always load relationships explicitly in batched `IN (...)` queries—one query per relationship level, regardless of how many parent records you fetched.

## Defining Relationships

### One-to-One, One-to-Many & Inverse (`HasOne`, `HasMany`, `BelongsTo`)

- **Java 27:** Annotate `@Nullable` record components on your `@Model` record with `@HasOne`, `@HasMany`, or `@BelongsTo`. Foreign keys and local/owner keys are inferred automatically from snake_case conventions (for example `posts.user_id` → `users.id`) and can be overridden via annotation attributes.
- **TypeScript:** Declare a `relations` map inside `defineModel({ ..., relations: { ... } })`, passing a lazy `target: () => OtherRepo` thunk so circular model definitions work seamlessly.

:::tabs
```java Java 27
import dev.tarva.database.model.*;
import java.util.List;
import org.jspecify.annotations.Nullable;

@Model
public record User(
    long id,
    String name,
    @HasOne @Nullable Profile profile,             // profiles.user_id = users.id
    @HasMany @Nullable List<Post> posts,           // posts.user_id = users.id
    @Count("posts") @Nullable Integer postsCount,
    @Sum(relation = "posts", column = "views") @Nullable Long totalViews,
    @Exists("posts") @Nullable Boolean hasPosts) {}

@Model
public record Post(
    long id,
    long userId,
    String title,
    int views,
    @BelongsTo @Nullable User user,                // posts.user_id -> users.id
    @HasMany @Nullable List<Comment> comments,
    @BelongsToMany @Nullable List<Tag> tags) {}    // pivot table: post_tag(post_id, tag_id)
```
```ts TypeScript
import { defineModel, type ModelRepository } from "@tarvajs/database";

export const Users: ModelRepository<User> = defineModel<User>({
  table: "users",
  relations: {
    profile: { kind: "hasOne", target: () => Profiles, foreignKey: "user_id" },
    posts:   { kind: "hasMany", target: () => Posts, foreignKey: "user_id" },
  },
});

export const Posts: ModelRepository<Post> = defineModel<Post>({
  table: "posts",
  relations: {
    user:     { kind: "belongsTo", target: () => Users, foreignKey: "user_id" },
    comments: { kind: "hasMany", target: () => Comments, foreignKey: "post_id" },
    tags: {
      kind: "belongsToMany",
      target: () => Tags,
      pivotTable: "post_tag",
      foreignPivotKey: "post_id",
      relatedPivotKey: "tag_id",
      pivotColumns: ["assigned_by", "created_at"], // attached as `tag.pivot`
    },
  },
});
```
:::

### Many-to-Many (`BelongsToMany`)

In Java, `@BelongsToMany` infers the pivot table by joining both snake_case record names alphabetically (`Post` + `Tag` → `post_tag`) with `post_id` and `tag_id`. Customize any name via `@BelongsToMany(table = "article_tags", parentColumn = "article_id", relatedColumn = "tag_id", localKey = "id", relatedKey = "id")`.

## Eager Loading & Constrained Eager Loads

Load relationships upfront with `with(...)` (Java) or batch-load them onto already-fetched records—including nested dot-paths like `"comments.author"` and constrained queries—with `Models.load` / `Models.loadMany` / `Models.loadMissing` (Java) or `Repo.load(records, [...])` / `Repo.loadWith(records, ...)` (TypeScript).

:::tabs
```java Java 27
// Eager load multiple relations and nested dot paths (3 total queries, never N+1):
List<Post> posts = Models.query(Post.class)
    .with("user", "tags", "comments.author")
    .latest(Post_.CREATED_AT)
    .limit(20)
    .get();

// Constrained eager load (filter or order the loaded child records):
List<User> authors = Models.query(User.class)
    .withQuery("posts", q -> q
        .whereNotNull(Post_.PUBLISHED_AT)
        .orderByDesc(Post_.VIEWS))
    .get();

// Lazy-eager load onto models already in memory:
Post withUser = Models.load(post, "user", "tags");
List<Post> withComments = Models.loadMany(posts, "comments");

// Load only relationships that are still null (preserves already-loaded ones):
List<Post> filled = Models.loadManyMissing(posts, "user", "comments.author");
```
```ts TypeScript
// Fetch parent records, then batch-load relations including nested dot-paths:
const rawPosts = await Posts.query()
  .orderBy("created_at", "desc")
  .limit(20)
  .get();

const posts = await Posts.load(rawPosts, ["user", "tags", "comments.author"]);
// Each entry includes `post.user`, `post.tags` (with `tag.pivot`), and `post.comments` with `.author`.

// Constrained eager load (filter or order the loaded child records):
const authors = await Users.loadWith(rawUsers, {
  posts: (q) => q.whereNotNull("published_at").orderBy("views", "desc"),
});
```
:::

:::tip Verify Zero N+1 in Tests (Java)
Wrap any handler or service call in `DatabaseAssertions.assertQueryCount(expected, () -> ...)` or `assertMaxQueryCount(max, () -> ...)` to fail CI immediately if an N+1 query regression is introduced.
:::

## Counting & Aggregating Related Models

Compute related counts, sums, averages, minimums, maximums, and existence checks in batched `GROUP BY` queries without loading every child record into memory.

- **Java 27:** Declare `@Nullable` aggregate components on your `@Model` record (`@Count("posts")`, `@Sum(relation = "posts", column = "views")`, `@Avg(...)`, `@Min(...)`, `@Max(...)`, `@Exists("posts")`) and request them on `ModelQuery` via `withCount`, `withSum`, `withAvg`, `withMin`, `withMax`, and `withExists`.
- **TypeScript:** Call `Repo.loadAggregates(records, specs)` with `AggregateSpec` objects (`fn: "count" | "sum" | "avg" | "min" | "max" | "exists"`, optional `column`, and optional custom alias `as`).

:::tabs
```java Java 27
List<User> leaderboard = Models.query(User.class)
    .withCount("posts")
    .withSum("posts", "views")
    .withExists("posts")
    .get();

for (User u : leaderboard) {
    // u.postsCount(), u.totalViews(), u.hasPosts()
}
```
```ts TypeScript
const users = await Users.all();
const leaderboard = await Users.loadAggregates(users, [
  { relation: "posts", fn: "count" },                                  // -> posts_count
  { relation: "posts", fn: "sum", column: "views", as: "total_views" }, // -> total_views
  { relation: "posts", fn: "avg", column: "views" },                   // -> posts_avg_views
  { relation: "posts", fn: "exists" },                                 // -> posts_exists
]);
```
:::

## Filtering Parents by Relationships

Both Java and TypeScript `ModelQuery` provide Laravel-style relationship existence subqueries (`has`, `doesntHave`, `whereHas`, `whereDoesntHave`, `whereRelation`) so you can filter parent rows by their related records:

:::tabs
```java Java 27
// Users who have at least 1 post (or >= 5 posts):
List<User> authors = Models.query(User.class).has("posts").get();
List<User> prolific = Models.query(User.class).has("posts", ">=", 5).get();
List<User> lurkers = Models.query(User.class).doesntHave("posts").get();

// Filter with a subquery constraint on the related model:
List<User> activeWriters = Models.query(User.class)
    .whereHas("posts", q -> q.whereGt(Post_.VIEWS, 1000))
    .whereDoesntHave("posts", q -> q.whereEq(Post_.STATUS, "flagged"))
    .get();

// Shorthand for single-column equality / comparison on a relation:
List<Post> byVip = Models.query(Post.class)
    .whereRelation("user", User_.TIER, "enterprise")
    .get();
```
```ts TypeScript
// Users who have at least 1 post (or >= 5 posts):
const authors  = await Users.has("posts").get();
const prolific = await Users.has("posts", ">=", 5).get();
const lurkers  = await Users.doesntHave("posts").get();

// Filter with a subquery constraint on the related model:
const activeWriters = await Users.whereHas("posts", (q) => q.where("views", ">", 1000))
  .whereDoesntHave("posts", (q) => q.where("status", "flagged"))
  .get();

// Shorthand for single-column equality / comparison on a relation:
const byVip = await Posts.whereRelation("user", "tier", "enterprise").get();
```
:::

## Mutating Relationships & Pivot Tables

### Managing `BelongsToMany` Pivots

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.model.Changes;
import dev.tarva.database.model.Models;
import dev.tarva.database.model.WithPivot;
import java.util.List;
import java.util.Map;

// Attach keys or models (optionally with extra pivot columns):
Models.attach(post, "tags", tag1.id(), tag2.id());
Models.attach(post, "tags", tag3, Values.of("assigned_by", admin.id()));

// Detach specific IDs, or detach all when no IDs are passed:
long removed = Models.detach(post, "tags", tag1.id());
Models.detach(post, "tags");

// Sync atomically in a transaction; inspect Changes(attached, detached):
Changes diff = Models.sync(post, "tags", List.of(tag2.id(), tag3.id()));
Models.syncWithoutDetaching(post, "tags", List.of(tag4.id()));

// Sync with per-child pivot attributes, or update an existing pivot row:
Models.sync(post, "tags", Map.of(
    tag2.id(), Map.of("assigned_by", admin.id()),
    tag3.id(), Map.of("assigned_by", admin.id())));
Models.updateExistingPivot(post, "tags", tag2.id(), Values.of("pinned", true));

// Load related models paired with extra pivot columns:
List<WithPivot<Tag>> tagged = Models.pivots(post, "tags", Tag.class, "assigned_by", "pinned");
for (WithPivot<Tag> item : tagged) {
    Tag tag = item.model();
    Object pinned = item.pivotValue("pinned");
}
```
```ts TypeScript
// Attach IDs with optional extra pivot columns:
await Posts.attach("tags", post.id, [tag1.id, tag2.id], { assigned_by: admin.id });

// Detach specific IDs, or omit the 3rd argument to detach all (an empty list detaches none):
const removed = await Posts.detach("tags", post.id, [tag1.id]);

// Atomically replace all attached IDs inside a transaction:
await Posts.sync("tags", post.id, [tag2.id, tag3.id], { assigned_by: admin.id });
```
:::

### Related Queries, `createRelated`, `associate` & `latestOfMany` (Java)

```java Java 27
// Query a parent's related models directly:
List<Post> draftPosts = Models.related(user, "posts", Post.class)
    .whereNull(Post_.PUBLISHED_AT)
    .get();

// Create a child with its foreign key populated automatically:
Post created = Models.createRelated(user, "posts", Post.class, Values.of(Post_.TITLE, "Draft"));

// Associate or dissociate a @BelongsTo child:
Post reassigned = Models.associate(post, "user", newAuthor);
Post orphaned   = Models.dissociate(post, "user");

// One-of-many lookups:
Post latest = Models.latestOfMany(user, Post.class, Post_.USER_ID, Post_.CREATED_AT);
Post oldest = Models.oldestOfMany(user, Post.class, Post_.USER_ID, Post_.CREATED_AT);
```

## Has-Through & Polymorphic Relationships

Both languages support `hasManyThrough` / `hasOneThrough` and polymorphic `morphOne` / `morphMany` / `morphToMany` / `morphTo` relations using explicit morph maps so database rows store stable short aliases (`"post"`, `"video"`) instead of class names.

In **Java 27**, annotate `@Model` record components directly with `@MorphOne`, `@MorphMany`, `@MorphToMany`, `@HasOneThrough`, or `@HasManyThrough` for full `.with(...)`, `.withCount(...)`, `.whereHas(...)`, and pivot support—or use the static `Models` helpers (`morphToMany`, `morphedByMany`, `attachMorph`, `detachMorph`, `syncMorph`, `loadMorphOne`, `loadMorphMany`, `loadMorphToMany`, `loadHasOneThrough`, `loadHasManyThrough`, `loadLatestOfMany`, `loadOldestOfMany`).

:::tabs
```java Java 27
import dev.tarva.database.model.*;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

// Declarative @HasManyThrough, @HasOneThrough, @MorphOne, @MorphMany, @MorphToMany:
@Model
public record Country(
    long id,
    String name,
    @HasManyThrough(through = User.class) @Nullable List<Post> posts,
    @HasOneThrough(through = User.class) @Nullable Post featuredPost) {}

@Model
public record Post(
    long id,
    long userId,
    String title,
    @MorphOne(name = "imageable") @Nullable Image cover,
    @MorphMany(name = "commentable") @Nullable List<Comment> comments,
    @MorphToMany(name = "taggable") @Nullable List<Tag> tags) {}

// Full eager loading, aggregates, and existence filters work identically:
List<Country> countries = Models.query(Country.class)
    .with("posts")
    .withCount("posts")
    .whereHas("posts", q -> q.whereNotNull(Post_.PUBLISHED_AT))
    .get();

List<Post> tagged = Models.query(Post.class)
    .with("cover", "comments", "tags")
    .whereHas("tags", q -> q.whereEq(Tag_.SLUG, "java"))
    .get();

// Morph pivot mutations & batch loaders:
Models.attachMorph(post, "taggable", Tag.class, tag.id());
Models.syncMorph(post, "taggable", Tag.class, List.of(tag1.id(), tag2.id()));
Map<Object, Post> latestByUser = Models.loadLatestOfMany(users, Post.class, Post_.USER_ID, Post_.CREATED_AT);
```
```ts TypeScript
// Declare hasManyThrough / hasOneThrough / morphMany / morphOne / morphTo / morphToMany in defineModel:
export const Countries = defineModel<Country>({
  table: "countries",
  relations: {
    posts: {
      kind: "hasManyThrough",
      target: () => Posts,
      throughTable: "users",
      firstKey: "country_id",
      secondKey: "user_id",
    },
  },
});

export const Comments = defineModel<Comment>({
  table: "comments",
  relations: {
    commentable: {
      kind: "morphTo",
      morphTypeColumn: "commentable_type",
      morphIdColumn: "commentable_id",
      morphMap: {
        post: () => Posts,
        video: () => Videos,
      },
    },
  },
});

// Batch-loads polymorphic parents in 1 query per distinct morph type:
const withOwners = await Comments.load(comments, ["commentable"]);

// Posts and videos share tags through one pivot table, `taggables`:
export const Posts = defineModel<Post>({
  table: "posts",
  relations: {
    tags: {
      kind: "morphToMany",
      target: () => Tags,
      pivotTable: "taggables",
      morphTypeColumn: "taggable_type",
      morphTypeValue: "post",
      foreignPivotKey: "taggable_id",
      relatedPivotKey: "tag_id",
    },
  },
});

// The other side, from a tag to its posts, is `morphedByMany` with the two keys swapped:
export const Tags = defineModel<Tag>({
  table: "tags",
  relations: {
    posts: {
      kind: "morphedByMany",
      target: () => Posts,
      pivotTable: "taggables",
      morphTypeColumn: "taggable_type",
      morphTypeValue: "post",
      foreignPivotKey: "tag_id",
      relatedPivotKey: "taggable_id",
    },
  },
});

// attach, detach, sync, load, has and loadAggregates work as for belongsToMany:
await Posts.sync("tags", post.id, [tag1.id, tag2.id]);
```
:::
