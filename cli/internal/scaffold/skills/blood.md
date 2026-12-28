---
name: tarva
description: Build, test and change Tarva Blood apps (a Laravel-style framework in the Blood language). Use for any work on .blood files in a project whose package.blood depends on tarva - routes, handlers, models, migrations, validation, sessions, jobs, cache, storage, mail or tests.
---

# Tarva Blood

An experimental framework on a pre-alpha language. Trust the compiler and the framework's source over
memory: `blood` prints a fix for most errors, and Blood changes between versions.

## Work loop

- `blood check` after each edit, `tarva test` before finishing, `tarva dev` to try it in a browser.
- After changing `package.blood`, run `blood pkg lock` and commit `package.lock`.
- `tarva down --secret=let-me-in-42` answers every request with a 503 until `tarva up`; it does not touch the database.
- `tarva route:list`, `migrate`, `db:seed`, `queue:work`, `schedule:work` run inside the app.
- `tarva make:model Tag name:string views:int -m` writes a model and its migration. Field types:
  string, text, int, float, bool, timestamp.
- Never edit a migration that has run: it is checksummed, and the app will not start. An app migrates
  whenever it starts, `tarva dev` included, so `make:migration` adds its line to `migrations.blood` as
  a comment. Write the SQL first, then uncomment the line.

## Where things go

| File | Holds |
|---|---|
| `web.blood` | Routes (`@derive(http.Api) service`) and the layers that implement them |
| `models.blood` | Models (`@derive(sql.Table)`), policies and queries |
| `migrations.blood`, `migrations/` | The list, and one file for each change |
| `jobs.blood`, `seeder.blood` | Jobs and schedule, development data |
| `main.blood` | Which layers the app runs with, and console commands |

## Conventions

- A function lists what it `needs { ... }` and how it `fails { ... }`. Handlers fail with
  `http.Answered`: `fail tarva.not_found()`, `fail tarva.abort(403, "Forbidden")`. Browsers get a page from the
  `tarva.ErrorPage` layer in `main.blood`, and clients see the message. Do not add result
  wrappers.
- Read input with `tarva.Input.json(body)?` or `.form(body)?`, read every field, then call
  `input.validate()?` (422) or `input.validate_or_back("/path")?`. A `tarva.FormRequest` also decides
  who may send it.
- Check permission on every route that takes an id: `tarva.authorize(owns(user_id, note))?`.
- File uploads: give the page's form `enctype="multipart/form-data"` and its route `max_body: 5_000_000` (the default is
  1 MB). Read with `input.required_file("avatar", tarva.FileRules { types: ["png", "jpg"], max_bytes: 2_000_000 })` or
  `optional_file` or `files`, validate, then keep the path that `file.store("avatars")?` gives. Never build a path from
  `file.name`. In tests, `b.upload(path, fields, [tarva.UploadedFile.fake("avatar", "me.png")])`.
- Files in `public/` are served when no route matches (`tarva.PublicFiles`), so put built scripts and styles there, and
  never what users send: that goes in `tarva.Storage`. Let other sites' pages call the app with
  `tarva.HandleCors(tarva.CorsConfig.from_env())` after `tarva.HtmlErrors`; `CORS_ALLOWED_ORIGINS` lists them. Set a content
  security policy in `tarva.SecurityHeadersConfig`.
- Models: `find`, `find_or_fail`, `get`, `first`, `count`, `paginate`, `create`, `update`,
  `update_if_version` (409), `delete`. Load relations for a whole list with `has_many`,
  `belongs_to_many` or `find_many`, never one query for each row.
- `sql"... $value"` binds `$value` as a parameter. Never build SQL by joining strings.
- Group writes with `tarva.transaction(|tx| ...)`, and put its queries in a function called inside
  `provide { sql.InTx(tx) } { ... }`.
- Put slow work in a job: `tarva.dispatch<T>("name", payload)?`. A job can run twice, so make a repeat
  harmless.
- Log in with `tarva.begin_login(id)?`, not `tarva.login`, so that two-factor login is asked for; it
  returns `.NeedsCode` when `tarva.finish_login(code)?` has to follow. Programs use API tokens:
  `tarva.require_token(req, "posts:read")?`. After a password change call `tarva.logout_everywhere(id)?`.
- Log in with Google, GitHub or OpenID Connect: `tarva.oauth_redirect(name)?`, then in the callback
  `tarva.oauth_user(name, code, state)?` (`None` when they declined), `tarva.oauth_user_id(found)?`, and `tarva.link_oauth(id, found)?`
  for a new one, under `tarva.OAuthProviders(providers)`. `found.email` is only a verified address; join it to an existing user only
  if their own address is verified in the app, or it is an account takeover. Call `tarva.unlink_all_oauth(id)?` in a password reset.
  In tests: `tarva.FakeOAuth(user)` and `b.oauth(start, callback)`.
- Live updates: `tarva.broadcast<T>(channel, event, value)?`, and a `GET` route that checks access and
  then answers `tarva.event_stream([channel])`. The app must be served with `tarva.serve_live`.
- Datastar: `datastar.Patches.new()`, then `html`, `signals`, `remove`, and `respond()`. Inertia:
  `inertia.page("Name")`, then `prop<T>`, `deferred`, and `tarva.render_page(mut page)`, under
  `tarva.HandleInertia`, or `inertia.HandleSsr(config, ssr)` then `tarva.KeepFormErrors(config)`. Add the `blood-datastar` or `blood-inertia` package to `package.blood` first.
- Traces: `tarva.span<T>("name", || { work()? })?` measures a step, under `tarva.Tracer(traces)` and
  `tarva.Traced`. `tarva.Dashboard(config, traces)` shows them to the users in `DASHBOARD_USERS`.
  The `tarva.otel` package sends them to a collector.
  Call `span`, `remember` and `transaction` from a function: Blood refuses their closures straight
  inside a layer's own `fn`.
- Feature flags: write a `tarva.Features` layer whose `decide(name, scope)` holds the rules, then ask
  `tarva.feature("name", "user:$id")?`. Answers are kept: call `tarva.purge_feature` after a rule changes.
- Messages: `tarva.t("cart.title", [("name", name)])` and `tarva.choice("cart.items", count)`, under
  `tarva.Translations(catalog)` and `tarva.SetLocale(["en", "af"])`. They are not escaped.
- Every form needs `tarva.csrf_field(mut out)`. Build HTML with `html.Buffer`: `text` and
  `element` escape, `raw_trusted` does not. Name the variable `out`: one called `html` hides the package.
- Encrypt with `tarva.Crypt.encrypt(text)?` and `decrypt(token)` (`None` when it does not open), under
  `tarva.Encrypter(tarva.AppKeys.from_env()?)`. Two-factor login needs that layer.
- Receive webhooks with `tarva.check_webhook(r.req, [secret])` in a mounted route, and list its path in
  `SessionConfig.csrf_except`. Send with `http.Client.execute(tarva.webhook(url, secret, body)?)`, from a job.
- Mail: `tarva.Mailer.send(tarva.Mail { to, subject, text, html })?` from a job, under `Mailer.Ses`,
  `Mailer.Smtp` or `Mailer.Log`. Escape what users typed in `html`. `SmtpConfig.from_env()?` reads `MAIL_HOST`,
  `MAIL_PORT` (587 encrypts with STARTTLS, 465 from the start), `MAIL_ENCRYPTION`, `MAIL_USERNAME` and `MAIL_PASSWORD`.
- Notify a user with `tarva.notify<T>(user_id, "order.shipped", data, .Some(mail))?`: a list in the app, and an email when
  `mail` is given. Call it where the thing happens, not from a job that can run twice. Show them with
  `tarva.notifications(user_id, page)?` and `unread_notifications`, and always pass the logged-in user's id. For email alone
  use `tarva.queue_mail(mail)?`. Both need `"tarva.mail" => tarva.send_queued_mail(payload)?` in `jobs.blood`. Never queue
  a mail with a secret link: it is stored as plain text.
- Cache with `tarva.remember<T>(key, seconds, || ...)`, files with `tarva.Storage.put(path, bytes)`,
  `tarva.Storage.files(folder)` for the paths below a folder, and a link to one in a bucket with
  `config.temporary_url(path, seconds)?` on the `tarva.S3Config`.

## Tests

Provide other layers instead of mocks: `sql.sqlite.Memory`, `std.sys.Clock.Fixed`, `std.Log.Null`,
`tarva.Cache.Memory(100)`, `tarva.Mailer.Log`. `tarva.Browser.new()` keeps cookies and sends the CSRF
token with `submit(path, [("field", "value")])`; `tarva.Browser.acting_as(user_id)?` starts logged in.

## Blood, where it surprises

- Blood's own guide for coding agents comes with the compiler, in
  `~/.blood/toolchains/v<version>/share/skill/SKILL.md`. Read it before writing much Blood. `blood guide list` lists
  its topics, and `blood guide upgrading` helps after a change of version.
- `@derive(http.Api)` on `Web` makes `Web.Http.App`, `Web.Http.Routes`, `Web.Http.Client` and `Web.Http.handle`.
  "variant_type" from the compiler can mean that `Http` is missing from one of those names.
- `let` is mutable. Parameters are read-only unless `mut` or `move`; repeat `mut` or `move` at the call.
- `$` in a string interpolates; write `$$` for a dollar sign. There are no `/* */` comments.
- Storing a parameter needs `.clone()`. `.to_owned()` is for a `view` only.
- `x?` passes a failure on; `x catch { e => ... }` handles it; `try x` gives a `Result`. Bind the result
  of `try` before you `match` on it.
- An integer overflow or an index out of range ends the whole process. Check bounds on anything a user
  sent, and use `lookup` on maps.
- A trait method cannot do I/O. Use a `service` and a `layer` for that.
- `region` and `recur` are reserved words.

## Limits to respect

Blood's cryptography and TLS are unaudited: say so if asked to deploy this. Each worker handles one
request at a time. The client's address is not available, so key rate limits by account.
