---
title: Console & CLI
lead: Unified native Go CLI for Java 27 and TypeScript projects, built-in console commands in both tarva-console and @tarvajs/console, all 16 make:* code generators for both languages, custom commands, and TestConsole testing.
---

## Unified `tarva` CLI

The single native Go binary (`tarva`) detects Java 27 (`build.gradle.kts`) vs TypeScript (`package.json`) projects automatically and forwards any unrecognized command to your application. In Java that is its `Console`, on a cached runtime classpath (so `tarva route:list` or `tarva migrate` starts without invoking Gradle on every run). In TypeScript it is `src/console.ts`, run with Bun or Node.js:

```sh
tarva new myapp --datastar              # Scaffold Java 27 or TypeScript (--ts) project
tarva dev [--with-queue --with-schedule]# Watch & auto-restart dev server (+ Vite HMR)
tarva test [filter...]                  # Run JUnit 6 (Java) or bun test / node --test (TS)
tarva build --bundle --aot              # Java: jlink runtime + JDK 27 AOT cache
tarva build --native --pgo              # Java: GraalVM native binary with 2-pass PGO
tarva build --target=bun-aot            # TypeScript: standalone compiled Bun executable
tarva doctor                            # Inspect JDK 27, Bun, Node, Gradle & classpath cache
tarva jdk [--install]                   # Show or auto-install cached Amazon Corretto 27
tarva cache:clear                       # Invalidate the cached Java runtime classpath
tarva <command> [options]               # Run any console command of your app
```

Every Java project also includes `./tarva` and `./artisan` POSIX shims that delegate to `tarva` on `PATH` (or fall back to `./gradlew run --args=...`).

## Built-In Console Commands (`tarva-console` & `@tarvajs/console`)

Both stacks ship a full operational CLI kernel:

- **Java 27 (`tarva-console`):** `Console.of(app)` registers built-in commands out of the box, and `DatabaseCommands.register(console, () -> Migrations.ALL)` adds the database suite.
- **TypeScript (`@tarvajs/console`):** `ConsoleApplication` registers all 18 operational commands (`about`, `key:generate`, `route:list`, `wayfinder:generate`, `openapi:generate`, `down`, `up`, `migrate`, `migrate:status`, `migrate:fresh`, `db:seed`, `queue:work`, `queue:failed`, `queue:retry`, `queue:flush`, `schedule:run`, `schedule:list`, `schedule:work`) with zero external dependencies and full `TestConsole` support.

### Runtime, Inspection, Maintenance & Security

| Command | Options | Description |
|---|---|---|
| `serve` | `--host`, `--port` | Start the Vert.x 5 HTTP server with graceful SIGTERM shutdown (Java) |
| `route:list` | `--method`, `--path`, `--name`, `--json` | Display every compiled route's HTTP verbs, URI, name, and middleware |
| `about` | `--json` | Print application environment, runtime, and configuration details |
| `key:generate` | `--show`, `--force` | Generate a 256-bit `base64:` `APP_KEY` and write it to `.env` |
| `down` | `--retry`, `--secret`, `--except`, `--status`, `--redirect`, `--path` | Put the application into maintenance mode (shared file/cache store) |
| `up` | `--path` | Bring the application out of maintenance mode |

### Queue & Scheduler Workers

| Command | Options | Description |
|---|---|---|
| `queue:work` | `--connection`, `--queue`, `--sleep=1`, `--retry-after=90`, `--concurrency=1`, `--max-jobs=0`, `--max-time=0`, `--stop-when-empty`, `--once` | Process queued jobs, `--concurrency` at a time. In TypeScript `--sleep` is in milliseconds, and there is no `--connection` |
| `queue:failed` | `--connection` | List all failed queue jobs |
| `queue:retry <uuid\|all>` | `--connection` | Re-queue a failed job by UUID or retry `all` failed jobs |
| `queue:flush` | `--connection` | Permanently delete all failed queue jobs |
| `schedule:run` | — | Run all scheduled tasks due right now |
| `schedule:list` | — | Display all registered scheduled tasks and cron expressions |
| `schedule:work` | `--max-ticks=0`, `--lock`, `--lock-store=` (Java) | Run the minute-tick scheduler loop; `--lock` runs each minute on one instance only |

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
| `skills:install` | `--dir` | Install Tarva's coding-agent `SKILL.md` into `.agents/skills/tarva/SKILL.md`. In a TypeScript or [Tarva Blood](../blood/) project the CLI installs a guide for that language |

:::note TypeScript CLI & Programmatic Codegen
In TypeScript projects, `@tarvajs/console` runs `wayfinder:generate`, `openapi:generate`, `route:list`, `down`/`up`, `migrate*`, `db:seed`, `queue:*`, and `schedule:*` directly via `ConsoleApplication`. You can also invoke `WayfinderGenerator.generate(app.routes())` and `OpenApiGenerator.generate(app.routes(), { title, version })` from `@tarvajs/async` directly in build scripts.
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

### Generators in TypeScript projects

The same 16 generators work in TypeScript projects, where the `tarva` CLI writes the files itself. They go into `src/` by kind, such as `src/models/post.ts`, and tests into `test/`. The differences:

- `make:model` takes fields, and with `-m`, `-r`, `-p` or `-a` also writes a migration, form request and policy for them. The types are `string`, `text`, `int`, `decimal`, `bool` and `timestamp`.
- `make:migration` adds the migration to `src/database/migrations.ts`, and `make:seeder` and `make:command` add theirs to `src/console.ts`, above the `// tarva:...` comments there. For the rest, the generator prints the line to add.
- A new form request and policy refuse everyone until you say who is allowed.
- `make:input` has no `--query`: `defineFormRequest` reads the query string as well.

```sh
tarva make:model Invoice number total:decimal paid:bool due_at:timestamp --all
tarva make:handler Invoices --resource --model=Invoice
tarva migrate
```

### Examples in Java

```sh
# Generate a @Model with migration, StoreInvoice input, and policy in one command:
tarva make:model Invoice --all

# Generate a CRUD resource handler wired to Invoice:
tarva make:handler Invoices --resource --model=Invoice

# Generate a custom console command:
tarva make:command SendDigestCommand --command=billing:send-digest
```

## Writing Custom Commands

Register custom operational commands in either Java (`@Command` + `Console.command(...)`) or TypeScript (`ConsoleApplication.command(...)`):

:::tabs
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
        long count = DB.table("invoices").whereEq("sent", false).count();
        if (dryRun) {
            out.println("[dry-run] Would send " + count + " digest(s) for " + tenant);
            return 0;
        }
        out.println("Sent " + count + " digest(s) for " + tenant);
        return 0;
    }
}
```
```ts TypeScript
import { ConsoleApplication } from "@tarvajs/console";

const consoleApp = ConsoleApplication.for(app, { db, migrations, seeders, queue, scheduler })
  .command(
    "billing:send-digest",
    "Email daily invoice digests.",
    async (ctx) => {
      const tenant = ctx.argument(0) ?? "all";
      const dryRun = ctx.flag("dry-run");
      const count = await db.table("invoices").where("sent", 0).count();
      if (dryRun) {
        ctx.out.line(`[dry-run] Would send ${count} digest(s) for ${tenant}`);
        return 0;
      }
      ctx.out.line(`Sent ${count} digest(s) for ${tenant}`);
      return 0;
    },
    {
      arguments: [{ name: "tenant", required: false }],
      options: [{ name: "dry-run", alias: "d", type: "boolean", description: "Preview without sending" }],
    },
  );

process.exitCode = await consoleApp.run(process.argv.slice(2));
```
:::

In Java, register your command on `Console` in `Main.java`:

```java Java 27
int code = DatabaseCommands.register(Console.of(app), () -> Migrations.ALL)
    .command("billing:send-digest", new SendDigestCommand())
    .run(args);
```

Because `Console` resolves a single named subcommand lazily instead of scanning every command's annotations at startup, registering dozens of custom commands adds zero startup overhead to `serve`.

## Testing Console Commands (`TestConsole`)

Use `dev.tarva.console.TestConsole` (Java) or `TestConsole` from `@tarvajs/console` (TypeScript) to invoke built-in or custom commands in memory with captured stdout/stderr and Laravel-style `PendingCommand` assertions:

:::tabs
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
```ts TypeScript
import { ConsoleApplication, TestConsole } from "@tarvajs/console";

const cli = ConsoleApplication.for(app, { db, migrations });

const result = await TestConsole.of(cli).artisan("route:list", "--json");
result.assertSuccessful().expectsOutputToContain("/api/orders");

(await TestConsole.of(cli).artisan("down", "--retry=60", "--secret=ops"))
  .assertSuccessful();
(await TestConsole.of(cli).artisan("up"))
  .assertSuccessful();
```
:::

`PendingCommand` provides `exitCode()`, `output()`, `errorOutput()`, `outputLines()`, `assertExitCode(int)`, `assertSuccessful()` / `assertOk()`, `assertFailed()`, `expectsOutput(line)`, `expectsOutputToContain(sub)`, `doesntExpectOutput(line)`, `doesntExpectOutputToContain(sub)`, `expectsErrorOutput(line)`, and `expectsErrorOutputToContain(sub)`.
