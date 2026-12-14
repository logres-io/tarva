---
title: Artisan Console & CLI
lead: Unified native Go CLI for Java 27 and TypeScript projects plus 16 code generators, migrations, queues, and docs.
---

## Unified `seroni` CLI

The single native Go binary (`seroni`) auto-detects Java (`build.gradle.kts`) vs TypeScript (`package.json`) projects:

```sh
seroni new myapp --datastar              # Java 27 + Datastar 1.0.5 UI Kit
seroni new myapp --ts --runtime=bun      # TypeScript + Bun / Bun AOT
seroni dev                               # Watch & auto-restart dev server
seroni test                              # JUnit 6 (Java) or bun test / node --test (TS)
seroni build --bundle --aot              # Java: 54 MB jlink + JDK 27 AOT cache
seroni build --native --pgo              # Java: GraalVM native PGO binary
seroni build --target=bun-aot            # TypeScript: standalone Bun AOT binary
seroni doctor                            # Inspect JDK 27, Bun, Node, Gradle & project
```

## Built-In Console Commands (Java)

Run any Artisan command via `seroni <command>` (uses a cached runtime classpath for instant startup):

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
