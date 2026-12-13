# Artisan Console Generators & `seroni` Native CLI

## Purpose

Make working on a Seroni project feel as direct as `php artisan` or `laravel new`:

1. **`seroni-console` (`make:*` generators):** generate idiomatic, immediately compilable Java 27
   Seroni code (records, `@Model`, `@Input`, `@QueryInput`, migrations with `Migrations.java`
   auto-registration, handlers, middleware, jobs, mailables, notifications, events, policies,
   console commands, and tests) that follows every Seroni house rule (no nested classes,
   `@NullMarked` `package-info.java`, `@ValueBased` where appropriate, `///` Markdown Javadoc).
2. **`cli/` (`seroni` Go binary) + `./artisan` shim:** a tiny, zero-dependency Go binary in front of
   the Java console that provides:
   - Zero-prerequisite JDK 27 detection and automatic Eclipse Temurin 27 download/caching
     (`~/.seroni/jdks/temurin-27`).
   - Fast classpath-cached execution of Artisan commands (`seroni serve`, `seroni route:list`, `seroni migrate`,
     `seroni make:model Post -m`, etc.) directly on `java` without Gradle startup overhead when build
     files and sources are unchanged.
   - `seroni new <name>` project scaffolding with generated `APP_KEY`, `./artisan` shim, Gradle build,
     sample routes/migrations/models/tests.
   - `seroni dev` file-watching incremental recompile & auto-restart (with optional `--with-queue` and
     `--with-schedule`).
   - `seroni test`, `seroni build`, `seroni doctor`, `seroni jdk`, `seroni cache:clear`.
   - `./artisan` POSIX shell shim that delegates to `seroni` when available and falls back to Gradle
     otherwise.

## Part 1: `seroni-console` Generators (`dev.seroni.console`)

### Configuration on `Console`

```java
Console.of(app)
    .projectRoot(Path.of("."))   // default: Path.of("").toAbsolutePath()
    .basePackage("app")          // default: auto-detected from src/main/java/**/Main.java or "app"
    .run(args);
```

### Naming & Scaffolding Helpers (`StubGenerator`, `Naming`, `GeneratedFile`)

- `Naming`:
  - `studly(String)` — `create_posts_table` / `post-item` / `Post` -> `CreatePostsTable` / `PostItem` / `Post`.
  - `snake(String)` — `BlogPost` -> `blog_post`.
  - `camel(String)` — `blog_post` -> `blogPost`.
  - `plural(String)` — pragmatic English pluralizer (`post` -> `posts`, `category` -> `categories`,
    `status` -> `statuses`, `person` -> `people`, `child` -> `children`, `box` -> `boxes`).
  - `tableName(String modelName)` — `plural(snake(modelName))`.
  - `migrationTimestamp(InstantSource clock)` — `yyyy_MM_dd_HHmmss` in UTC (deterministic via
    `app.clock()`, never `Instant.now()`).
  - `validateClassName(String)` — rejects path traversal, invalid Java identifiers, or keywords.
- `StubGenerator`:
  - Resolves `src/main/java/<basePackage>/<subpackage>/<ClassName>.java` (or `src/test/java/...`
    for tests).
  - Supports nested paths like `Admin/User` -> `<basePackage>.<subpackage>.admin.User`.
  - Automatically ensures `package-info.java` with `@NullMarked` exists in any newly created
    package directory.
  - Refuses to overwrite existing files unless `--force` is passed (exit code `1` with clear error).
  - Auto-registers new migrations in `Migrations.java` when `<basePackage>.database.migrations.Migrations`
    exists and contains `List.of(`.

### `make:*` Commands

All registered by default in `Console`:

| Command | Output location | Key options |
|---|---|---|
| `make:model <Name>` | `<pkg>.models.<Name>` | `-m`/`--migration`, `-r`/`--input`, `-p`/`--policy`, `-a`/`--all`, `--force` |
| `make:migration <Name>` | `<pkg>.database.migrations.<StudlyName>` (+ registers in `Migrations.java`) | `--create=<table>`, `--table=<table>`, `--force` |
| `make:input <Name>` | `<pkg>.http.requests.<Name>` | `--fills=<Model>`, `--query`, `--force` |
| `make:handler <Name>` | `<pkg>.handlers.<Name>` | `-r`/`--resource`, `--model=<Model>`, `--force` |
| `make:middleware <Name>` | `<pkg>.middleware.<Name>` | `--force` |
| `make:job <Name>` | `<pkg>.jobs.<Name>` (payload record + handler class or single payload + static `handle`) | `--force` |
| `make:mail <Name>` | `<pkg>.mail.<Name>` | `--force` |
| `make:notification <Name>` | `<pkg>.notifications.<Name>` | `--mail`, `--database`, `--slack`, `--force` |
| `make:event <Name>` | `<pkg>.events.<Name>` | `--force` |
| `make:policy <Name>` | `<pkg>.policies.<Name>` | `--model=<Model>`, `--force` |
| `make:command <Name>` | `<pkg>.console.<Name>` | `--command=<cli:name>`, `--force` |
| `make:test <Name>` | `src/test/java/<pkg>/<Name>` | `--unit`, `--force` |

Notes on generated code:
- Every generated Java file obeys house rules: one top-level type per file, no nested/anonymous
  classes, `///` Markdown Javadoc, `@NullMarked` in `package-info.java`, `@ValueBased` on value
  records (`Job`, `Mailable`, `Notification`, `Event`).
- `make:job <Name>` generates a `@ValueBased` record `<Name>` with a `public static void handle(<Name> job)` method so it wires cleanly via `QueueManager.builder().handle(SendWelcome.class, SendWelcome::handle)` with one file per job!
- `make:policy <Name>` generates a policy class with static `Ability` helper methods (`view`, `create`, `update`, `delete`) returning `AuthResponse.allow()` / `AuthResponse.deny(...)`.

## Part 2: `seroni` Go CLI (`cli/`)

Module: `seroni.dev/cli` (Go 1.24+, zero external dependencies — standard library only).

### Package layout

```text
cli/
├── go.mod
├── cmd/seroni/main.go               # Entrypoint & command dispatch
└── internal/
    ├── jdk/                     # JDK 27 discovery, version parsing, Temurin 27 download & extract
    │   ├── jdk.go
    │   └── jdk_test.go
    ├── project/                 # Project discovery (root, gradle module, mainClass, source mtimes)
    │   ├── project.go
    │   └── project_test.go
    ├── runner/                  # Classpath cache (.seroni/classpath.json), init script, JVM exec
    │   ├── runner.go
    │   └── runner_test.go
    ├── scaffold/                # `seroni new <name>` project generator + random APP_KEY + ./artisan shim
    │   ├── scaffold.go
    │   └── scaffold_test.go
    └── dev/                     # `seroni dev` file watcher, incremental compile, restart, sidecars
        ├── dev.go
        └── dev_test.go
```

### Commands

- `seroni new <name> [--package=<pkg>] [--database=sqlite|postgres] [--seroni-dir=<path>] [--force]`
  - Creates a complete Seroni app directory with `build.gradle.kts`, `settings.gradle.kts`,
    `gradle/libs.versions.toml`, `mise.toml`, `.gitignore`, `.env` (with fresh random `base64:`
    `APP_KEY`), `.env.example`, `./artisan`, `src/main/java/<pkg>/...`, `src/main/resources/logback.xml`,
    and `src/test/java/<pkg>/AppTest.java`.
- `seroni dev [--port=<n>] [--host=<h>] [--with-queue] [--with-schedule]`
  - Ensures JDK 27 and compiled classes, launches `serve` (and optional `queue:work` / `schedule:work`
    sidecars with prefixed output), watches `src/main` for changes, recompiles incrementally, and
    restarts cleanly on success.
- `seroni test [args...]` — runs `./gradlew test` (translating simple class names like `PostsTest` into
  `--tests "*PostsTest*"`).
- `seroni build [args...]` — runs `./gradlew build`.
- `seroni doctor` — prints detected OS/arch, JDK 27 location & version, Gradle wrapper, project root,
  main class, and classpath cache status.
- `seroni jdk [--install]` — prints or installs cached Temurin 27 JDK.
- `seroni cache:clear` — removes `.seroni/classpath.json`.
- `seroni version` / `lj help` — prints version and usage.
- **Any other command** (`seroni serve`, `seroni about`, `seroni route:list`, `seroni migrate`, `seroni make:model Post -m`,
  `seroni queue:work`, `seroni schedule:run`, `seroni key:generate`, …) — executed via the fast classpath-cached
  JVM runner directly against the app's `mainClass`.

### Classpath Caching Mechanism

1. Find project root (walks up looking for `build.gradle.kts` / `build.gradle` with `application`
   plugin or `src/main/java/**/Main.java`).
2. Compute `buildHash = sha256(build.gradle.kts, settings.gradle.kts, gradle/libs.versions.toml, gradle.properties)`.
3. Load `.seroni/classpath.json`:
   ```json
   {
     "build_hash": "...",
     "main_class": "app.Main",
     "classpath": ["..."],
     "classes_dir": "...",
     "built_at_unix_nano": 1733995200000000000
   }
   ```
4. If cache missing or `buildHash` changed:
   - Write a temporary Gradle init script that adds a task `_seroniExportRuntime` printing
     `SERONI_MAIN_CLASS=...` and `SERONI_CLASSPATH=...` after depending on `classes`.
   - Run `./gradlew --init-script <tmp> <modulePath>:_seroniExportRuntime --console=plain -q`.
   - Save `.seroni/classpath.json`.
5. Else if any file in `src/main` is newer than `built_at_unix_nano`:
   - Run `./gradlew <modulePath>:classes --console=plain -q` and update `built_at_unix_nano`.
6. Execute `<jdk27>/bin/java <jvmArgs> -cp <classpath> <mainClass> <args...>` directly with
   inherited stdin/stdout/stderr and signal forwarding.

### `./artisan` Project Shim

A small POSIX shell script (`chmod +x artisan`):
- Checks `SERONI_CLI`, `command -v seroni`, and (for monorepo examples) `../../cli/seroni`.
- If found, `exec "$LJ" "$@"`.
- Otherwise falls back to Gradle (`./gradlew -q --console=plain run --args="$*"`).
