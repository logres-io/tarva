---
title: Tarva Blood: Getting Started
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

## Find Your Way Around

| File | What it holds |
|---|---|
| `web.blood` | The routes, and the layers that implement them |
| `models.blood` | Models, policies and queries |
| `migrations.blood`, `migrations/` | The list of migrations, and a file for each |
| `jobs.blood`, `seeder.blood` | Jobs and the schedule, and data for development |
| `views.blood` | The pages |
| `web_tests.blood` | Tests |
| `main.blood` | The layers that the app runs with, and its commands |

Settings are environment variables. The server reads `HTTP_HOST`, `HTTP_PORT` and `HTTP_WORKERS`: `HTTP_HOST=0.0.0.0` lets other machines connect.

Two ideas explain most of the code:

- **A `service` says what can be done, and a `layer` does it.** `tarva.Mailer` is a service, with one layer that sends mail over SMTP and another that prints it. `provide { ... }` in `main.blood` chooses, and a test chooses differently. There is no container.
- **A function's signature says what it uses and how it fails.** `needs { sql.Db }` means that it uses the database, and `fails { http.Answered }` that it can stop the request with an answer. `?` after a call passes its failure on.


## Where to Go Next

| Page | What it covers |
|---|---|
| [Routes and Validation](../blood-routing/) | Handlers, error pages, forms, uploads, public files, CORS, languages |
| [Models, Cache and Files](../blood-models/) | Queries, relations, transactions, cache, locks, storage, events |
| [Accounts and Security](../blood-accounts/) | Logins, two-factor codes, Google and GitHub, API tokens, encryption, webhooks |
| [Jobs, Mail and Notifications](../blood-jobs/) | The queue, the schedule, mail, notifications, workflows |
| [Live Updates and Pages](../blood-live/) | Server-sent events, Datastar, Inertia |
| [Running an App](../blood-operations/) | Maintenance mode, metrics, traces, the dashboard, feature flags |
| [Testing](../blood-testing/) | Requests, logins, uploads and fakes |


## What Is Missing

Three differences matter when you run it:

- **A trap ends the process.** An integer overflow or an index out of range in a handler stops the server, so run it under a supervisor.
- **Each worker handles one request at a time**, and waits for its query, S3 request or Redis command.
- **Rate limits cannot use the client's address**, because Blood's HTTP server does not pass it on.

The full list of limits is in the [README](https://github.com/logres-io/tarva/tree/main/blood).
