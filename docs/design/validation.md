# Design: validation and form requests (phase 3, first slice)

Core package `io.belac.larajava.validation` in `larajava-core`; database rules in
`io.belac.larajava.database.validation` in `larajava-database`; code generation in
`larajava-processor`. Reference: Laravel Go's Validation docs, with Laravel Rust's rule that an
input must say who may send it. House rules are in [database.md](database.md).

## The shape

An input is a record. It names its rules and its authorization; the compiler writes the binder.

```java
@Input
public record StorePost(String title, @Nullable String body, Sometimes<Integer> votes)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(StorePost_.TITLE, required(), max(255), ModelRules.unique(Post.class)),
        field(StorePost_.BODY, required()));
  }
}

// In a handler:
StorePost form = Validate.input(StorePost.class);          // or request.validate(StorePost.class)
```

| Laravel Go | Larajava |
|---|---|
| `r.Validate[StorePost]()` | `Validate.input(StorePost.class)` / `request.validate(StorePost.class)` |
| `func (f *T) Rules() validation.Rules` | `Rules rules()` on the record |
| `rule.Field(&f.Title, rule.Required, rule.Max(255))` | `field(StorePost_.TITLE, required(), max(255))` |
| Field pointers make typos fail to compile | Generated constants (`StorePost_.TITLE`) do the same |
| optional `Authorize(r) error` | **mandatory** `authorize()` (abstract in `FormRequest`): leaving it out is a compile error, as in Laravel Rust |
| `validation.Sometimes[T]` | `Sometimes<T>` |
| `*string` for nullable | `@Nullable String` |
| 422 JSON `{"message", "errors"}` | the same, byte for byte |

## Binding

`@Input` on a record makes the processor generate `<Name>_` implementing `InputMeta<Name>`:
field-name constants and `bind(InputData data, ValidationErrors errors)`, straight-line code that
reads each field, converts it to the component's type, and builds the record. No reflection.

- Field names are the snake_case of the component name (`publishedAt` → `published_at`);
  `@Field("name")` overrides.
- Sources: a JSON body (`Content-Type` JSON), otherwise a form-encoded body
  (`a=1&tags[]=x&items[0][qty]=2`), merged over the query string for `GET`/`HEAD`. `InputData`
  is one small tree type over all three.
- Types: `String`, `long`/`int`/`double`/`boolean` and their boxes, `BigDecimal`, `Instant`
  (RFC 3339), `LocalDate`, `UUID`, enums by name, `List<T>` of these or of nested `@Input`
  records, nested `@Input` records, and `Sometimes<T>` of any of them.
- Strings are trimmed and an empty string becomes absent/null, as Laravel's default middleware
  does. Form checkboxes (`on`, `yes`, `1`, `true`) read as `true`.
- A value of the wrong type is a validation error, not an exception: `The age field must be an
  integer.`, `…must be a number.`, `…must be true or false.`, `…must be a valid date.`,
  `…must be a valid UUID.`, `The selected status is invalid.` (enum), `…must be a list.`
- A missing value for a non-nullable component binds a placeholder (`""`, `0`, `false`, empty
  list) **and** is recorded as absent, so `required()` reports it; if the record's rules do not
  make it required, binding reports `The x field is required.` itself. A primitive or
  non-nullable component can therefore never hold a silently invented value in a valid input.
- `Sometimes<T>`: `present()`, `value()` (nullable), `get()`; when absent, every rule for the
  field is skipped.

## Rules

`Rules.of(FieldRules...)`; `Rule.field(name, rules...)` (static imports from `Rule`). Rules run
in order; the first failure of a field stops that field unless noted. Messages are Laravel's
English messages, word for word (`The title field is required.`, `The title field must not be
greater than 255 characters.`), with the field name's underscores shown as spaces.

In scope:

- **Structure:** `bail()` (accepted for parity; fields already stop at their first failure
  except after `prohibited`), `when(condition, rules...)`, `each(rules...)` for list items
  (errors keyed `tags.0`), `distinct()` inside `each`, `custom(name, predicate, message)`.
- **Presence:** `required`, `filled`, `present`, `missing`, `prohibited`, `accepted`, `declined`.
- **Text and choices:** `min(n)`, `max(n)`, `between(a, b)`, `size(n)` (characters for strings,
  value for numbers, item count for lists), `in(values...)`, `notIn(values...)`, `confirmed()`
  (matches `<name>_confirmation` in the raw input), `same(field)`, `different(field)`, `alpha`,
  `alphaNum`, `alphaDash`, `ascii`, `lowercase`, `uppercase`, `startsWith(...)`,
  `endsWith(...)`, `doesntStartWith(...)`, `doesntEndWith(...)`, `digits(n)`,
  `digitsBetween(a, b)`.
- **Numbers:** `gt(field)`, `gte(field)`, `lt(field)`, `lte(field)`, `multipleOf(n)`,
  `decimal(places)`.
- **Dates:** `after(fieldOrDate)`, `afterOrEqual`, `before`, `beforeOrEqual`, `afterToday`,
  `todayOrAfter`, `beforeToday`, `todayOrBefore` (UTC, from the app's clock).
- **Formats:** `email`, `url`, `uuid`, `ip`, `ipv4`, `ipv6`, `hexColor`, `regex(pattern)`,
  `notRegex(pattern)` (patterns compiled once, when the rule is created).
- **Database** (`larajava-database`): `DatabaseRules.unique(table, column)` /
  `exists(table, column)`, `ModelRules.unique(Post.class)` / `ModelRules.unique(Post.class,
  column)` (default column: the field name) and `ModelRules.exists(Post.class)` (default
  column: `id`), each with `.ignore(idOrModel)`, `.where(column, value)` (null means `is
  null`) and, for unique, `.ignoreCase()`. One `exists`-style query per rule, values bound.

## Authorization

`FormRequest` declares `Authorization authorize()` with no default. `Authorization.allow()`,
`Authorization.allow(boolean)` (false → 403 `This action is unauthorized.`),
`Authorization.deny(message)`. It runs before binding. (`authenticated()` and policies arrive
with auth.)

## Failure

`ValidationException extends HttpException` with status 422 and the `ValidationErrors`
(ordered field → messages). `DefaultExceptionHandler` renders it for JSON clients as

```json
{"message": "The title field is required. (and 1 more error)", "errors": {"title": ["The title field is required."], "author.name": ["The author.name field is required."]}}
```

(`message` is the first error, plus ` (and N more error)` / `errors`), and as the 422 HTML page
otherwise. Redirecting back with errors and old input needs sessions and comes with them.
`ValidationException.withMessages(Map)` lets a handler raise its own field errors
(Go's `web.Invalid`).

## As built

- Order in `Validate.input`: bind (type errors are collected, never thrown) → `authorize()` on
  the bound record, so a caller who is not allowed gets 403 and sees no validation detail →
  `rules()` → `required` for any non-nullable field still missing → one 422 with every error.
- A nested `@Input` record may be a plain record; only the input passed to `validate` must
  implement `FormRequest` (enforced by the method's type bound).
- A JSON number or boolean sent for a `String` field is `The x field must be a string.`
- Every field stops at its first failure, `prohibited` included.
- The query string is merged under the body for `GET` and `HEAD` only.
- `password`, `password_confirmation` and `current_password` are never trimmed.
- Partial updates: `Values.ofPresent(Post_.TITLE, form.title(), …)` keeps only the
  `Sometimes` fields that were sent.

## Not in this slice (record in docs/parity.md)

Uploads and the file rules, `password()` rule sets, `currentPassword`, `timezone`, `json`,
`base64`, `ulid`, `macAddress`, `dateFormat`, `urlSchemes`, `minDigits`/`maxDigits`,
`allowedKeys`/`requiredKeys`, named error bags, custom messages and labels, localisation,
`transform` tags, redirect-back with errors and old input, `validateInto` with inline rules.
