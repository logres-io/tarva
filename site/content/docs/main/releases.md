---
title: Release Notes (main)
lead: Upcoming changes tracked on the Tarva main development branch ahead of the next tagged release.
---

## Shipped on `main`

### Verified Addresses Only from Social Logins (Java & TypeScript, v0.11.0)
- **Security fix, and a change in behaviour:** `email` on an `OAuthUser` is now empty unless the provider says the address is verified. Before, `GoogleProvider` and `GenericOAuthProvider` passed on any address, and TypeScript's `GitHubProvider` could fall back to an unverified one. An app that finds its users by address could then let someone into another person's account. If you know that a provider's addresses can be trusted without `email_verified`, read them from `raw`.
- `GitHubProvider` now always asks for the list of addresses, which needs the `user:email` scope. It is there by default, but add it if you set `scopes` in `OAuthConfig` yourself. See [OIDC](../oidc/).

### Log In with Google, GitHub or OpenID Connect (Blood, v0.11.0)
- `tarva.oauth_redirect` and `tarva.oauth_user` log users in with an account elsewhere, `link_oauth` remembers whose it is, and `OAuthProvider.discover` sets up any OpenID Connect provider from its issuer. See [Blood](../blood-accounts/).

### Notifications (Blood, v0.11.0)
- `tarva.notify` keeps a list of notifications for each user and can queue an email with each one, both in one transaction. `tarva.queue_mail` queues an email alone. In an older project, add the `tarva.mail` line to `jobs.blood`. See [Blood](../blood-jobs/).

### Maintenance Mode (Blood, v0.11.0)
- `down` answers every request with a 503 until `up`, with `--retry`, `--secret` and `--except`. New projects have it; in an older one, add the layer and the call. See [Blood](../blood-operations/).

### File Uploads (Blood, v0.11.0)
- `Input.form` reads `multipart/form-data`. `required_file`, `optional_file` and `files` check the type by what a file holds, and `file.store(folder)` saves it under a random name. `Browser.upload` sends files in tests. See [Blood](../blood-routing/).

### Public Files, CORS and Security Headers (Blood, v0.11.0)
- `PublicFiles` serves the `public` folder, `HandleCors` lets pages on other sites call the app, and `SecurityHeaders` turns on protections in the browser. New projects have the first and the last; in an older one, add them after `tarva.HtmlErrors`. See [Blood](../blood-routing/).

### Blood 0.0.25 (Blood, v0.11.0)
- Tarva Blood now needs Blood 0.0.25, `blood-datastar` v0.2.0 and `blood-inertia` v0.3.0. To move an app, set the new version, add `Dep { name: "html", source: .Blood, caps: [] }`, and rename what Blood renamed: `http.HtmlBuf` is `html.Buffer`, with `element`, `void_element`, `raw_trusted` and `html` for `elem`, `void_elem`, `raw` and `safe`; `http.SafeHtml` is `html.Html`; `Web.App` is `Web.Http.App`, and the same for `Routes`, `Client` and `handle`; `@http.api(...)` is `@http.Api(...)`.
- A PostgreSQL connection that the server closed while it was idle no longer costs a 500: Blood's pool replaces it first.
- `traceparent` headers of later W3C versions are understood.

### Filling the Gaps (TypeScript, v0.10.0)
- **S3:** `S3Disk` has `putStream` and `readStream`, which do not hold the file in memory, and `visibility` and `setVisibility`. See [File Storage](../filesystem/).
- **Relations:** `morphToMany` and `morphedByMany` connect several models through one pivot table. See [Relationships](../relationships/).
- **Batches:** `progress(callback)` runs after each job that succeeds. See [Queues](../queues/).
- **`queue:work`:** `--concurrency`, `--retry-after` and `--max-time`, as in Java.
- **Changed:** `detach(relation, id, [])` detaches nothing. Before, an empty list detached everything, as leaving it out does.

### Remember Me on Several Devices (Java, v0.10.0)
- **Changed:** logging in with "remember me" on a second device no longer forgets the first, as in TypeScript. Logging out, or a new password, still ends it on all devices. No database change is needed. See [Authentication](../authentication/).

### Security Fixes (Java & TypeScript, v0.9.0)
- **Two-factor login:** passing the check counted for the session, not the user. Someone who passed it, then logged in as another user in the same session, was not asked for that user's code. The check now belongs to the user who passed it.
- **SMTP (Java):** `SmtpMailer` did not check that the server's certificate was for `MAIL_HOST`, so someone in between could have read the mail and the password. If sending now fails, use the host name that is on the certificate.
- **Log out other devices (TypeScript):** `Session.destroyOthers()` did nothing with `RedisSessionStore`, or with an `AuthSession` that has its own `sessionKey`. Sessions saved before the upgrade are found once they are saved again.
- **Password reset:** two requests at the same moment could both use one link. A custom Java `PasswordTokenStore` should implement `consume` in one atomic step.
- **Route examples:** several pages set middleware inside `group(...)`, where it protects nothing. If you wrote `web.middleware(...)` as the first line of a group, move it in front: `router.middleware(...).group(...)`.
- **Password hashes:** Node.js 24.7 and later verify the `argon2id` hashes that Bun makes, so an app can move from Bun to Node.js.
- `encryptCookies` (TypeScript) leaves `XSRF-TOKEN` readable, as clients such as Axios need.
- **Logging out (TypeScript):** when an app called `regenerate()` after `logout()`, the session that was logged out stayed valid on the server. It now ends.

### CLI (v0.9.0)
- **Java download (changed):** `tarva jdk --install`, and the automatic download for a Java project, get Amazon Corretto 27 and refuse a file without the published SHA-256 checksum. Before, they got Eclipse Temurin and checked nothing; its download service went offline on 24 December 2026 over a security incident. A Temurin that is already in `~/.tarva/jdks` is still used.

### Sessions and Files (Java & TypeScript, v0.9.0)
- **Sessions (TypeScript, changed):** a session lasts `ttlSeconds` from the last request, as in Java. Before, it was from the last change, so someone who only read pages was logged out. A session store of your own can have a `touch(id, ttlSeconds)` method to make this cheaper.
- **Remember me (TypeScript):** logging in on a second device no longer forgets the first. A `RememberTokenStore` of your own needs a `findByToken` method for this. See [Authentication](../authentication/).
- **ULID users (Java):** `ModelUserProvider` works with `@UlidKey` models. Before, nobody with such a key stayed logged in.
- **S3 (Java):** `putStream` and `readStream` no longer hold the whole file in memory, and neither does `bodyFile` of the HTTP client. `visibility` tells the truth; before, it was always `PRIVATE`.
- **Temporary URLs of a local disk:** Java's new `TemporaryFiles` middleware answers them, uploads included. `url` in Java encodes spaces and other special characters. In TypeScript, `verifyTemporaryUrl` works when `baseUrl` is only a path, such as `/storage`. See [File Storage](../filesystem/).
- **Local disk (TypeScript):** `readStream` reads at the client's pace. An upload that breaks off no longer leaves a temporary file behind on Bun.
- **IPv6 (TypeScript):** the `ip` and `ipv6` rules accept short forms such as `2001:db8::1`.

### Mail and Notifications (Java & TypeScript, v0.9.0)
- **Attachments (TypeScript):** SMTP, Resend and SES left them out without an error. They are now sent.
- **Names and alphabets:** addresses such as `Ada <ada@example.com>` work with TypeScript's SMTP mailer. Subjects, names and file names outside ASCII are encoded in both languages. Java mail now has a `Date` and a `Message-ID`, which spam filters look for.
- **SMTP (TypeScript):** sending fails when the server hangs up or is silent for 30 seconds; before, it could wait forever. **Changed:** port 587 uses STARTTLS unless `starttls` is `false`, and an address with a line break is refused.
- **Failover (Java, changed):** the default no longer ends with `log`, which counted mail as sent that nobody got. It also includes SMTP now.
- **Queued mail (TypeScript):** `registerQueuedMail(queue, mailer)` lets a separate worker process send it. See [Mail](../mail/).
- **SMS (Java):** a message that Vonage refuses is now an error. Vonage answers `200` for those too.

### Scheduler (Java & TypeScript, v0.9.0)
- **TypeScript:** a failing task no longer stops the other tasks or `schedule:work`. Tasks run at the start of each minute, so none is skipped when another takes longer than a minute. `withoutOverlapping()` works without a cache within one process; before, it did nothing.
- **TypeScript:** new helpers, as in Java: `everyTwoMinutes`, `everyThreeMinutes`, `everyFourMinutes`, `hourlyAt`, `everyTwoHours`, `everyThreeHours`, `everyFourHours`, `everySixHours`, `twiceDaily`, `monthlyOn`, `quarterly`, `yearly` and `dailyAt("08:30")`. `schedule:work` also takes `--max-ticks`.
- **Java:** `schedule.exec(name, command, process -> process.timeout(...))` sets a time limit other than 60 seconds. See [Scheduling](../scheduling/).

### Several Servers on One Database (Java & TypeScript, v0.9.0)
- **Deadlocks:** an insert, update or delete outside a transaction runs again, up to 5 times, when the database undid it to end a deadlock. Before, a busy MySQL server could fail a request that only used the cache. Java also waits for a random moment before it retries a transaction.
- **Locks, counters and limits:** on PostgreSQL and MySQL, servers that asked at the same moment could get duplicate-key or deadlock errors from cache locks, `add`, counters and rate limits. A semaphore could give out more permits than it has. In TypeScript, a rate limit could let too many requests through, counters and batches could lose updates, and a batch could then never finish.
- **SQLite (TypeScript):** two transactions at the same moment failed with "cannot start a transaction within a transaction", and a write by another request could be undone with a transaction it was not part of. Transactions now take turns, and other writes wait for them.
- **New:** `insertOrIgnore` in the TypeScript query builder and `Query.insertIfAbsent` in Java insert a row unless its key is taken.

### Queue Reliability (Java & TypeScript, v0.9.0)
- **Changed (Java):** jobs in chains and batches use their own tries, backoff, queue and connection. Before, they ran once, on the default queue. A job without `tries` is now tried three times there too, as everywhere else.
- **Workers:** a Java worker keeps running when the database or Redis is away for a moment, or when a job throws an `Error`. A job that stops its worker is not started again after its last try.
- **Retrying failed jobs:** TypeScript keeps the context, the tries and the rest of the chain. A failed job of a Java batch now runs again; before, nothing happened if the batch was cancelled.
- **Chains and batches (TypeScript):** a chain is not lost when its worker stops between two steps. An error in a batch callback is logged, and no longer counts as a failed job.
- **SQS:** delays of more than 15 minutes work, failed jobs can be kept in a database, and TypeScript can use a queue per name (`queueUrls`). See [Queues](../queues/).
- **Workflows:** `resumeDueTimers()` in TypeScript resumes the others when one fails. Java's `Workflows.find` returns null for an unknown id with the database store, as documented; before, it threw.
- **MySQL:** new queue, workflow, cache and TypeScript session tables hold more than 64 KB per value, and `binary()` in Java creates a `longblob`. TypeScript migrations have `longText()`. Change existing tables yourself if you need it, for example `ALTER TABLE jobs MODIFY payload LONGTEXT NOT NULL` (`tarva_jobs` and `envelope` in TypeScript).

### Error Pages for Browsers (Blood, v0.9.0)
- The new `HtmlErrors` layer answers a browser's error with a page, and leaves JSON for other clients and paths under `/api`. Use `ErrorPage.Plain` or a layer of your own for the page. New projects have it; in an older one, add `tarva.ErrorPage.Plain, tarva.HtmlErrors` after `tarva.JsonErrors`. See [Blood](../blood-routing/).

### Encrypted Mail with a Login (Blood, v0.9.0)
- `Mailer.Smtp` now encrypts with STARTTLS or TLS from the start, checks the server's certificate, and logs in with `AUTH PLAIN` or `AUTH LOGIN`, so it works with mail providers and not only with a private relay. Set `MAIL_ENCRYPTION`, `MAIL_USERNAME` and `MAIL_PASSWORD`. See [Blood](../blood-jobs/).
- **Changed:** port 587 now uses STARTTLS and 465 uses TLS unless `MAIL_ENCRYPTION` is `none`. `SmtpConfig.from_env()` can fail with `MailFailed`, and `Mailer.Smtp` also needs `std.sys.Random` and `std.sys.TlsRoots`.

### Large Public Files (TypeScript, v0.9.0)
- Public files over 2 MiB are sent from disk at the client's pace, on Bun, Node.js and uWebSockets.js. Before, each request read the whole file into memory.
- `serveFileWithRange(request, path, contentType)` does the same for your own files, with `Range` support.
- Public files have a `Last-Modified` date, and `If-Range` works as in Java.
- **Fixed:** uWebSockets.js sent `Content-Length` twice when a response set it, as every range did, and an error while sending could stop the process.

### Large Public Files (Java, v0.9.0)
- **Fixed:** a `Range` of more than 2 MiB was sent with both a `Content-Length` and chunked encoding, which strict clients and proxies refuse. The part now goes out from disk with its length.
- Public files over 2 MiB are no longer read into memory for each request.
- Public files have a `Last-Modified` date, and a range request with `If-Range` gets the whole file when it has changed, so a resumed download cannot mix two versions. `ByteRanges.serveFile` and `serveBytes` take the date too.

### Packages Are Now `@tarvajs/*` (TypeScript, v0.8.1)
- The TypeScript packages have a new npm scope: `@tarva/core` is now `@tarvajs/core`, and so on for all ten. The old scope belongs to someone else, and Tarva was never published there.
- **Upgrade:** replace `@tarva/` with `@tarvajs/` in your imports and `package.json`, then install again. `tarva` still recognizes projects that use the old names.
- `uWebSockets.js` comes from GitHub, not npm, so each Node.js app now lists it itself, as new projects do. Add `"uWebSockets.js": "github:uNetworking/uWebSockets.js#v20.72.0"` to `optionalDependencies`, and `allow-git=root` to `.npmrc` for npm 12. Without it the app runs on `node:http`.
- New projects depend on the packages of the same version as the CLI.

### Gradle Wrapper in New Projects (Java, v0.8.1)
- **Fixed:** `tarva new` now adds the Gradle 9.2 wrapper to Java projects, so `tarva dev` and `tarva test` work without Gradle installed. In a project made with 0.8.0 or earlier, run `gradle wrapper --gradle-version 9.2.0` once, or copy `gradlew`, `gradlew.bat` and `gradle/wrapper/` from a new project.

### Durable Workflows on Several Servers (Java & TypeScript, v0.8.0)
- Servers that share a workflow store no longer overwrite each other. Before, a signal could be lost while another server ran the workflow, two servers could run the same step, and a workflow cancelled during a step could go on to complete. One server now holds a renewable lease on a workflow, and `resumeDueTimers()` also takes over from servers that stopped. See [Durable Workflows](../workflows/).
- A step is not repeated because saving its result failed, and a signal that is sent again no longer changes what a replay sees (Java).
- TypeScript steps that return nothing no longer run again at each replay from a database, and workflows can be stored in MySQL.
- **Upgrade:** `DatabaseWorkflowStore.ensureTable()` adds the new columns. Stop servers with the older version first. A `WorkflowStore` of your own must implement the new `save`, which checks the version, and `findAbandoned`.
- `Schema.hasColumn(table, column)` is new in TypeScript.

### Console, Generators and a Working Starter (TypeScript, v0.8.0)
- `tarva migrate`, `db:seed`, `queue:work`, `route:list` and the other commands now work in TypeScript projects. They run `src/console.ts`, which new projects have. To add it to an older project, see [Project Structure](../structure/).
- All 16 `make:*` generators work in TypeScript projects, and `tarva skills:install` installs a guide for coding agents. See [Console](../console/).
- New projects have a database, migrations and a queue set up, with a test helper that gives each test its own database. On Node.js they now start: before, `tarva dev` and `tarva test` could not find the app's own files. Use Node.js 22.18 or later.
- **Fixed:** pages with Inertia 3 did not start in a browser. A root template of your own should use `inertiaMount(page)` for its markup. See [Inertia](../inertia/).
- **Fixed:** `queue:work` and `schedule:work` stopped as soon as there was nothing to do. They now wait for work until they are told to stop.
- **Fixed:** console commands and seeders run inside the app, so they can use `DB`, models and other services.
- **Fixed:** stopping `tarva dev` on Node.js could leave the server running and its port taken.

### All UI Components (TypeScript, v0.8.0)
- `UiKit` in `@tarvajs/ui` has every component of the Java kit, with the same props and the same HTML: tables with toolbars and paging, dialogs, drawers, menus, form fields, pick lists, charts, a calendar, a command palette, workflow progress and more. The same test cases check both. `Kit` is unchanged. See [Views](../views/#ui-components).
- `Messages.current()` and `Messages.using(messages, fn)` set the language that components use, and `UiTheme` keeps the visitor's light or dark theme.
- **Fixed:** `Messages.t` changed values that contain `$&` or `$1`.

### MySQL and PostgreSQL Fixes (TypeScript, v0.8.0)
- MySQL works: before, it refused the dates that migrations, models with timestamps or soft deletes, failed jobs, batches, notifications and feature flags wrote. `DATETIME` columns hold UTC. With `mysql2`, dates are now also read as UTC and not in the server's own time zone.
- On PostgreSQL, feature flags can be stored, and the dates of failed jobs and batches come back as ISO strings.
- CI now runs the database stores on SQLite, PostgreSQL and MySQL, on both Bun and Node.js.
- **Fixed:** `cursorPaginate` and `chunkById` on a date column repeated or skipped rows whose times differ by less than a millisecond. PostgreSQL and MySQL keep microseconds, which a JavaScript `Date` does not. Pages now continue from the exact time; the values you get are still `Date` objects.

### Faster `node:http` Requests Without a Body (TypeScript, v0.8.0)
- The `node:http` server no longer waits for a body on requests that have none. A plain-text `GET` handles about 18% more requests per second. `uWebSockets.js` and Bun are unaffected.

### HTTP/3 Client Needs Java 27 (Java, v0.8.0)
- `http3()` throws `UnsupportedOperationException` on Java 25, which has no HTTP/3 client. The reference to it had also stopped GraalVM 25 native builds from compiling; they compile again. See [HTTP Client](../http-client/).

### Experimental Perry Builds (TypeScript, v0.8.0)
- Tarva TypeScript applications can be compiled with [Perry](https://perryts.com) for evaluation. It is not a supported production target. See [Runtime Engines](../runtimes/).

### Tarva Blood Preview (Experimental, v0.8.0)
- `tarva new --blood` starts a project on [Blood](https://blood-lang.org), a pre-alpha native-code language, and `dev`, `test`, `build`, `make:model`, `make:migration` and `skills:install` work there. It is not for production.
- It has models, validation, sessions, logins with two-factor codes, API tokens, queues, a scheduler, mail, file storage in S3, encryption, signed webhooks, live updates, Inertia, feature flags, localization, metrics and traces. See [Tarva Blood](../blood/).

### Closing an Application Twice (Java, v0.7.2)
- `Application.close()` does its work only on the first call. An app that `serve` closes at shutdown can now also be in a try-with-resources block, without its close hooks running twice.

### Multi-Line `.env` Values (v0.7.1)
- A quoted `.env` value may run over several lines, such as a PEM key in a Laravel `.env`. Before, **Tarva Java** refused the file, and the logger then silently ignored every `LOG_*` setting; **Tarva TypeScript** (`Env.parseDotEnv`) kept only the first line. See [Configuration](../configuration/).

### Shared Connection Limit for Many Databases (Java, v0.7.0)
- `SharedConnectionLimit` caps the open connections of many pools together, such as one pool per tenant. Each database keeps a guaranteed number and busy ones share the rest. Pass it to `Database.open(config, threads, clock, limit)`; pools opened without one are unchanged. See [Database](../database/).

### Laravel-Compatible CORS Patterns, Path Scoping & Env Config (v0.6.1)
- Both **Tarva Java** (`CorsConfig` / `HandleCors`) and **Tarva TypeScript** (`CorsConfig` / `handleCors` / `corsFromConfig` / `corsPermissive`) now support glob origin patterns (e.g. `*localhost*`, `*.preview.tarva.dev`), regex origin patterns (`^...$`, `/.../`, `#...#`), Laravel-style `paths` scoping (e.g. `api/*`, `sanctum/csrf-cookie`), wildcard `allowedMethods: ["*"]`, and `CORS_*` environment loading via `CorsConfig.fromConfig(Config)` / `HandleCors.fromConfig(Config)` (Java) and `corsFromConfig(config)` (TypeScript).
- Patterns are pre-compiled once when middleware is constructed, keeping existing `CorsConfig.forOrigins(...)` and `CorsConfig.permissive()` callers backwards compatible.

### Tarva Java on Maven Central (v0.6.0)
- The `tarva-*` modules and `tarva-bom` are published to Maven Central: add `mavenCentral()` and `platform("io.logres.tarva:tarva-bom:0.6.0")`, with no credentials. See [Installation](../installation/).
- **The Maven group changed from `dev.tarva` to `io.logres.tarva`**; update dependency coordinates. Java package names (`dev.tarva.*`) are unchanged.
- `tarva new` pins new Java projects to the CLI's own release on Maven Central.
- Every jar ships with sources and Javadoc, signed. GitHub Packages keeps receiving each release (0.5.2 was the first there, as `dev.tarva`).

### In-Process Scheduler with Cross-Instance Lock (Java, v0.5.0)
- `ScheduleWorker.of(app).start()` runs the schedule inside the running application on a virtual thread, so there is no separate scheduler process or second JVM to pay for.
- `lockAcrossInstances()` / `lockAcrossInstances(store)` claims each minute in a shared cache, so every instance can run the worker and each minute fires on one of them; `schedule:work` gains `--lock` and `--lock-store`.
- Due tasks now run concurrently, each on its own virtual thread: one slow task no longer delays the others in the same minute, and hook order is kept within each task only.
- `Application.onClose(Runnable)` registers shutdown work after the app is built.

### TypeScript Multi-Worker Scaling (`HTTP_WORKERS`)
- Multi-core HTTP clustering (`HTTP_WORKERS=auto|N`) across both Bun (`Bun.spawn` with `reusePort: true`) and Node.js (`node:cluster` with `SO_REUSEPORT`), saturating 4+ CPU containers alongside Tarva Java, Laravel Go, and Laravel Rust.

### Full Laravel-Style HTTP Client Parity (Java 27 & TypeScript)
- Unified fluent outbound `Http` / `PendingRequest` / `ClientResponse` / `HttpPool` / `HttpFake` APIs across both Tarva Java and `@tarvajs/core` TypeScript — including `withToken`, `baseUrl`, `withUrlParameters`, `asForm`, `asMultipart`, `attach`, `sink`, `Retry-After`-aware `retry` / `retryWhen`, concurrent `Http.pool(...)`, WHATWG SSE streaming (`stream().events()` / `forEachEvent()`), automatic W3C `traceparent` injection, and per-application `HttpFake` test isolation.

## Planned on `main` (Next Release)

### Java 28 Readiness (March 2027)
- Migration of `@ValueBased` records (`Header`, `Cookie`, `WebhookSignature`, `ExportSignatureManifest`, etc.) to final JEP 401 Value Classes once finalized.

### Automated Subtree Mirrors
- Dedicated read-only mirrors (`tarva-java`, `tarva-ts`, `tarva-cli`) published via `.github/workflows/split.yml` (`splitsh-lite`) on every push to `main` and version tag.

:::note Stable Release
Looking for the stable 0.1 release notes? Switch the version selector in the sidebar to **0.1 (Latest)**.
:::
