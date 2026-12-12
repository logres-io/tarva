# Design: Laravel Rust compile-time ergonomics (phase 3c)

Reference: Laravel Rust (`models`, `validation`, `encryption`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; compile-time code generation in `larajava-processor`
writing plain readable Java source; zero runtime reflection.

## 1. Compile-time typed model columns & predicates (`larajava-database` + `larajava-processor`)

In addition to the existing `String` column constants on `<Model>_` (`Post_.TITLE`, `Post_.USER_ID`,
preserving 100% backwards compatibility!), `larajava-processor` generates typed column descriptors
on `<Model>_`:

- `Post_.title` (`StringColumn<Post>`)
- `Post_.userId` (`TypedColumn<Post, Long>`)
- `Post_.publishedAt` (`TemporalColumn<Post>`)
- `Post_.githubToken` (`EncryptedColumn<Post>` — intentionally has ONLY `isNull()` / `isNotNull()`,
  NO `eq()` / `lt()` / `like()`, so filtering on an encrypted column fails at compile time!)

Type hierarchy (in `io.belac.larajava.database.model`):
- `Predicate<M>` (sealed interface): `ComparePredicate`, `InPredicate`, `BetweenPredicate`,
  `NullPredicate`, `LikePredicate`, `ColumnComparePredicate`, `AndPredicate`, `OrPredicate`,
  `NotPredicate` — composable with `.and(Predicate<M>)`, `.or(Predicate<M>)`, `.not()`!
- `ColumnOrder<M>` (`@ValueBased` record `(String column, boolean ascending)`).
- `TypedColumn<M, T>`: `eq(T)`, `ne(T)`, `lt(T)`, `le(T)`, `gt(T)`, `ge(T)`,
  `eq(TypedColumn<M, T>)`, `gt(TypedColumn<M, T>)`, etc., `in(Collection<T>)`, `notIn(Collection<T>)`,
  `between(T lo, T hi)`, `isNull()`, `isNotNull()`, `asc()`, `desc()`.
- `StringColumn<M>` extends `TypedColumn<M, String>`: adds `like(String)`, `likeCaseSensitive(String)`,
  `startsWith(String)`, `endsWith(String)`, `contains(String)` (escaping `%` and `_`!).
- `TemporalColumn<M>` extends `TypedColumn<M, Instant>`: adds `isPast()`, `isFuture()`,
  `isToday()`, `isBeforeToday()`, `isAfterToday()` (using `Database.clock()`!).
- `EncryptedColumn<M>`: ONLY `isNull()`, `isNotNull()`, `name()` — value comparisons do not exist,
  so `User_.githubToken.eq(...)` is a compile error (matching Laravel Rust!).
- `ModelQuery<M>` additions:
  - `where(Predicate<M> predicate)` / `filter(Predicate<M> predicate)`
  - `orderBy(ColumnOrder<M> order)`
  - `pluck(TypedColumn<M, V> column)` -> `List<V>` (no `Class<V>` needed!)

## 2. Automatic `Encrypted<T>` and `PasswordHash` model columns (`larajava-database` + `larajava-processor`)

- `@Model` records may declare components of type `Encrypted<String>`, `Encrypted<SomeRecord>`,
  `Encrypted<List<String>>`, or `PasswordHash` (nullable or non-nullable).
- `larajava-processor` detects `Encrypted<T>` and `PasswordHash`:
  - Reading from DB (`<Model>_Rows`): decrypts `Encrypted<T>` via `Crypt.decryptStringResult`
    (preserving `usesPreviousKey()`!) and wraps `PasswordHash` directly from the text column.
  - Writing to DB (`Models.create`, `Models.update`, `Models.save`):
    - `Encrypted<T>` column encrypts plaintext values or `Encrypted<T>` via `Crypt.encryptString`
      / `Crypt.encrypt` automatically (and always re-writes when `usesPreviousKey()` is true!).
    - `PasswordHash` column reads/writes the hash string directly (or hashes a `Password` value
      via `Hash.make` automatically!).
  - JSON output (`ModelMeta.writeJson`): `@JsonIgnore` (or automatic omission for `Encrypted<T>`
    and `PasswordHash` columns — wait: matching Rust, `Encrypted<T>` and `PasswordHash` are NEVER
    emitted in model JSON!).

## 3. Fill structs (`@Input(fills = Post.class)`) (`larajava-core` + `larajava-database` + `larajava-processor`)

- `@Input` gains optional `Class<?> fills() default void.class;` (default `void.class` = no fill target).
- `@Fill` annotation (`io.belac.larajava.validation.Fill`):
  - `String column() default "";` — overrides target column name
  - `boolean skip() default false;` — excludes field from fill values (e.g. `tagIds`)
- When `@Input(fills = Post.class)` is set:
  - `larajava-processor` validates at compile time that every non-skipped field corresponds to a
    real column on `Post` (compile error on unknown column!).
  - Generated `<Input>_` implements `FillValues` / generates `toValues(Input instance)` returning
    `Map<String, @Nullable Object>` (handling `Sometimes<T>` by omitting absent fields!), AND
    `Values.from(form)` / `Models.create(Post.class, form)` / `Models.update(post, form)` work
    directly with zero boilerplate and compile-time mass-assignment safety!

## 4. Input transforms (`@Transform`) & lenient query filters (`@QueryInput`) (`larajava-core` + `larajava-processor`)

- `@Transform` (`io.belac.larajava.validation.Transform`):
  - `TransformKind[] value()` where `TransformKind` has `LOWERCASE`, `UPPERCASE`, `TRIM`, `SQUISH`.
  - Runs during generated `<Input>_` binding BEFORE validation rules and database `unique`/`exists`
    checks see the value (so `"Taylor@Example.com"` becomes `"taylor@example.com"` before `unique`!).
- `@QueryInput` (`io.belac.larajava.validation.QueryInput`):
  - Equivalent of Laravel Rust's `#[laravel::query]`: marks a query-filter record bound via
    `request.queryInput(IssueFilters.class)`.
  - Lenient binding: nullable components (`@Nullable`) and `@Default("...")` components silently
    fall back to `null` / their default value if missing, blank, wrong type (e.g. `assignee=abc`),
    unknown enum constant, or failing optional validation rules — never redirecting or failing on
    stale bookmarked filter URLs!
  - Non-nullable components without `@Default` stay required and answer `400 Bad Request` when
    missing or invalid.
