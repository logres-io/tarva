---
name: tarva
description: Build, test and change Tarva TypeScript apps (a Laravel-style framework for Bun and Node.js). Use for any work in a project whose package.json depends on @tarvajs/core - routes, handlers, models, migrations, validation, sessions, jobs, cache, mail, UI or tests.
---

# Tarva TypeScript

The packages ship their types: when unsure of a name or a signature, read
`node_modules/@tarvajs/<package>/dist/*.d.ts` instead of guessing from Laravel.

## Work loop

- `npx tsc --noEmit` after an edit, `tarva test` before finishing, `tarva dev` to try it in a browser.
- `tarva list` shows the commands: `migrate`, `migrate:status`, `db:seed`, `queue:work`,
  `schedule:work`, `route:list` and your own. They run in the app, through `src/console.ts`.
- Generate instead of typing: `tarva make:model Post title body:text live:bool -a` writes a model, its
  migration, form request and policy. Field types: string, text, int, decimal, bool, timestamp.
  Then `tarva make:handler Posts -r --model=Post`. Also `make:migration`, `input`, `middleware`, `job`,
  `mail`, `notification`, `event`, `policy`, `command`, `test`, `factory`, `seeder`, `queries`,
  `provider`.
- Read what a generator prints: it names the line that you still have to add.
- Generated requests and policies refuse everyone until you write who is allowed.

## Where things go

| File | Holds |
|---|---|
| `src/app.ts` | `createApp()`: services, middleware, routes, and the jobs the queue can run |
| `src/console.ts` | Seeders, scheduled tasks and commands |
| `src/database/migrations.ts` | The list of migrations, in the order they run |
| `src/models/`, `src/requests/`, `src/handlers/`, `src/policies/` | One file for each |
| `test/support.ts` | `testApp()`: the app with a migrated database in memory |

Keep the `// tarva:...` comments: generators add lines above them.

## Conventions

- Import the app's own files with `.ts` (`./app.ts`), and types with `import type` or `type`. Node.js
  runs the source as it is, so no enums, namespaces or constructor parameter properties.
- Failures throw, and the framework answers: `HttpException.notFound()`, `.forbidden()`,
  `HttpException.abortUnless(ok, 409, "Taken")`. Do not add result wrappers.
- A handler is `async (req) => TarvaResponse`: `TarvaResponse.json(value, 201)`, `.html()`,
  `.redirect()`, `.noContent()`. Read a route parameter with `req.params["post"]`.
- Read input only through a form request: `const input = await StorePost.validate(req)` answers 422 for
  bad input and 403 when `authorize` says no.
- Check permission on every route that takes an id: `await gate.authorize("post.update", post)`.
- Social login: `oauth.driver("google").redirect()`, then `await oauth.driver("google").user(req)`. Find a returning user by
  the provider and `id`. `email` is only a verified address and may be missing; join it to an existing user only if their own
  address is verified in the app.
- Models: `Posts.find(id)`, `findOrFail`, `create`, `update(record, patch)`, `delete`, and
  `Posts.query().where("live", true).orderBy("id", "desc").get()`. Every column is its database name.
  Load relations for a whole list with `Posts.load(posts, "author")`, never one query for each row.
- Raw SQL binds its values: `DB.query("SELECT * FROM posts WHERE id = ?", [id])`. Never build SQL by
  joining strings.
- Group writes with `DB.transaction(async () => { ... })`; queries inside it join in by themselves.
- Migrations only go forward. Never edit one that has run: add another.
- Put slow work in a job: `await QUEUE_KEY.get().dispatch(sendInvoice, { id })`, and register the job in
  `createApp()` or the worker cannot run it. A job can run twice, so make a repeat harmless.
- ``html`...` `` from `@tarvajs/ui` escapes what you insert; `rawHtml` does not. Every form needs the
  session's token in a field named `_token`.
- Build pages from `UiKit` before writing your own markup: `UiKit.button({ variant: "outline" }, { body:
  "Save" })` takes props, then content. Its types list every component and prop. It throws on an unknown
  variant or an unsafe id, so check a value from a request first.
- Settings come from `env` / `app.config`, never `process.env` in a handler. New ones go in
  `.env.example` too.

## Tests

Use `node:test` and `node:assert/strict`, which Bun runs as well. Close the app when done:

```ts
const app = await testApp();
const client = TestClient.of(app);
(await client.postJson("/posts", { title: "" })).assertUnprocessable();
const user = { kind: "customer", id: "1", email: "ada@example.com", scopes: [] };
(await client.actingAs(user).getJson("/posts")).assertOk();
await app.close();
```

`await app.call(() => Posts.create({ ... }))` reaches the database outside a request. `QueueFake`,
`MailFake`, `EventFake` and `StorageFake` from `@tarvajs/async` record instead of doing.
