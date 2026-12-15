---
title: Console & CLI
lead: Unified native Go CLI for Java 27 and TypeScript projects plus 16 code generators, migrations, queues, and docs.
---

## Unified `tarva` CLI

The single native Go binary (`tarva`) auto-detects Java (`build.gradle.kts`) vs TypeScript (`package.json`) projects:

```sh
tarva new myapp --datastar              # Java 27 + Datastar 1.0.5 UI Kit
tarva new myapp --ts --runtime=bun      # TypeScript + Bun / Bun AOT
tarva dev                               # Watch & auto-restart dev server
tarva test                              # JUnit 6 (Java) or bun test / node --test (TS)
tarva build --bundle --aot              # Java: 54 MB jlink + JDK 27 AOT cache
tarva build --native --pgo              # Java: GraalVM native PGO binary
tarva build --target=bun-aot            # TypeScript: standalone Bun AOT binary
tarva doctor                            # Inspect JDK 27, Bun, Node, Gradle & project
```

## Built-In Console Commands (Java)

Run any console command via `tarva <command>` (uses a cached runtime classpath for instant startup):

| Command | Description |
|---|---|
| `serve` | Start the Vert.x 5 HTTP server |
| `route:list` | Display all compiled routes, methods, names & middleware |
| `about` | Print app environment, JVM settings & thread config |
| `key:generate` | Generate a fresh 256-bit `base64:` `APP_KEY` in `.env` |
| `migrate` / `db:seed` / `schema:dump` | Run forward-only migrations, seeders, or dump SQL schema |
| `queue:work` / `queue:retry` / `queue:flush` | Run workers and manage failed jobs |
| `schedule:run` / `schedule:work` | Run due cron tasks |
| `wayfinder:generate` / `openapi:generate` | Generate typed TS route helpers or OpenAPI 3.1.0 spec |
| `make:model` / `make:migration` / `make:input` / `make:queries` / `make:provider` | 16 scaffolding generators |
