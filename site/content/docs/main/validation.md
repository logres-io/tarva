---
title: Validation & Form Requests
lead: Validate incoming JSON and form payloads with Laravel-format 422 errors and compiler-enforced authorization.
---

## Mandatory `authorize()`

Unlike traditional frameworks where authorization defaults to open or is easily forgotten, every Seroni `FormRequest` **requires** an explicit `authorize()` method enforced at compile time. Returning `false` throws HTTP `403 Forbidden` before validation even runs.

:::tabs
```java Java 27
@Input
public record StorePost(String title, String body) implements FormRequest {
    @Override
    public Authorization authorize() {
        return Auth.check() ? Authorization.allow() : Authorization.deny();
    }

    @Override
    public Rules rules() {
        return Rules.of(
            field(StorePost_.TITLE, required(), min(3), max(200)),
            field(StorePost_.BODY, required())
        );
    }
}
```
```ts TypeScript
const StorePost = defineFormRequest({
  authorize: () => Auth.check(),
  rules: {
    title: Rules.string({ min: 3, max: 200, trim: true }),
    body: Rules.string({ min: 1 }),
  },
});

router.post("/api/posts", async (req) => {
  const data = await StorePost.validate(req);
  return SeroniResponse.json(await Posts.create(data), 201);
});
```
:::

## Laravel-Compatible 422 Response

```json
{
  "message": "The title field must be at least 3 characters.",
  "errors": {
    "title": ["The title field must be at least 3 characters."],
    "body": ["The body field is required."]
  }
}
```
