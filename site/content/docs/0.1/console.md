---
title: Console & CLI
lead: Unified native Go CLI for Java 27 and TypeScript projects, picocli-backed built-in console commands, all 16 make:* code generators, custom commands, and TestConsole testing.
---

## Unified `tarva` CLI

The single native Go binary (`tarva`) detects Java 27 (`build.gradle.kts`) vs TypeScript (`package.json`) projects automatically and forwards any unrecognized command directly to your Java application's `Console` using a cached runtime classpath (so `tarva route:list` or `tarva migrate` starts without invoking Gradle on every run):

```sh
tarva new myapp --datastar              # Scaffold Java 27 or TypeScript (--ts) project
tarva dev [--with-queue --with-schedule]# Watch & auto-restart dev server (+ Vite HMR)
tarva test [filter...]                  # Run JUnit 6 (Java) or bun test / node --test (TS)
tarva build --bundle --aot              # Java: jlink runtime + JDK 27 AOT cache
tarva build --native --pgo              # Java: GraalVM native binary with 2-pass PGO
tarva build --target=bun-aot            # TypeScript: standalone compiled Bun executable
tarva doctor                            # Inspect JDK 27, Bun, Node, Gradle & classpath cache
tarva jdk [--install]                   # Show or auto-install cached Eclipse Temurin 27
tarva cache:clear                       # Invalidate the cached Java runtime classpath
tarva <command> [options]               # Run any Java Console command directly
```

Every Java project also includes `./tarva` and `./artisan` POSIX shims that delegate to `tarva` on `PATH` (or fall back to `./gradlew run --args=...`).

## Built-In Console Commands (`tarva-console`)

`Console.of(app)` registers built-in commands out of the box, and `DatabaseCommands.register(console, () -> Migrations.ALL)` adds the database suite. Commands execute inside `app.call(...)` so `ServiceKey` services (`Database`, `Cache`, `Queue`, `Mail`, etc.) are automatically bound.

### Runtime, Inspection & Security

| Command | Options | Description |
|---|---|---|
| `serve` | `--host`, `--port` | Start the Vert.x 5 HTTP server with graceful SIGTERM shutdown |
| `route:list` | — | Display every compiled route's HTTP verbs, URI, name, and middleware |
| `about` | — | Print application environment, Java runtime, GC, and thread settings |
| `key:generate` | `--show`, `--force` | Generate a 256-bit `base64:` `APP_KEY` and write it to `.env` |

### Queue & Scheduler Workers

| Command | Options | Description |
|---|---|---|
| `queue:work` | `--connection`, `--queue`, `--sleep=1`, `--retry-after=90`, `--concurrency=1`, `--max-jobs=0`, `--max-time=0`, `--stop-when-empty`, `--once` | Process queued jobs on virtual threads |
| `queue:failed` | `--connection` | List all failed queue jobs |
| `queue:retry <uuid\|all>` | `--connection` | Re-queue a failed job by UUID or retry `all` failed jobs |
| `queue:flush` | `--connection` | Permanently delete all failed queue jobs |
| `schedule:run` | — | Run all scheduled tasks due right now |
| `schedule:list` | — | Display all registered scheduled tasks and cron expressions |
| `schedule:work` | `--max-ticks=0` | Run the minute-tick scheduler loop |

### Database Commands (`DatabaseCommands.register`)

| Command | Description |
|---|---|
| `migrate` | Run pending forward-only database migrations |
| `migrate:status` | Show which migrations have run and which are pending |
| `migrate:fresh` | Drop all tables and re-run all migrations from scratch |
| `db:seed` | Run registered database seeders |
| `schema:dump` | Dump the current database schema to a SQL file |

### Codegen, Docs & AI Agent Skills

| Command | Options | Description |
|---|---|---|
| `wayfinder:generate` | `--out`, `--stdout` | Generate typed TypeScript route URL helpers (default `resources/js/wayfinder/routes.ts`) |
| `openapi:generate` | `--out`, `--version=1.0.0`, `--stdout` | Generate an OpenAPI 3.1.0 JSON spec (default `openapi.json`) |
| `docs [topic]` | `-s` / `--search <query>` | Browse or search Tarva's embedded reference docs offline |
| `skills:install` | `--dir` | Install Tarva's coding-agent `SKILL.md` into `.agents/skills/tarva/SKILL.md` |

:::note Wayfinder & OpenAPI in TypeScript
In TypeScript projects, `@tarva/async` exposes `WayfinderGenerator.generate(app.routes())` and `OpenApiGenerator.generate(app.routes(), { title, version })` programmatically so you can emit typed route helpers or OpenAPI 3.1.0 specs from a build script or `bun run` task.
:::

## All 16 `make:*` Code Generators

All 16 generators accept `--force` to overwrite existing files and automatically detect your base Java package from `src/main/java/**/Main.java` (override with `Console.basePackage(...)` or `Console.projectRoot(...)`):

| Generator | Key Options | Generates |
|---|---|---|
| `make:model <Name>` | `-m`/`--migration`, `-r`/`--input`, `-p`/`--policy`, `-a`/`--all` | `@Model` record (and optionally migration, `Store<Model>` input, and policy) |
| `make:migration <Name>` | `--create=<table>`, `--table=<table>` | Forward-only schema migration class & registration |
| `make:input <Name>` | `--fills=<Model>`, `--query` | Typed `@Input` validation record or lenient `@QueryInput` filter record |
| `make:handler <Name>` | `-r`/`--resource`, `--model=<Model>` | HTTP handler class (with CRUD `index`/`show`/`store`/`update`/`destroy` when `-r`) |
| `make:middleware <Name>` | `--force` | `Middleware` implementation |
| `make:job <Name>` | `--force` | Queued `Job` record |
| `make:mail <Name>` (`make:mailable`) | `--force` | `Mailable` record |
| `make:notification <Name>` | `--mail`, `--database`, `--slack` | Multi-channel `Notification` record |
| `make:event <Name>` | `--force` | Domain event record |
| `make:policy <Name>` | `--model=<Model>` | Authorization policy class |
| `make:command <Name>` | `--command=<cli:name>` | Custom picocli console command class |
| `make:test <Name>` | `--unit` | JUnit 6 HTTP feature test (or plain unit test with `--unit`) |
| `make:factory <Name>` | `--model=<Model>` | Model factory class for test fixtures |
| `make:seeder <Name>` | `--force` | Database seeder class |
| `make:queries <Name>` | `--force` | `@SqlQueries` compile-time checked SQL interface |
| `make:provider <Name>` | `--force` | `ServiceProvider` class |

```sh
# Generate a @Model with migration, StoreInvoice input, and policy in one command:
tarva make:model Invoice --all

# Generate a CRUD resource handler wired to Invoice:
tarva make:handler Invoices --resource --model=Invoice

# Generate a custom console command:
tarva make:command SendDigestCommand --command=billing:send-digest
```

## Writing Custom Commands (Java)

Custom commands are plain Java classes annotated with picocli's `@Command` implementing `Callable<Integer>`. Inject `@Spec CommandSpec spec` to write to the command's stdout/stderr (ensuring clean output capture in tests), and access bound services directly via their `ServiceKey` or static facades:

```java Java 27
package app.console;

import dev.tarva.database.DB;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "billing:send-digest", description = "Email daily invoice digests.")
public final class SendDigestCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Parameters(index = "0", arity = "0..1", defaultValue = "all",
        description = "Tenant slug or 'all'.")
    String tenant;

    @Option(names = {"-d", "--dry-run"}, description = "Print counts without sending mail.")
    boolean dryRun;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        long count = DB.scalar("SELECT COUNT(*) FROM invoices WHERE sent = 0", Long.class);
        if (dryRun) {
            out.println("[dry-run] Would send " + count + " digest(s) for " + tenant);
            return 0;
        }
        out.println("Sent " + count + " digest(s) for " + tenant);
        return 0;
    }
}
```

Register your command on `Console` in `Main.java`:

```java Java 27
int code = DatabaseCommands.register(Console.of(app), () -> Migrations.ALL)
    .command("billing:send-digest", new SendDigestCommand())
    .run(args);
```

Because `Console` resolves a single named subcommand lazily instead of scanning every command's annotations at startup, registering dozens of custom commands adds zero startup overhead to `serve`.

## Testing Console Commands (`TestConsole`)

Use `dev.tarva.console.TestConsole` to invoke built-in or custom commands inside JUnit 6 tests with captured stdout/stderr and Laravel-style `PendingCommand` assertions:

```java Java 27
import dev.tarva.console.TestConsole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;

final class ConsoleTest {

    @Test
    void runsCustomAndBuiltInCommands(@TempDir Path tmp) {
        try (Application app = testApp()) {
            TestConsole.of(app)
                .command("billing:send-digest", new SendDigestCommand())
                .artisan("billing:send-digest", "acme", "--dry-run")
                .assertSuccessful()
                .expectsOutputToContain("[dry-run]")
                .expectsOutputToContain("acme")
                .doesntExpectOutputToContain("error");

            TestConsole.of(app)
                .projectRoot(tmp)
                .basePackage("app")
                .artisan("make:model", "Invoice", "--migration")
                .assertOk()
                .expectsOutputToContain("Invoice.java");
        }
    }
}
```

`PendingCommand` provides `exitCode()`, `output()`, `errorOutput()`, `outputLines()`, `assertExitCode(int)`, `assertSuccessful()` / `assertOk()`, `assertFailed()`, `expectsOutput(line)`, `expectsOutputToContain(sub)`, `doesntExpectOutput(line)`, `doesntExpectOutputToContain(sub)`, `expectsErrorOutput(line)`, and `expectsErrorOutputToContain(sub)`.
