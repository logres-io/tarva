# Design: models (phase 2, second slice)

Packages `io.belac.larajava.database.model` (runtime, in `larajava-database`) and module
`larajava-processor` (the annotation processor). Reference: Laravel Go's Models and
Relationships docs. Read [database.md](database.md) first; its house rules apply here.

## The shape

Laravel Go models are plain structs filled by reflection and changed in place. In Java a model
is an immutable **record**, and the compiler writes the plumbing: an annotation processor
generates one metadata class per model, as ordinary source. Nothing is reflected over at run
time, columns are checked by `javac`, and writes return a new record rather than mutating one.

```java
@Model
public record Post(
    long id,
    long userId,
    String title,
    @Nullable String body,
    @DbDefault long votes,
    @Nullable Instant publishedAt,
    Instant createdAt,
    Instant updatedAt,
    @BelongsTo @Nullable User user,
    @HasMany @Nullable List<Comment> comments) {}
```

| Laravel Go | Larajava |
|---|---|
| `model.Query[models.Post]().WhereNotNull("published_at").Latest("published_at").Limit(10).Get(r)` | `Models.query(Post.class).whereNotNull(Post_.PUBLISHED_AT).latest(Post_.PUBLISHED_AT).limit(10).get()` |
| `model.Find[models.Post](r, id)` | `Models.find(Post.class, id)` |
| `model.Create(r, &post)` | `Post post = Models.create(Post.class, Values.of(Post_.TITLE, "Hi", Post_.USER_ID, 7))` |
| `model.Update(r, &post, db.Values{"title": "New"})` | `post = Models.update(post, Values.of(Post_.TITLE, "New"))` |
| `model.Delete(r, &post)` | `Models.delete(post)` |
| `model.FromRoute[models.Post](r, "post")` | `Models.fromRoute(Post.class, "post")` |
| `.With("user", "comments.user")` | `.with("user", "comments.user")` |
| struct tag `model:"belongs_to"` | `@BelongsTo` on the component |
| unloaded relationship is nil | unloaded relationship is `null` |

Column arguments are `String`s, as in Go, so `"title"` works; the generated constants
(`Post_.TITLE`) are the same strings, checked by the compiler. Model queries validate every
column name against the model's columns when the query is built and throw
`IllegalArgumentException` for an unknown one (Go panics).

## Annotations (package `io.belac.larajava.database.model`)

- `@Model` on a record; `table` optional. Default table: snake_case plural of the record name
  (`Post` → `posts`, `BlogPost` → `blog_posts`, `Category` → `categories`), from a small
  `Inflector` (regular rules plus common irregulars: person/people, child/children, …).
- Columns: every component that is not a relationship or aggregate. Column name: snake_case of
  the component name; `@Column("name")` overrides (reuse `io.belac.larajava.database.Column`).
- Primary key: the component named `id`, `long` (database-assigned) or `UUID` (a v7 UUID is
  generated on create). `0`/null means not saved.
- `createdAt` / `updatedAt` (`Instant`): set on create; `updatedAt` refreshed on update. Time
  comes from the `Database`'s `InstantSource`.
- `@DbDefault`: left out of an insert when the value was not given, so the database default
  applies; the created row is read back.
- `@Nullable` (jspecify) marks a nullable column.
- Relationships, each on a nullable component: `@BelongsTo` (`T`), `@HasOne` (`T`), `@HasMany`
  (`List<T>`), `@BelongsToMany` (`List<T>`). Options: `foreignKey`, `ownerKey`/`localKey`,
  `table`, `parentColumn`, `relatedColumn`. Defaults as in Laravel Go: has_one/has_many foreign
  key is snake(parent type)`_id`; belongs_to foreign key is snake(component)`_id`; pivot table
  is the two snake type names in alphabetical order joined by `_` (`post_tag`), with columns
  `post_id` and `tag_id`.
- `@Count("relation")` on a `@Nullable Integer` component: filled by `withCount`.

## The generated class

For `Post` the processor writes `Post_` in the same package, a final class implementing
`ModelMeta<Post>`, with:

- `public static final String ID = "id", TITLE = "title", …` and `public static final Post_ META`.
- `table()`, `columns()` (in order), `keyColumn()`.
- `Post map(Row row)`: reads columns straight into the canonical constructor; relationships and
  counts start as `null`.
- `Object value(Post model, String column)` and `Values values(Post model)`.
- `Post with(Post model, String component, @Nullable Object value)`: a copy with one column,
  relationship or count replaced.
- `List<Relation> relations()` describing each relationship (name, kind, related class, keys).
- `fromValues(Values)`, `get(model, component)`, `isNullable(column)`, `requiredColumns()`.
- `writeJson(model, out)`: one line per column, relationship and count.

A second file, `Post_Rows`, is the row mapper bound to one result: it finds each column's index
once and then reads every row by index, with no boxing.

It is plain source with a header comment naming the model it came from, so a debugger steps
through it. Processor errors are compile errors on the offending component: a model that is not
a record, no `id`, a relationship that is not nullable, `@HasMany` on a non-`List`, an unknown
`@Count` relation, a `@BelongsTo` whose foreign-key column is missing.

`ModelMeta.of(Post.class)` finds `Post_` once per class (`ClassValue`, loading `Post_` by name
and reading `META`) and fails with a message saying to add the processor if it is missing.

## `Models` (static API)

`query(Class<T>)` → `ModelQuery<T>`; `find`, `findMany(Class<T>, Collection<?> ids)`;
`create(Class<T>, Values)` (one statement; a second, to read the row back, only when a
`@DbDefault` column is left to the database; a missing required column fails before any SQL);
`update(T, Values)` (no statement when nothing changes; `NotFoundException` when the row is
gone); `save(T)` (every column except `id` and `created_at`; error on an unsaved model);
`delete(T)`; `destroy(Class<T>, ids...)` (rows deleted); `refresh(T)`; `firstOrCreate(Class<T>,
Values attrs, Values extra)` and `updateOrCreate(...)`; `increment(T, column, amount)` /
`decrement`; `fromRoute(Class<T>, param)` and `fromRouteBy(Class<T>, param, column)` (404 when
the parameter does not parse or there is no row; reads `Current.request()`); `is(a, b)` (same
key); `keys(List<T>)`; `load(T, relations...)` and `loadMany(List<T>, relations...)` returning
copies with the relationships filled; `loadMissing` variants. The class is `Models` because
`Model` is the annotation.

`ModelQueryLog.capture(() -> …)` returns the result with the exact SQL of every statement the
model layer ran, for tests that pin statement counts.

`ModelQuery<T>` wraps a `Query` and exposes, with column validation: the where family,
`whereGroup`, `whereRaw`, `when`, `scope(UnaryOperator<ModelQuery<T>>)`, `select`, `orderBy`,
`orderByDesc`, `latest`, `oldest`, `limit`, `offset`, `forPage`, `join`; terminals `get`,
`first`, `find(id)`, `sole`, `pluck`, `value`, `count`, `exists`, `sum`/`avg`/`min`/`max`,
`chunkById`, `lazyById`, `update(Values)`, `delete()`; and `with(String... paths)`,
`withQuery(String relation, UnaryOperator<ModelQuery<?>>)`, `withCount(String... relations)`.

## JSON

A model serializes as Laravel's does, through `writeJson`, with no reflection: every column
under its column name with an explicit `null` for a null value; then each relationship only
when it is loaded, under the snake_case of its component name; then each count only when it is
set (`comments_count`). `Database.open` installs the serializer into the app's JSON mapper
(`Json.install`); nothing is scanned.

## Eager loading

No lazy loading: reading a relationship never runs a query; an unloaded one is `null`, a loaded
`@HasMany`/`@BelongsToMany` with no rows is an empty list.

`with("user", "comments.user")` runs one query per relationship level, whatever the number of
parents: collect the parents' keys, fetch the related rows with one `whereIn`, group them, and
build new parent records through `ModelMeta.with`. Nested paths load the inner level first.
`withQuery` constrains the related query. `withCount` runs one grouped count query.

## Many-to-many

`Models.attach(parent, "tags", ids...)`, `detach(parent, "tags", ids...)` (rows removed; no ids
detaches all), `sync(parent, "tags", ids)` returning a `@ValueBased` record
`Changes(List<Object> attached, List<Object> detached)`.

## Not in this slice (record in docs/parity.md)

Soft deletes, hooks and events, has-through, polymorphic relationships, `of_many`, relationship
scopes, pivot columns on the related model (`model:"join"`), `WithSum/Avg/Min/Max/Exists`,
existence filters (`has`, `whereHas`, `whereRelation`), `Related` queries and `createRelated`,
`associate`, `upsert`/`insertMany`/`createMany`, `replicate`, embedded multi-column values,
encrypted and JSON-typed columns, ULID keys, pagination, factories, seeding, a typed draft
builder for `create`.

## Verifying

`/home/claude/verify/verify.sh` compiles `larajava-processor` first, then compiles everything
else with it on the processor path, then runs every test. Tests for this slice define their
model records in the test tree (one record per file) and use them against SQLite.
