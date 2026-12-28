---
title: Tarva Blood (Experimental)
lead: Tarva's conventions on Blood, a native-code language without a garbage collector. A preview to try, not a port to depend on.
---

:::warning Experimental
Blood is a pre-alpha language with no compatibility promise, and its cryptography and TLS have not been audited. Do not run Tarva Blood in production. It is not part of a Tarva release, and it does not follow the version of these docs.
:::

## Start a Project

You need [Blood](https://blood-lang.org) (macOS 15 or later on Apple Silicon, or Linux with Clang 19), and the [`tarva` CLI](../installation/):

```sh
tarva new my-app --blood
cd my-app
blood pkg lock     # once, and after changing package.blood
tarva dev          # http://localhost:8000, rebuilt on every change
```

The project is a small notes app: pages, forms, a login, a queue, a schedule and a SQLite database.

| Command | What it does |
|---|---|
| `tarva test` | Runs the tests |
| `tarva make:model Tag name:string -m` | Writes a model and the migration for its table |
| `tarva make:migration add_slug_to_tags_table` | Writes a migration to fill in |
| `tarva migrate`, `tarva db:seed` | Updates the database, or adds data for development |
| `tarva route:list` | Prints the routes |
| `tarva down`, `tarva up` | Closes the app to visitors, and opens it again |
| `tarva queue:work`, `tarva schedule:work` | Runs jobs, or queues the scheduled ones, until you stop it |
| `tarva skills:install` | Updates the guide for coding agents in `.agents/skills/tarva/` |
| `tarva build` | Builds one executable, which takes the same commands: `dist/my-app queue:work` |

An app applies its migrations when it starts and refuses one that has changed since. So `make:migration` adds its line to `migrations.blood` as a comment: write the migration first, then uncomment it.

## Routes and Handlers

Routes are a `service`, and a `layer` implements it. A function lists the services it needs and the ways it can fail, and the compiler checks both:

```blood
@derive(http.Api)
@http.Api(prefix: "/api")
pub service Api {
    @http.get(path: "/posts/{post}")
    fn show(post: str) -> Post fails { http.Answered }
}

pub layer ApiLive: Api needs { sql.Db, std.Log } {
    fn show(post: str) -> Post fails { http.Answered } {
        tarva.find_or_fail<Post>(tarva.route_id(post)?)?
    }
}
```

`fail tarva.abort(status, message)` stops a request, as `abort()` does in the other ports. Middleware is a layer around the app, and the last one listed is the outermost.

List `tarva.JsonErrors, tarva.ErrorPage.Plain, tarva.HtmlErrors` after the app, as new projects do. A browser then gets a page for an error, and other clients and paths under `/api` get `{"message": "..."}`. Clients see the message you pass to `abort`, so put no secrets in it. For pages in your own style, write a layer and list it in place of `ErrorPage.Plain`:

```blood
layer ShopErrors: tarva.ErrorPage {
    fn render(status: u16, message: str) -> html.Html {
        let out = html.Buffer.new()
        out.element("h1", [], if status == 404 { "We cannot find that page" } else { "Something went wrong" })
        out.element("p", [], message)
        out.finish()
    }
}
```

## Public Files, CORS and Security Headers

New projects list the first and the last of these layers in `main.blood`. Add `HandleCors` when pages on another site call your app:

```blood
provide {
    tarva.DatabaseSession(session), WebLive, Web.Http.App, tarva.VerifyCsrf(session), tarva.StartSession(session),
    tarva.JsonErrors, tarva.ErrorPage.Plain, tarva.HtmlErrors,
    tarva.PublicFiles(tarva.PublicFilesConfig.from_env()),
    tarva.HandleCors(tarva.CorsConfig.from_env()),
    tarva.SecurityHeaders(tarva.SecurityHeadersConfig { content_security_policy: "default-src 'self'" }),
    tarva.RequestLog,
} { ... }
```

`PublicFiles` serves the folder `public`, or `APP_PUBLIC_DIR`, when no route matches. It answers with an `ETag`, ranges and `304`s, and browsers keep files under `/build/assets/` for a year. Paths with a part that starts with a dot, such as `/.env`, are never served. A file is read into memory, so one over 16 MB answers 413 unless you raise `max_bytes`. `tarva build` makes only the executable: deploy the `public` folder beside it.

`HandleCors` allows nobody until `CORS_ALLOWED_ORIGINS` lists sites, such as `https://app.example.com,https://admin.example.com`. The other settings are `CORS_PATHS` (such as `api/*`), `CORS_ALLOWED_METHODS`, `CORS_ALLOWED_HEADERS`, `CORS_EXPOSED_HEADERS`, `CORS_SUPPORTS_CREDENTIALS` and `CORS_MAX_AGE`. Unlike in the other ports, origins are compared exactly, and `*` together with credentials allows nobody.

`SecurityHeaders` sends `X-Content-Type-Options`, `X-Frame-Options` and `Referrer-Policy`, and `Strict-Transport-Security` and `Content-Security-Policy` when you set them. A route that sets one of these itself keeps its own.

## Maintenance Mode

`down` answers every request with a 503 until `up`, and both work while the database is away. On a server, run them with the built app, in the folder it serves from:

```sh
dist/my-app down --retry=60 --secret=let-me-in-42 --except=/up,/webhooks/*
dist/my-app migrate
dist/my-app up
```

`--retry` sets `Retry-After`, `--except` lists paths that stay open, and opening `/let-me-in-42` lets that browser in for 12 hours. The page is your `ErrorPage`, and files in `public/` are still served. Requests are refused by the running server, so nothing restarts. Queue workers and the schedule keep going: stop them yourself if the migration needs it.

The app is down while the file `storage/framework/down` exists, or the one `MAINTENANCE_FILE` names. Each server has its own, so run `down` on all of them. In a project older than this, add the layer after `tarva.StartSession` and call `tarva.maintenance_command` before `main.blood` opens the database:

```blood
tarva.StartSession(session), tarva.MaintenanceMode(tarva.MaintenanceConfig.from_env()), tarva.JsonErrors,
```

```blood
if tarva.maintenance_command(tarva.command()) catch { e => fail Stopped { reason: e.reason.clone() } } { return }
```

## Models and Relations

```blood
@derive(sql.Table, std.Json)
@sql.Table(name: "posts")
pub struct Post { id: i64, user_id: i64, title: str }

fn rename(id: i64, title: str) -> Post needs { sql.Db, std.Log, std.sys.Clock } fails { http.Answered } {
    tarva.update<Post>(id, ["title"], [sql.text(title)])?
}

fn posts_by_user(ids: [i64]) -> Map<i64, Vec<Post>> needs { sql.Db, std.Log } fails { http.Answered } {
    tarva.has_many<Post>("user_id", ids, |p| p.user_id)?
}
```

- `find`, `find_or_fail`, `get`, `first`, `count`, `paginate`, `create`, `update` and `delete` work on any model.
- `create` and `update` fill `created_at` and `updated_at` if the model has them. A `deleted_at` field turns on soft deletes.
- `update_if_version` answers 409 when someone else saved the row first.
- `has_many`, `belongs_to_many` and `find_many` load a relation for a whole list with one query. There is no lazy loading.

## Validation

A form request decides who may send a form and what it must hold. All errors come back together, as a 422:

```blood
pub struct StorePost { title: str, tags: Vec<str> }

impl tarva.FormRequest for StorePost {
    fn authorize(user_id: Option<i64>) -> bool { user_id is .Some(_) }
    fn read(mut input: tarva.Input) -> StorePost {
        StorePost { title: input.required_str("title", 200), tags: input.strings("tags", 5) }
    }
}

fn store(body: [u8]) -> str needs { tarva.Session } fails { http.Answered } {
    let form = tarva.form<StorePost>(body)?
    form.title.clone()
}
```

## File Uploads

`Input.form` reads forms with files too. Give the page's form `enctype="multipart/form-data"`, and its route a `max_body`, since a route takes 1 MB unless it says otherwise:

```blood
@http.post(path: "/avatar", max_body: 5_000_000)
@http.raw_body(body)
fn store(body: [u8]) -> http.Response fails { http.Answered }
```

```blood
fn store(body: [u8]) -> http.Response fails { http.Answered } {
    let input = tarva.Input.form(body)?
    let avatar = input.required_file("avatar", tarva.FileRules { types: ["png", "jpg"], max_bytes: 2_000_000 })
    input.validate_or_back("/profile")?
    let path = avatar.store("avatars")? // avatars/5f0c….png, in tarva.Storage
    ...
}
```

`optional_file` gives `.None` when nothing was sent, and `files(field, max, rules)` reads an input with `multiple`. The type comes from what the file holds, not from its name or what the browser said, and so does the extension that `store` uses. Show `avatar.name` to people, but do not use it as a path. A larger body than `max_body` answers 413 before your route runs. The file stays in memory until the request ends.

Send a file back with `tarva.download(path)`, which makes browsers save it. Do not show a user's `svg` or `html` file inside your site: it can run scripts there.

In a test, `Browser.upload` sends the form:

```blood
let res = b.upload("/avatar", [("caption", "Me")], [tarva.UploadedFile.fake("avatar", "me.png")])
```

## Accounts

`tarva.hash_password`, `check_password`, `login`, `logout` and `require_user` cover a password login. The rest builds on them:

```blood
fn login(body: [u8]) -> LoggedIn fails { http.Answered } {
    // ... check the password, then:
    LoggedIn { two_factor: tarva.begin_login(user.id, remember)? == .NeedsCode }
}

fn two_factor_challenge(body: [u8]) -> User fails { http.Answered } {
    let input = tarva.Input.json(body)?
    let code = input.required_str("code", 50)
    input.validate()?
    if tarva.finish_login(code)? is .None { fail tarva.abort(422, "The code is not right.") }
    tarva.require_user<User>()?
}
```

| Feature | How |
|---|---|
| Two-factor login | `start_two_factor` returns the secret and a link for the QR code, and `confirm_two_factor` turns it on and returns recovery codes. A user who has it on is not logged in until `finish_login` gets a code |
| Remember me | `begin_login(id, true)`, or `remember_me()` after `login`. List the `tarva.RememberLogin(config)` layer between `VerifyCsrf` and `StartSession` |
| Email verification | Mail a link with `create_verification_token(id, email)`. When `use_verification_token` says yes, set `email_verified_at` |
| API tokens | `create_api_token(id, "laptop", ["posts:read"])` returns the token once. `require_token(req, "posts:read")?` answers 401 or 403 |
| Password resets | `create_reset_token` and `use_reset_token`, then `logout_everywhere(id)`, which also ends remember-me cookies |
| Google, GitHub, OpenID Connect | `oauth_redirect` and `oauth_user`, described below |

Two-factor secrets are encrypted, so provide the `Encrypter` layer below. Ask for the password again before turning two-factor login on or off. Run `tarva.prune_tokens()` on a schedule. The [accounts app](https://github.com/logres-io/tarva/tree/main/blood/apps/accounts) uses all of it.

## Log In with Google, GitHub or OpenID Connect

`tarva.oauth_redirect` sends the browser to the provider, and `tarva.oauth_user` reads who came back:

```blood
@http.get(path: "/login/{provider}")
fn login_elsewhere(provider: str) -> http.Response fails { http.Answered }

@http.get(path: "/login/{provider}/callback")
@http.query_params(code, state)
fn login_callback(provider: str, code: Option<str>, state: Option<str>) -> http.Response fails { http.Answered }
```

```blood
fn login_elsewhere(provider: str) -> http.Response fails { http.Answered } { tarva.oauth_redirect(provider)? }

fn login_callback(provider: str, code: Option<str>, state: Option<str>) -> http.Response fails { http.Answered } {
    // None when they chose not to log in there.
    let .Some(found) = tarva.oauth_user(provider, code, state)? else { return tarva.redirect("/login") }
    let id = tarva.oauth_user_id(found)? ?? join_user(found)?
    tarva.redirect(if tarva.begin_login(id)? == .NeedsCode { "/two-factor-challenge" } else { "/" })
}
```

`join_user` is yours: it finds or makes the user, and calls `tarva.link_oauth(id, found)?` so that `oauth_user_id` knows them next time.

:::warning Joining by address
`found.email` is only there when the provider says it is verified. Join it to a user who already has that address only if they verified it in your app too. Otherwise someone can register your address first, and keep their password to the account you then use. Call `tarva.unlink_all_oauth(id)` when a password is reset, for the same reason. The [accounts app](https://github.com/logres-io/tarva/tree/main/blood/apps/accounts) does both.
:::

Add `tarva.OAuth` to what your routes need, and list the providers where the app starts, before it:

```blood
let providers: Vec<tarva.OAuthProvider> = []
if tarva.OAuthClient.from_env("GOOGLE") is .Some(client) { providers.push(tarva.OAuthProvider.google(client)) }
if tarva.OAuthClient.from_env("GITHUB") is .Some(client) { providers.push(tarva.OAuthProvider.github(client)) }

provide { http.DnsLookup, http.ClientFetch(http.ClientFetchConfig.default()), tarva.OAuthProviders(providers), WebLive, Web.Http.App, ... }
```

`from_env("GOOGLE")` reads `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` and `GOOGLE_REDIRECT_URI`, the full address of your callback route. For Keycloak, Okta, Auth0 or one Microsoft Entra tenant, `tarva.OAuthProvider.discover("sso", issuer, client)?` reads the rest from the issuer when the app starts. A provider on a private network needs `allow_private_ips: true` in the `ClientFetchConfig`. Some providers, Entra among them, do not say whether an address is verified, so `email` is empty: what they did say is in `found.raw`.

A user without a password gets `tarva.no_password()` as the hash, which nothing matches. In tests, provide `tarva.FakeOAuth(user)` and call `b.oauth("/login/google", "/login/google/callback")`.

The login uses PKCE and works once, in the browser that began it. Tarva Blood asks the provider who the user is over TLS and does not read ID tokens, because Blood cannot yet check their signatures. The worker waits for the provider's answers, at most 10 seconds for each.

## Encryption

`Crypt` encrypts with AES-256-GCM, in the same format as the TypeScript port, so either can read what the other wrote with the same key.

```bash
export APP_KEY="base64:$(openssl rand -base64 32)"
```

```blood
let keys = tarva.AppKeys.from_env()?
provide { tarva.Encrypter(keys) } {
    let token = tarva.Crypt.encrypt("payroll-secret")?
    let plain = tarva.Crypt.decrypt(token) // Option<str>
}
```

To change the key, move the old one to `APP_PREVIOUS_KEYS`, separated by commas. It still decrypts, and new values use `APP_KEY`. Keep the keys safe: nothing can read the values without them. Blood's cryptography has not been audited.

## Signed webhooks

Webhooks use the HMAC-SHA256 headers of the other ports ([Signed Webhooks](../webhooks/)). Send one from a job:

```blood
http.Client.execute(tarva.webhook(url, secret, body)?)
```

To receive them, check the request where you mount the routes:

```blood
fn hooks(mut r: http.At<Hooks.Http.Routes>) -> http.Response {
    tarva.check_webhook(r.req, [secret, old_secret]) catch { stopped => return stopped.answer.clone() }
    provide { HooksLive } { Hooks.Http.handle(mut r) }
}
```

A wrong signature, or one more than five minutes old, gets a 401. The sender has no session, so let the path past the CSRF check with `csrf_except: ["/hooks/*"]` in `SessionConfig`. The same request can arrive twice, so note the ids of events that must not happen twice.

## Cache, Locks, Files and Events

```blood
fn top_posts() -> Vec<i64> needs { tarva.Cache, sql.Db, std.Log } fails { http.Answered } {
    tarva.remember<Vec<i64>>("top-posts", 60, || { slow_query()? })?
}

fn save_avatar(user_id: i64, bytes: [u8]) needs { tarva.Storage, tarva.Events } fails { http.Answered } {
    tarva.Storage.put("avatars/$user_id.png", bytes)?
    tarva.emit<i64>("avatar.changed", user_id)?
}
```

Choose where they live once, where the app starts:

| Service | Layers |
|---|---|
| `tarva.Cache` | `Cache.Database`, `Cache.Memory(max)`, or `RedisCache` from the `tarva.redis` package |
| `tarva.Storage` | `Storage.Local(folder)`, or `Storage.S3(config)` for S3, R2 and other compatible buckets |
| `tarva.Events` | A layer you write, with a `handle` function. It runs before `emit` returns |
| `tarva.Mailer` | `Mailer.Ses(config)` for Amazon SES, `Mailer.Smtp(config)`, or `Mailer.Log` to print mail |

`SmtpConfig.from_env()` reads `MAIL_HOST`, `MAIL_PORT`, `MAIL_FROM_ADDRESS`, `MAIL_USERNAME`, `MAIL_PASSWORD` and `MAIL_ENCRYPTION`:

| `MAIL_ENCRYPTION` | Meaning | Used when it is not set |
|---|---|---|
| `starttls` (or `tls`) | Encrypts after connecting, and refuses a server that cannot | On port 587 |
| `ssl` (or `smtps`) | Encrypted from the start | On port 465 |
| `none` | Not encrypted: for a relay on this machine or a private network | On any other port |

The server needs TLS 1.3 and a certificate for the name in `MAIL_HOST` that this machine trusts. A password is never sent without encryption, except to the machine itself. `Mailer.Ses` uses HTTPS and the `AWS_*` variables. A `tarva.Mail` takes an `html` part beside its `text`.

`tarva.lock(name, seconds)` returns a token when the lock is free, and `tarva.unlock(name, token)` releases only your own.

`Storage.files("invoices")?` returns the path of every file in a folder and the folders below it. It reads them all into memory, with one request for each 1,000 files in a bucket, so keep a table of files that you search or show in pages.

For a private file in a bucket, `config.temporary_url("invoices/42.pdf", 900)?` makes a link that works for 900 seconds, at most a week. The browser then gets the file from the bucket, so check that this user may read it before you make the link. `Storage.S3` reads the usual `AWS_*` variables, with `AWS_SESSION_TOKEN` for temporary keys, and signs with the [`aws`](https://github.com/adonm/blood-aws) package.

## Notifications

`tarva.notify` adds a notification to the user's list in the app, and queues an email with it if you pass one:

```blood
let mail = tarva.Mail { to: user.email.clone(), subject: "Your order shipped", text: "Order ${order.id} is on its way.\n" }
tarva.notify<Order>(user.id, "order.shipped", order, .Some(mail))?
```

Both are saved together, so inside `tarva.transaction` they happen only if it commits. Leave the email out for the list alone, or call `tarva.queue_mail(mail)?` for email alone.

| Function | What it does |
|---|---|
| `notifications(user_id, page)` | One page of the list, newest first. `notifications(user_id, page, 15, true)` has only the unread ones |
| `unread_notifications(user_id)` | How many are unread, for a badge |
| `read_notification(user_id, id)`, `read_all_notifications(user_id)` | Marks them as read |
| `delete_notification(user_id, id)`, `delete_notifications(user_id)` | Deletes one, or all of them |
| `prune_notifications(90)` | Deletes those read more than 90 days ago. Run it on a schedule |

A user who asks for somebody else's notification gets a 404. As JSON, a notification has `id`, `user_id`, `type`, `data`, `read_at` and `created_at`; in Blood, `notification.read<Order>()?` gives the data back. To update an open page at once, also call `tarva.broadcast`.

The queue sends the mail, in a job named `tarva.mail`. New projects handle it. In an older one, add this line to `jobs.blood`:

```blood
"tarva.mail" => tarva.send_queued_mail(payload)?,
```

A queued mail waits in the database as plain text, so do not queue one that holds a password reset link: make the link in a job, as the accounts app does. There are no Slack or SMS channels.

## Live Updates

`tarva.broadcast` saves an event in the database, and every server that uses the database sends it to the browsers listening on its channel. Inside `tarva.transaction`, the event goes out only if the transaction commits. No other server is needed.

A stream is an ordinary route, so it checks access like any other:

```blood
fn order_events(order: str) -> http.Response fails { http.Answered } {
    let found = tarva.find_or_fail<Order>(tarva.route_id(order)?)?
    tarva.authorize(owns(tarva.require_user_id()?, found))?
    tarva.event_stream(["orders.${found.id}"])
}

// Elsewhere, such as in a job:
tarva.broadcast<Order>("orders.${order.id}", "OrderShipped", order)?
```

```js
const source = new EventSource("/orders/1/events");
source.addEventListener("OrderShipped", (e) => show(JSON.parse(e.data)));
```

Serve the app with `tarva.serve_live` or `serve_live_worker` instead of `serve` or `serve_worker`, and run `tarva.prune_broadcasts()` on a schedule. A browser that loses its connection catches up on what it missed. These are server-sent events, not the Pusher protocol of the other ports.

## Datastar and Inertia

Both come from packages of their own, [`blood-datastar`](https://github.com/logres-io/blood-datastar) and [`blood-inertia`](https://github.com/logres-io/blood-inertia), which work without Tarva too. Add the one you use to your `package.blood`.

For [Datastar](https://data-star.dev), collect changes to the page and answer with them, or send them to everyone on a channel:

```blood
let patches = datastar.Patches.new()
patches.html(row_of(order), "#orders", .Prepend)
patches.signals<Totals>(totals)
tarva.broadcast_patches("orders", patches)?
patches.respond()
```

For [Inertia](https://inertiajs.com), build a page and render it. List the layers `inertia.VisitState`, your app, `tarva.HandleInertia(config)`, `tarva.VerifyCsrf`, then `tarva.StartSession`:

```blood
fn index() -> http.Response fails { http.Answered } {
    let page = inertia.page("Orders/Index")
    page.prop<Vec<Order>>("orders", recent_orders()?)
    if page.deferred("stats") { page.prop<Stats>("stats", slow_stats()?) }
    tarva.render_page(mut page)
}
```

`deferred` props load after the page shows, `optional` ones only when a partial reload asks, and `merge` adds to a list the browser has. Errors from `input.validate_or_back(path)` arrive as `errors`. `inertia.vite_tags` reads the script and style tags from Vite's manifest.

To render first visits on the server, run the `ssr` script your build makes and list `inertia.HandleSsr(config, ssr)`, then `tarva.KeepFormErrors(config)`, in place of `tarva.HandleInertia`. Provide `http.DnsLookup` and `http.ClientFetch(ssr.client())` before them, with `let ssr = inertia.Ssr {}` for `http://127.0.0.1:13714`. When that server is slow or away, the browser renders the page.

## Metrics

The separate `tarva.metrics` package counts and times requests by route. Make one `Meters` before the workers start, list `tarva.metrics.Measure(meters, token)` last in each worker, and point Prometheus at `GET /metrics` with the token as its bearer token. Without a token, the route does not exist. It also reports how many jobs wait and how many have failed.

## Traces and the Dashboard

Make one `tarva.Traces` before the workers start, and close it after them. In each worker, provide `tarva.Tracer(traces)` before the app, list `tarva.Dashboard(config, traces)` straight after the app, and `tarva.Traced` last. Each request is then recorded by its route, and `tarva.span` measures a step inside it:

```blood
fn pay(order: Order) -> Receipt needs { tarva.Tracing, std.sys.Clock, std.sys.Random } fails { http.Answered } {
    tarva.span<Receipt>("charge the card", || { charge(order)? })?
}
```

A request that arrives with a W3C `traceparent` header continues the caller's trace, and every answer carries the header too. Send `tarva.traceparent()` with your own requests to other services to continue it there.

The dashboard at `/_tarva` shows the jobs that wait, the failed jobs with buttons to retry or delete them, the latest traces and the routes. It is closed to everyone but the users whose ids are in `DASHBOARD_USERS`, separated by commas; `DASHBOARD_PATH` moves it. Each server process keeps its own latest 500 spans in memory, so they are gone after a restart.

To send traces to an OpenTelemetry collector, add the separate `tarva.otel` package. Make the traces with `tarva.Traces.new(tarva.otel.UNSENT_MAX)`, and give this a thread beside the workers:

```blood
let exporter = tarva.otel.Exporter.from_env()? // None unless OTEL_EXPORTER_OTLP_ENDPOINT is set
if exporter is .Some(found) {
    provide { http.DnsLookup, http.ClientFetch(found.client()) } { tarva.otel.export_traces(found, traces, stop) }
}
```

`OTEL_SERVICE_NAME` names the app. Spans are sent once a second and when the app stops. When the collector is away they are logged as dropped, and requests are not held up.

:::note
Blood takes a closure that captures values only in a function, not straight inside a layer's own `fn`. Call `tarva.span`, `tarva.remember` and `tarva.transaction` from a function, as `pay` above does.
:::

## Feature Flags

Write one `Features` layer that decides who gets what:

```blood
layer AppFeatures: tarva.Features {
    fn decide(name: str, scope: str) -> bool fails { http.Answered } {
        match name {
            "new-checkout" => tarva.rollout(name, scope, 20), // 20% of users
            _ => false,
        }
    }
}

if tarva.feature("new-checkout", "user:$id")? { return new_checkout() }
```

The first answer for each scope is kept in the database, so a user does not switch back and forth when the rule changes. `tarva.set_feature(name, scope, on)?` overrides it for one scope, and `tarva.purge_feature(name)?` forgets every answer so that the rule decides again.

## Localization

Fill a catalog from JSON, then provide `tarva.Translations(catalog)` before the app in each worker, and `tarva.SetLocale(["en", "af"])` after it:

```blood
let catalog = tarva.Catalog.new("en")
catalog.add("en", r#"{"cart": {"title": "Hello, :name", "items": "{0} Nothing|{1} One item|[2,*] :count items"}}"#)?
catalog.add("af", r#"{"cart": {"title": "Hallo, :name"}}"#)?

tarva.t("cart.title", [("name", user.name)])
tarva.choice("cart.items", 3)
```

`SetLocale` picks the language from `?lang=`, then from the browser's `Accept-Language`, then the first in the list. For a language the user saved, call `tarva.Lang.set_locale(user.locale)` in the handler. A message missing from `pt-BR` is looked up in `pt`, then in the fallback. Messages are not escaped, so add them to a page with `HtmlBuf.text`, which does it.

## Actors and Workflows

The separate [`blood-actor`](https://github.com/logres-io/blood-actor) package keeps small pieces of state, such as one order, in your database. An actor handles one message at a time, however many servers run, and its state, messages, timers and outside calls are saved together:

```blood
@derive(std.Json, Default)
pub struct Order { step: str }

@derive(std.Json)
pub enum OrderMsg { Place { cents: i64 }, Charged, Expired }

impl actor.Actor<OrderMsg, str> for Order {
    fn kind(_probe: Option<Order>) -> str { "order" }

    fn receive(mut me: Order, message: OrderMsg, mut ctx: actor.Context) -> str fails { actor.Refused } {
        match message {
            .Place { cents } => {
                me.step = "charging"
                ctx.effect<i64>("charge", cents)
                ctx.tell<Order, OrderMsg, str>(ctx.id, OrderMsg.Expired, 86_400_000)
            },
            .Charged => { if me.step == "charging" { me.step = "paid" } },
            .Expired => { if me.step == "charging" { me.step = "expired" } },
        }
        me.step.clone()
    }
}
```

`receive` cannot do I/O: the compiler refuses it. A message changes its actor once, even if a worker is killed. An outside call happens at least once, always with the same key, so use services that accept an idempotency key. The [package's README](https://github.com/logres-io/blood-actor) has the rest.

## Testing

A test provides other layers, so there is nothing to mock. The `Browser` keeps cookies and sends the CSRF token:

```blood
test "a guest is sent to the login page" {
    provide { std.sys.Clock.Live, std.sys.Random.Live, std.Log.Null, sql.sqlite.Memory, tarva.DatabaseSession(tarva.SessionConfig {}), WebLive, Web.Http.App, tarva.StartSession(tarva.SessionConfig {}) } {
        migrate()?
        let guest = tarva.Browser.new()
        assert guest.get("/notes").status == 303
    }
}
```

## What Is Missing

Three differences matter when you run it:

- **A trap ends the process.** An integer overflow or an index out of range in a handler stops the server, so run it under a supervisor.
- **Each worker handles one request at a time**, and waits for its query, S3 request or Redis command.
- **Rate limits cannot use the client's address**, because Blood's HTTP server does not pass it on.

The full list of limits is in the [README](https://github.com/logres-io/tarva/tree/main/blood).
