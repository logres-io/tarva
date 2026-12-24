---
title: Validation & Form Requests
lead: Authorize and validate incoming JSON, form, and multipart payloads with typed FormRequests, 60+ built-in rules, nested list validation, custom messages, named error bags, and Laravel-format 422 responses.
---

## Mandatory Authorization & Typed Form Requests

Every Tarva `FormRequest` requires an **explicit `authorize()` method enforced at compile time** — there is no default-allow. Authorization always executes **before** validation rules run, so unauthorized callers immediately receive HTTP `403 Forbidden` without leaking which fields would pass or fail validation.

:::tabs
```java Java 27
import static dev.tarva.validation.Rule.*;

import dev.tarva.auth.Auth;
import dev.tarva.validation.*;

@Input
public record StorePost(
    @Transform({TransformKind.TRIM, TransformKind.SQUISH}) String title,
    @Transform({TransformKind.TRIM, TransformKind.LOWERCASE}) String slug,
    String body,
    @Nullable String category) implements FormRequest {

    @Override
    public Authorization authorize() {
        return Auth.check() ? Authorization.allow() : Authorization.deny();
    }

    @Override
    public Rules rules() {
        return Rules.of(
            field(StorePost_.TITLE, required(), min(3), max(200)),
            field(StorePost_.SLUG, required(), alphaDash(), ModelRules.unique(Post.class)),
            field(StorePost_.BODY, required(), min(10)),
            field(StorePost_.CATEGORY, in("news", "engineering", "release")));
    }
}

// Inside a route handler:
router.post("/api/posts", req -> {
    StorePost input = req.validate(StorePost.class); // or Validate.input(StorePost.class)
    return Response.json(201, Posts.create(input));
});
```
```ts TypeScript
import { TarvaResponse } from "@tarvajs/core";
import { Auth, Rules, defineFormRequest } from "@tarvajs/security";

const StorePost = defineFormRequest({
  authorize: () => Auth.check(),
  rules: {
    title: Rules.string({ min: 3, max: 200, trim: true }),
    slug: Rules.pipe(
      Rules.alphaDash(),
      Rules.unique(db, "posts", "slug"),
    ),
    body: Rules.string({ min: 10 }),
    category: Rules.optional(Rules.oneOf(["news", "engineering", "release"] as const)),
  },
});

// Inside a route handler:
router.post("/api/posts", async (req) => {
  const input = await StorePost.validate(req);
  return TarvaResponse.json(await Posts.create(input), 201);
});
```
:::

### Java Validation Pipeline Order

When `req.validate(StorePost.class)` runs in Java, `Validate.input(...)` executes four deterministic steps:

1. **Transform & Bind:** `@Transform` (`TRIM`, `SQUISH`, `LOWERCASE`, `UPPERCASE`) normalizes strings before binding. The compile-time generated binder (from `tarva-processor`) converts values into the record; type mismatches and missing non-nullable components are recorded without throwing.
2. **Authorize:** `input.authorize()` runs on the bound record. A denial throws `HttpException(403, authorization.message())` immediately.
3. **Rules:** `input.rules()` evaluates each `FieldRules` entry in order (stopping each field at its first failure). Unreported missing required components receive `"The <field> field is required."`.
4. **Fail or Return:** Any collected error throws `ValidationException` (`422`) with fields ordered to match the record's component declaration order.

### Standalone Validation (TypeScript)

When you want to validate an arbitrary object outside a `FormRequest`, call `validate(...)` (synchronous) or `validateAsync(...)` (supports async rules like `Rules.unique` and `Rules.exists`):

```ts
import { Rules, validate, validateAsync } from "@tarvajs/security";

const parsed = validate(payload, {
  email: Rules.email(),
  age: Rules.number({ integer: true, min: 18 }),
});

const checked = await validateAsync(payload, {
  email: Rules.pipe(Rules.email(), Rules.unique(db, "users")),
});
```

## Built-In Validation Rules

Import Java rules statically via `import static dev.tarva.validation.Rule.*;` (plus `ModelRules` from `dev.tarva.database.validation` for database checks). Import TypeScript rules from `@tarvajs/security` via `Rules`.

### Presence & Booleans

| Rule | Java 27 (`Rule.*`) | TypeScript (`Rules.*`) | Behavior |
|---|---|---|---|
| Required | `required()` | `required()` | Present, non-null, non-blank, non-empty array |
| Filled | `filled()` | `optional(required())` | If present, must not be null or empty |
| Present / Missing | `present()`, `missing()` | Custom rule | Key must exist (even if `null`) / must not exist |
| Prohibited | `prohibited()` | `prohibited()` | Must be absent, null, or empty |
| Accepted / Declined | `accepted()`, `declined()` | `accepted()`, `declined()` | `true`/`yes`/`on`/`1` or `false`/`no`/`off`/`0` |
| Boolean | Record `boolean` / `Boolean` | `boolean()` | Coerces booleans, `0`/`1`, `"true"`/`"false"` |
| Nullable / Optional | `@Nullable` / `@Sometimes` | `nullable(rule)`, `optional(rule)`, `sometimes(rule)` | Permits `null`, absent/empty values, or validates only when key is present |

### Conditional Presence & Exclusion

| Rule | Java 27 (`Rule.*` / `Rules.*`) | TypeScript (`Rules.*`) |
|---|---|---|
| Required If | `requiredIf(cond)`, `requiredIf(field, values...)`, `requiredIf(Predicate<RuleContext>)` | `requiredIf(otherField, expectedValue, innerRule)` |
| Required Unless | `requiredUnless(cond)`, `requiredUnless(field, values...)` | Custom rule |
| Required With | `when(...)` / `requiredIf(ctx -> ...)` | `requiredWith(otherFields, innerRule)` |
| Prohibited If / Unless | `prohibitedIf(...)`, `prohibitedUnless(...)` | `prohibitedIf(...)`, `prohibitedUnless(...)` |
| Accepted / Declined If | `acceptedIf(...)`, `declinedIf(...)` | Custom rule |
| Exclude If / Unless | `excludeIf(...)`, `excludeUnless(...)` | `excludeIf(...)`, `excludeUnless(...)` |
| Conditional Block | `when(boolean, Rule...)`, `bail()` | `pipe(...)`, `sometimes(...)` |

### Sizes, Numbers & Comparisons

| Rule | Java 27 (`Rule.*`) | TypeScript (`Rules.*`) | Behavior |
|---|---|---|---|
| Min / Max / Between / Size | `min(n)`, `max(n)`, `between(a, b)`, `size(n)` | `string({ min, max })`, `number({ min, max, integer })`, `between(a, b)`, `array(item, { min, max })` | Length for strings, item count for lists, numeric value for numbers |
| Digits | `digits(n)`, `digitsBetween(a, b)`, `minDigits(n)`, `maxDigits(n)` | `digits(n)`, `digitsBetween(a, b)` | Exact or bounded decimal digit length |
| Field Comparisons | `gt(field)`, `gte(field)`, `lt(field)`, `lte(field)` | Custom rule | Compare size/value against another field or number |
| Precision & Multiples | `decimal(places)`, `decimal(min, max)`, `multipleOf(n)` | Custom rule | Exact decimal scale or divisibility check |
| Confirmation & Equality | `confirmed()`, `same(field)`, `different(field)` | `confirmed(confirmField?)`, `same(field)`, `different(field)` | Matches `<field>_confirmation` or compares against another field |

### Text, Choices & Character Sets

| Rule | Java 27 (`Rule.*`) | TypeScript (`Rules.*`) |
|---|---|---|
| Choices | `in(values...)`, `notIn(values...)` | `oneOf(values)`, `notIn(values)` |
| Character Classes | `alpha()`, `alphaNum()`, `alphaDash()`, `ascii()` | `alpha()`, `alphaNum()`, `alphaDash()`, `ascii()` |
| Casing | `lowercase()`, `uppercase()` | `lowercase()`, `uppercase()` |
| Prefix / Suffix | `startsWith(...)`, `endsWith(...)`, `doesntStartWith(...)`, `doesntEndWith(...)` | `startsWith([...])`, `endsWith([...])`, `doesntStartWith([...])`, `doesntEndWith([...])` |
| Regex | `regex(pattern)`, `notRegex(pattern)` | `string({ pattern })` |
| Transform / Pipe | `@Transform({TRIM, LOWERCASE, UPPERCASE, SQUISH})` | `transform(rule, fn)`, `pipe(...rules)` |

### Formats & Dates

| Rule | Java 27 (`Rule.*`) | TypeScript (`Rules.*`) |
|---|---|---|
| Email & URL | `email()`, `url()`, `urlSchemes("https")` | `email()`, `url()`, `urlSchemes(["https"])` |
| Identifiers | `uuid()`, `ulid()` | `uuid()`, `ulid()` |
| Networking | `ip()`, `ipv4()`, `ipv6()`, `macAddress()` | `ip()`, `ipv4()`, `ipv6()`, `macAddress()` |
| Encoding & Misc | `hexColor()`, `json()`, `base64()`, `timezone()` | `hexColor()`, `json()`, `base64()`, `timezone()` |
| Dates | `after(...)`, `afterOrEqual(...)`, `before(...)`, `beforeOrEqual(...)`, `afterToday()`, `todayOrAfter()`, `beforeToday()`, `todayOrBefore()`, `dateFormat(pattern)` | `date({ after, before })`, `dateFormat(pattern)` |
| Object Keys | `requiredKeys(...)`, `allowedKeys(...)` | `requiredKeys([...])`, `allowedKeys([...])` |

### Database Rules (`unique` & `exists`)

:::tabs
```java Java 27
// Using ModelRules (derives table & primary key column from @Model metadata):
field(UpdateUser_.EMAIL, required(), email(), ModelRules.unique(User.class).ignore(currentUser)),
field(StoreOrder_.CUSTOMER_ID, required(), ModelRules.exists(Customer.class))
```
```ts TypeScript
email: Rules.pipe(
  Rules.email(),
  Rules.unique(db, "users", "email", { ignoreId: currentUser.id }),
),
customer_id: Rules.exists(db, "customers", "id"),
```
:::

## Nested Objects & Array Validation

Validate nested records, lists of scalars, and lists of nested objects cleanly with dotted error keys (`author.name`, `tags.1`, `items.0.quantity`):

:::tabs
```java Java 27
@Input
public record OrderItem(String sku, int quantity) {}

@Input
public record CreateOrder(List<String> tags, List<OrderItem> items) implements FormRequest {
    @Override
    public Authorization authorize() { return Authorization.allow(); }

    @Override
    public Rules rules() {
        return Rules.of(
            field(CreateOrder_.TAGS, min(1), max(10), each(distinct(), alphaDash())),
            field(CreateOrder_.ITEMS, required(), min(1), each(
                field("sku", required(), alphaDash()),
                field("quantity", required(), min(1), max(100)))));
    }
}
```
```ts TypeScript
const CreateOrder = defineFormRequest({
  authorize: () => true,
  rules: {
    tags: Rules.array(Rules.alphaDash(), { min: 1, max: 10 }),
    items: Rules.array(
      (raw, field) => {
        if (!raw || typeof raw !== "object") {
          return { ok: false, message: `The ${field} field must be an object.` };
        }
        const item = raw as Record<string, unknown>;
        if (typeof item["sku"] !== "string" || !item["sku"]) {
          return { ok: false, message: `The ${field}.sku field is required.` };
        }
        return { ok: true, value: { sku: item["sku"], quantity: Number(item["quantity"]) } };
      },
      { min: 1 },
    ),
  },
});
```
:::

## File Upload Validation (`FileRules`)

Both Java and TypeScript validate `UploadedFile` values with `FileRules`, inspecting magic bytes (`image()`, `mimeTypes(...)`, `mimes(...)`) and size bounds (`minBytes`, `maxBytes`, `minKb`, `maxKb`) and throwing a standard `422 ValidationException` on failure:

:::tabs
```java Java 27
UploadedFile avatar = FileRules.file()
    .required()
    .image()
    .mimes("png", "jpg", "webp")
    .maxKb(2048)
    .validateOrThrow("avatar", req.file("avatar"));
```
```ts TypeScript
import type { UploadedFile } from "@tarvajs/core";
import { FileRules, Rules, validateAsync } from "@tarvajs/security";

const { avatar } = await validateAsync(
  { avatar: req.file("avatar") },
  {
    avatar: Rules.pipe<UploadedFile>(
      FileRules.file(),
      FileRules.image(),
      FileRules.mimes(["png", "jpg", "webp"]),
      FileRules.maxBytes(2 * 1024 * 1024),
    ),
  },
);
```
:::

## Custom Validation Rules

:::tabs
```java Java 27
// 1. Inline text predicate with :attribute placeholder:
Rule noSpaces = Rule.custom("noSpaces", s -> !s.contains(" "), "The :attribute field cannot contain spaces.");

// 2. Full Rule implementation inspecting RuleContext (other fields, clock, etc.):
Rule validCoupon = ctx -> {
    String code = ctx.text();
    if (code == null || !Coupons.isActive(code, ctx.now())) {
        ctx.fail("The :attribute code is invalid or expired.");
    }
};
```
```ts TypeScript
import type { FieldRule } from "@tarvajs/security";

const validCoupon: FieldRule<string> = async (raw, field) => {
  if (typeof raw !== "string" || !(await Coupons.isActive(raw))) {
    return { ok: false, message: `The ${field} code is invalid or expired.` };
  }
  return { ok: true, value: raw.toUpperCase() };
};
```
:::

## Custom Messages, Attribute Labels & Named Error Bags

Customize error copy, human-readable field names, and named error bags (useful when a page renders multiple forms, such as login and registration side by side):

:::tabs
```java Java 27
@Input
public record LoginInput(String email, String password) implements FormRequest {
    @Override
    public Authorization authorize() { return Authorization.allow(); }

    @Override
    public Rules rules() {
        return Rules.of(
            field(LoginInput_.EMAIL, required(), email()),
            field(LoginInput_.PASSWORD, required(), min(8)));
    }

    @Override
    public Map<String, String> messages() {
        return Map.of(
            "email.email", "Please provide a valid :attribute.",
            "password", "Your password must be at least 8 characters.");
    }

    @Override
    public Map<String, String> attributes() {
        return Map.of("email", "work email address");
    }

    @Override
    public String errorBag() {
        return "login";
    }
}

// Manually throwing a validation error from a handler:
throw ValidationException.withMessages("email", "That account is suspended.")
    .withErrorBag("login");
```
```ts TypeScript
const LoginInput = defineFormRequest({
  authorize: () => true,
  rules: {
    email: Rules.email(),
    password: Rules.string({ min: 8 }),
  },
  messages: {
    password: "Your password must be at least 8 characters.",
  },
  attributes: {
    email: "work email address",
  },
  errorBag: "login",
});

// Manually throwing a validation error from a handler:
throw new ValidationException({ email: "That account is suspended." }, undefined, "login");
```
:::

## JSON `422` vs Web Redirect-With-Errors

When `ValidationException` is thrown:

- **JSON clients (`req.wantsJson() == true`):** Both runtimes return HTTP `422` with the standard Laravel error envelope:

```json
{
  "message": "The title field must be at least 3 characters. (and 1 more error)",
  "errors": {
    "title": ["The title field must be at least 3 characters."],
    "body": ["The body field is required."]
  }
}
```

- **Web / Session clients (Java):** When `wantsJson()` is `false` and a session is bound (`StartSession`), `DefaultExceptionHandler` automatically flashes errors into the target `errorBag`, flashes sanitized old input (stripping passwords and `_token`), and returns `Redirect.back("/")`. Without a session, it renders an HTML `422` page listing the messages.
- **Web clients (TypeScript):** `Application` returns HTTP `422` text when `wantsJson()` is `false`. For Post/Redirect/Get web forms, catch `ValidationException` (or register a `renderable(ValidationException, ...)` hook in `withExceptions`) and return `Redirect.back(req, "/").withInput().withErrors(err.errors, err.errorBag)`.

## Testing Validation Errors

:::tabs
```java Java 27
// JSON 422 assertions:
TestClient.of(app)
    .postJson("/api/posts", Map.of("title", "Hi"))
    .assertStatus(422)
    .assertInvalid("title", "The title field must be at least 3 characters.")
    .assertJsonValidationErrors("title", "body")
    .assertJsonMissingValidationErrors("category");

// Web redirect + session error bag assertions:
TestClient.of(app)
    .from("/login")
    .postForm("/login", Map.of("email", "not-an-email"))
    .assertRedirect("/login")
    .assertSessionHasErrorsIn("login", "email");
```
```ts TypeScript
// JSON 422 assertions:
(await client.postJson("/api/posts", { title: "Hi" }))
  .assertUnprocessable()
  .assertJsonValidationErrors({
    title: "at least 3 characters",
    body: "must be a string",
  })
  .assertJsonMissingValidationErrors("category");

// Session-flashed errors on web redirects:
(await client.postForm("/login", { email: "bad" }))
  .assertRedirect("/login")
  .assertSessionHasErrors(["email"]);
```
:::
