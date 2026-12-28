# Tarva Blood (experimental)

Tarva's conventions on [Blood](https://blood-lang.org), a native-code language with no garbage
collector. This is a first slice, not a supported port: Blood 0.0.25 is a pre-alpha with no
compatibility promise, and its cryptography and TLS are unaudited. **Do not use it in production.**

| Path | What it holds |
|---|---|
| `tarva/` | The framework package, over Blood's own `http` and `sql` packages |
| `tarva_redis/` | `tarva.redis`: the cache in Redis, apart so that other apps do not build its client |
| `tarva_metrics/` | `tarva.metrics`: request counts and times for Prometheus |
| `tarva_otel/` | `tarva.otel`: sends traces to an OpenTelemetry collector |
| `apps/posts/` | The posts API that [`bench/`](../bench/README.md) measures on every port |
| `apps/accounts/` | Accounts as JSON on PostgreSQL: sessions, CSRF, reset and verification links, remember-me, two-factor login, logins with Google, GitHub or OpenID Connect, API tokens, live events and metrics, with queued and scheduled jobs |
| `apps/notes/` | Pages, forms, a login and migrations on SQLite, so it needs no other server |

## Run it

```sh
# Install Blood (macOS 15+ on Apple Silicon, or Linux), then from this directory:
blood check && blood test
blood run notes.main   # http://localhost:8000
```

To start a project of your own, run `tarva new my-app --blood` with the CLI in this branch
([`cli/`](../cli)), then `blood pkg lock` and `tarva dev`. It copies `apps/notes`, so after changing
that app copy it again: `go test ./internal/scaffold` in `cli/` prints the command.

`workspace.blood` pins the compiler. `blood` downloads that version if you have another.

## What an app looks like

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

provide { sql.pg.Pooled(pool), ApiLive, Api.Http.App, tarva.JsonErrors, tarva.RequestLog } { ... }
```

| Tarva | Here |
|---|---|
| Routes and controllers | A `service` with `@derive(http.Api)`, and a `layer` that implements it |
| Middleware | A layer that wraps `http.App`. The last one listed is the outermost |
| `abort(404)`, exceptions | `fail tarva.not_found()`, `fail tarva.abort(status, message)` |
| Maintenance mode | `down --retry=60 --secret=... --except=/up` and `up`, with the `tarva.MaintenanceMode(config)` layer after `StartSession` |
| CORS | `tarva.HandleCors(tarva.CorsConfig.from_env())`, with the `CORS_*` variables of the other ports, but exact origins only: no patterns |
| Public files | `tarva.PublicFiles(tarva.PublicFilesConfig.from_env())` serves `public/`, or `APP_PUBLIC_DIR`, when no route matches |
| Security headers | `tarva.SecurityHeaders(tarva.SecurityHeadersConfig {})`; HSTS and a content security policy are yours to set |
| Error pages | The `JsonErrors`, `ErrorPage.Plain` and `HtmlErrors` layers: a page for browsers, JSON for others |
| Models | `@derive(sql.Table)`, plus `find_or_fail`, `get`, `first`, `count`, `paginate`, `create`, `update`, `delete` |
| Timestamps, soft deletes | Filled and followed when the model has `created_at`, `updated_at` or `deleted_at` |
| Optimistic locking | `update_if_version` (409) |
| Relations | `has_many`, `belongs_to_many` with `attach`, `detach` and `sync`, `find_many`, `count_by`, `sum_by`: one query for a whole list |
| Factories and seeders | Plain functions with `tarva.Fake` |
| Validation | `tarva.Input`: read each field, then `input.validate()?` answers 422 with every error |
| Form requests | `impl tarva.FormRequest`, then `tarva.form<T>(body)?` |
| `DB.transaction` | `tarva.transaction`, with queries inside `provide { sql.InTx(tx) }` |
| Sessions | `tarva.Session`, kept in the database by `tarva.DatabaseSession` and `tarva.StartSession` |
| CSRF protection | `tarva.VerifyCsrf`, listed before `StartSession`; `csrf_except` in `SessionConfig` lists paths to let through |
| Auth | `tarva.login(id)`, `logout()`, `user_id()`, `require_user<User>()` (401) |
| Guarded route groups | `@http.mount` a second service, and call `tarva.require_login` first |
| Policies | A function of the user and the model, with `tarva.authorize(owns(user_id, note))?` (403) |
| Forms | `tarva.Input.form`, `validate_or_back(path)`, `old(field)`, `field_error(field)`, `csrf_field` |
| File uploads | `Input.form` reads them: `input.required_file(field, rules)`, `optional_file`, `files(field, max, rules)`, then `file.store(folder)`. `max_body` on the route raises its 1 MB limit |
| Views | Blood's `html.Buffer`, which escapes text and attributes |
| Migrations | `tarva.migrate` with a list of `sql.Migration`; it also creates this package's tables |
| Mail | `tarva.Mailer.send`, text with an optional HTML part, with a `Mailer.Ses`, `Mailer.Smtp` (STARTTLS or TLS, with a login) or `Mailer.Log` layer |
| Notifications | `tarva.notify(user_id, type, data, mail)` for the list in the app and an email with it, `queue_mail(mail)` for email alone, then `notifications`, `unread_notifications`, `read_notification`. No Slack or SMS |
| Password resets | `create_reset_token(email)`, `use_reset_token(email, token)`, `logout_everywhere(user_id)` |
| Remember me | `tarva.remember_me()` after `login`, with the `tarva.RememberLogin` layer after `VerifyCsrf` |
| Email verification | `create_verification_token(id, email)`, `use_verification_token(id, email, token)`, `require_verified(...)` (403) |
| Encryption | `Crypt.encrypt` and `Crypt.decrypt` with the `Encrypter(keys)` layer: `APP_KEY`, `APP_PREVIOUS_KEYS`, and the TypeScript port's AES-256-GCM format |
| Signed webhooks | `tarva.webhook(url, secret, body)` to send, `tarva.check_webhook(req, secrets)` to receive, with the other ports' HMAC headers |
| Two-factor login | `start_two_factor`, `confirm_two_factor`, then `begin_login(id)` and `finish_login(code)` in place of `login`, with recovery codes |
| Social login, OpenID Connect | `oauth_redirect(name)`, `oauth_user(name, code, state)`, `link_oauth`, with the `tarva.OAuthProviders([...])` layer: `google`, `github`, or `discover(name, issuer, client)`. `tarva.FakeOAuth(user)` in tests |
| API tokens | `create_api_token(id, name, abilities)`, `require_token(req, ability)`, `api_tokens`, `revoke_api_token` |
| Rate limits | `tarva.throttle(key, max, seconds)` (429) and `clear_attempts(key)` |
| Queues | `tarva.dispatch(name, payload)`, a `tarva.Jobs` layer, and `run_queue_worker` |
| Scheduler | `tarva.run_due` with a list of `tarva.Scheduled` cron lines, in UTC |
| Cache and locks | `cache_get`, `cache_put`, `remember`, `lock`, `unlock`, over `Cache.Database`, `Cache.Memory` or `RedisCache` |
| File storage | `Storage.put`, `read`, `exists`, `remove`, `files(folder)` and `download`, over `Storage.Local` or `Storage.S3`, whose `config.temporary_url(path, seconds)` makes a link to one file. The [`aws`](https://github.com/adonm/blood-aws) package signs the requests |
| Events | `tarva.emit(name, payload)` and an `Events` layer, before `emit` returns; use a job for later |
| Broadcasting | `tarva.broadcast(channel, event, payload)`, and a route that answers `tarva.event_stream([channel])`, served with `serve_live` or `serve_live_worker` |
| Datastar | The separate [`blood-datastar`](https://github.com/logres-io/blood-datastar) package, and `tarva.broadcast_patches(channel, patches)` |
| Inertia | The separate [`blood-inertia`](https://github.com/logres-io/blood-inertia) package, with `tarva.render_page(mut page)` and the `tarva.HandleInertia` layer for errors in the session, or `inertia.HandleSsr` and `tarva.KeepFormErrors` to render on the server |
| Metrics | The `tarva.metrics.Measure(meters, token)` layer answers `GET /metrics` for Prometheus |
| Traces | The `Tracer` and `Traced` layers, `tarva.span(name, work)` for a step, `tarva.traceparent()` for other services |
| OpenTelemetry | `tarva.otel.export_traces(exporter, traces, stop)` on a thread of its own, set up by the `OTEL_*` variables |
| Dashboard | The `Dashboard(config, traces)` layer: failed jobs, traces and routes at `/_tarva`, for `DASHBOARD_USERS` only |
| Feature flags | `tarva.feature(name, scope)` keeps each answer of your `Features` layer; `rollout`, `set_feature`, `purge_feature` |
| Localization | `tarva.t` and `tarva.choice` from a `Catalog` of JSON messages; `SetLocale` picks each visitor's language |
| Workflows | An actor for each one, with the separate [`blood-actor`](https://github.com/logres-io/blood-actor) package |
| Coding agents | `tarva skills:install`; the guide is `cli/internal/scaffold/skills/blood.md` |
| Console | `tarva.command()`, `run_command` and `print_routes`; `tarva make:model` and `make:migration` in the CLI |
| Password hashing | `tarva.hash_password`, `check_password`: Argon2id, compatible with the TypeScript port on Bun |
| Tests | `tarva.Browser`, with `acting_as(user_id)`; for a fake, provide another layer such as `sql.sqlite.Memory` |

## Limits to know about

- **A runtime trap stops the server.** Integer overflow or an index out of range in a handler ends
  the process (exit 101), so run it under a supervisor.
- **One request at a time per worker.** A worker waits for its query, so run about as many workers
  as database connections. On macOS the kernel gives every connection to one worker, so measure
  concurrency on Linux.
- **A database connection that drops during a query costs a 500.** The pool replaces one that dropped
  while idle, as long as the server closed it. For one that went silent, set `test_on_checkout` in
  `sql.pg.PoolConfig`, for one more round trip per query.
- **Every visitor without a session cookie adds a row** to `tarva_sessions`, so keep `StartSession`
  off a public API and run `tarva.prune_sessions()` on a schedule.
- **Two requests that change one session at once**: the later save wins, as in Laravel. A logout
  always wins.
- **Rate limits cannot use the client's address**, which Blood's server does not pass on. A limit
  per email also lets anyone who knows an address hold up its logins for a minute at a time.
- **A job may run twice**, after its worker dies or when it takes over 90 seconds. Run workers in
  their own process, since a trap in a job ends it.
- **`Mailer.Smtp` needs TLS 1.3**, on Blood's unaudited implementation. On ports other than 587 and 465 it does
  not encrypt unless `MAIL_ENCRYPTION` says so. A job that is tried again can send a message twice.
- **Encryption needs `APP_KEY`.** Lose it and what it encrypted is gone, two-factor secrets included, though
  recovery codes still work. Two-factor secrets from before encryption stay as they were until the user sets it up again.
  Blood's cryptography is unaudited.
- **ID tokens are not read**, since Blood has no public RSA check. A login elsewhere asks the provider's userinfo endpoint over
  TLS instead, so a provider without one does not work, and neither does Entra for many tenants at once.
- **A signed webhook can be sent again** by someone who saw it, for five minutes. Only the shared-secret signatures of
  the other ports are here, not the public-key ones.
- **Middleware wraps a whole app**; a group adds its own checks where it is mounted.
- Session cookies are `Secure`. Over plain HTTP, other than `localhost`, set
  `SESSION_SECURE_COOKIE=false`.
- Building on Linux needs Clang 19 or later, though Blood asks for 16: 0.0.20 emitted an LLVM
  intrinsic that Clang 16 refuses, and later versions were not tried with it.
- **S3 and Redis hold the worker** until they answer. S3 opens a connection for each call and reads
  the whole file into memory.
- **A lock ends after its seconds**, even if its holder is still working, so give it enough.
- **Broadcasts are server-sent events, not the Pusher protocol** of the other ports, so there are no
  presence channels or messages from the browser. Every server reads every event from the database
  ten times a second while anyone listens. An event from a transaction open for over 30 seconds can
  be lost, and a browser can catch up on the last hour, 500 events at most.
- **A stream stays open after a logout**, until the page closes: access is checked when it starts.
- **A public file is read into memory for each request**, up to 16 MB, so put a busy site's files behind a CDN.
- **An uploaded file is in memory until its request ends**, so set `max_body` no higher than you need.
- Metrics are counted for each process.
