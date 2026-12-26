import assert from "node:assert/strict";
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import {
  Application,
  Env,
  MaintenanceMode,
  ServiceKey,
  TarvaRequest,
  TarvaResponse,
  fixedClock,
} from "@tarvajs/core";
import {
  DB,
  DB_KEY,
  DatabaseManager,
  DatabaseSeeders,
  Migrator,
  defineSeeder,
  type Migration,
} from "@tarvajs/database";
import {
  MemoryQueueDriver,
  QueueManager,
  Scheduler,
  type JobHandler,
} from "@tarvajs/async";
import { openSqlite } from "@tarvajs/runtime";
import {
  ConsoleApplication,
  ConsoleKernel,
  TestConsole,
  fileMaintenanceMode,
  readMaintenanceFile,
} from "@tarvajs/console";

function makeTempDir(): string {
  return mkdtempSync(path.join(tmpdir(), "tarva-console-test-"));
}

function buildTestApp(envOverrides: Record<string, string> = {}) {
  const customSvc = ServiceKey.create<string>("app.custom");
  const clock = fixedClock("2026-06-15T12:00:00.000Z");
  return Application.configure(
    Env.of({
      APP_NAME: "TarvaDemo",
      APP_ENV: "testing",
      APP_DEBUG: "true",
      ...envOverrides,
    }),
  )
    .withClock(clock)
    .withServices(customSvc, () => "ready")
    .withMiddleware((m) => {
      m.alias("auth", (req, next) => next(req));
    })
    .withRouting((r) => {
      r.get("/up", () => TarvaResponse.json({ status: "ok" })).name("health");
      r.get("/users", () => TarvaResponse.json([])).name("users.index").middleware("auth");
      r.get("/users/{id}", (req) => TarvaResponse.json({ id: req.param("id") })).name("users.show");
      r.post("/users", () => TarvaResponse.json({ created: true }, 201)).name("users.store").middleware("auth");
    })
    .build();
}

describe("@tarvajs/console CLI kernel, built-in commands, and TestConsole", () => {
  it("renders root --help, command --help, handles unknown commands/options, and supports ConsoleKernel alias", async () => {
    const app = buildTestApp();
    const kernel = new ConsoleKernel({ app, version: "0.2.0" });
    const tester = TestConsole.of(kernel);

    const rootHelp = await tester.call("--help");
    rootHelp
      .assertSuccessful()
      .expectsOutputToContain("tarva 0.2.0")
      .expectsOutputToContain("about")
      .expectsOutputToContain("key:generate")
      .expectsOutputToContain("route:list")
      .expectsOutputToContain("wayfinder:generate")
      .expectsOutputToContain("openapi:generate")
      .expectsOutputToContain("down")
      .expectsOutputToContain("up")
      .expectsOutputToContain("migrate:fresh")
      .expectsOutputToContain("queue:work")
      .expectsOutputToContain("schedule:run");

    const cmdHelp = await tester.call("route:list", "--help");
    cmdHelp
      .assertSuccessful()
      .expectsOutputToContain("--method")
      .expectsOutputToContain("--path")
      .expectsOutputToContain("--json");

    const unknownCmd = await tester.call("does:not:exist");
    unknownCmd
      .assertFailed()
      .assertExitCode(1)
      .expectsErrorOutput('Command "does:not:exist" is not defined.');

    const unknownOpt = await tester.call("about", "--bogus");
    unknownOpt
      .assertFailed()
      .expectsErrorOutput('Unknown option "--bogus"');

    await app.close();
  });

  it("about prints Tarva TS version, runtime, environment, route count, and registered services", async () => {
    const app = buildTestApp();
    const tester = TestConsole.of(app, { version: "0.9.1" });
    const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";

    const res = await tester.call("about");
    res
      .assertSuccessful()
      .expectsOutputToContain("TarvaDemo")
      .expectsOutputToContain("0.9.1")
      .expectsOutputToContain(isBun ? "Bun " : "Node.js ")
      .expectsOutputToContain("testing")
      .expectsOutputToContain("app.custom");

    const jsonRes = await tester.call("about", "--json");
    jsonRes.assertSuccessful();
    const parsed = JSON.parse(jsonRes.output) as {
      tarvaVersion: string;
      environment: string;
      routes: number;
      services: string[];
    };
    assert.equal(parsed.tarvaVersion, "0.9.1");
    assert.equal(parsed.environment, "testing");
    assert.equal(parsed.routes, 4);
    assert.ok(parsed.services.includes("app.custom"));

    await app.close();
  });

  it("key:generate supports --show, writes .env, refuses overwrite without --force, and updates with --force", async () => {
    const dir = makeTempDir();
    const envPath = path.join(dir, ".env");
    const app = buildTestApp();
    try {
      const tester = TestConsole.of(app, { projectRoot: dir, envFile: envPath });

      // --show outputs valid base64:<32-bytes> without creating .env
      const shown = await tester.call("key:generate", "--show");
      shown.assertSuccessful();
      const shownKey = shown.output.trim();
      assert.ok(shownKey.startsWith("base64:"));
      assert.equal(Buffer.from(shownKey.slice("base64:".length), "base64").byteLength, 32);
      assert.equal(existsSync(envPath), false);

      // Writes APP_KEY into existing .env preserving other keys
      writeFileSync(envPath, "APP_NAME=TarvaDemo\nAPP_KEY=\n", "utf8");
      const first = await tester.call("key:generate");
      first.assertSuccessful().expectsOutput("Application key set successfully.");

      const afterFirst = readFileSync(envPath, "utf8");
      assert.ok(afterFirst.includes("APP_NAME=TarvaDemo\n"));
      const match1 = /^APP_KEY=(base64:.+)$/m.exec(afterFirst);
      assert.ok(match1);
      assert.equal(Buffer.from(match1[1]!.slice("base64:".length), "base64").byteLength, 32);

      // Refuses overwrite without --force
      const refused = await tester.call("key:generate");
      refused
        .assertFailed()
        .expectsErrorOutput("APP_KEY is already set. Pass --force to replace it.");
      assert.equal(readFileSync(envPath, "utf8"), afterFirst);

      // Overwrites with --force
      const forced = await tester.call("key:generate", "--force");
      forced.assertSuccessful().expectsOutput("Application key set successfully.");
      const afterForce = readFileSync(envPath, "utf8");
      const match2 = /^APP_KEY=(base64:.+)$/m.exec(afterForce);
      assert.ok(match2);
      assert.notEqual(match2[1], match1[1]);
    } finally {
      await app.close();
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("route:list filters by --method, --path, and supports --json", async () => {
    const app = buildTestApp();
    const tester = TestConsole.of(app);

    const all = await tester.call("route:list");
    all
      .assertSuccessful()
      .expectsOutputToContain("/users/{id}")
      .expectsOutputToContain("users.store")
      .expectsOutputToContain("auth");

    const postOnly = await tester.call("route:list", "--method", "POST");
    postOnly
      .assertSuccessful()
      .expectsOutputToContain("users.store")
      .doesntExpectOutput("/up")
      .doesntExpectOutput("users.show");

    const pathFiltered = await tester.call("route:list", "--path", "/users", "--json");
    pathFiltered.assertSuccessful();
    const routes = JSON.parse(pathFiltered.output) as Array<{ uri: string; name: string }>;
    assert.equal(routes.length, 3);
    assert.ok(routes.every((r) => r.uri.includes("/users")));

    await app.close();
  });

  it("wayfinder:generate and openapi:generate support --stdout and --out", async () => {
    const dir = makeTempDir();
    const app = buildTestApp();
    try {
      const tester = TestConsole.of(app, { projectRoot: dir });

      // Wayfinder --stdout
      const wfStdout = await tester.call("wayfinder:generate", "--stdout");
      wfStdout
        .assertSuccessful()
        .expectsOutputToContain("export const routes = {")
        .expectsOutputToContain("usersShow:");

      // Wayfinder --out
      const wfOutFile = path.join(dir, "gen", "routes.ts");
      const wfFileRes = await tester.call("wayfinder:generate", "--out", wfOutFile);
      wfFileRes.assertSuccessful().expectsOutputToContain(wfOutFile);
      assert.ok(readFileSync(wfOutFile, "utf8").includes("usersIndex:"));

      // OpenAPI --stdout with custom title and version
      const oaStdout = await tester.call(
        "openapi:generate",
        "--stdout",
        "--title",
        "Custom API",
        "--version",
        "2.3.4",
      );
      oaStdout.assertSuccessful();
      const spec = JSON.parse(oaStdout.output) as {
        openapi: string;
        info: { title: string; version: string };
        paths: Record<string, unknown>;
      };
      assert.equal(spec.openapi, "3.1.0");
      assert.equal(spec.info.title, "Custom API");
      assert.equal(spec.info.version, "2.3.4");
      assert.ok("/users/{id}" in spec.paths);

      // OpenAPI --out
      const oaOutFile = path.join(dir, "gen", "openapi.json");
      const oaFileRes = await tester.call("openapi:generate", "--out", oaOutFile);
      oaFileRes.assertSuccessful().expectsOutputToContain(oaOutFile);
      const writtenSpec = JSON.parse(readFileSync(oaOutFile, "utf8")) as { info: { title: string } };
      assert.equal(writtenSpec.info.title, "TarvaDemo");
    } finally {
      await app.close();
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("down and up atomically write/delete storage/framework/down compatible with MaintenanceMode", async () => {
    const dir = makeTempDir();
    const downPath = path.join(dir, "storage", "framework", "down");
    const maintenance = new MaintenanceMode();

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => {
        m.append(fileMaintenanceMode(downPath));
      })
      .withRouting((r) => {
        r.get("/", () => TarvaResponse.text("welcome"));
        r.get("/up", () => TarvaResponse.text("ok"));
      })
      .build();

    try {
      const tester = TestConsole.of(app, {
        projectRoot: dir,
        maintenancePath: downPath,
        maintenance,
      });

      // Validation checks
      (await tester.call("down", "--retry", "-5")).assertFailed().expectsErrorOutput("--retry");
      (await tester.call("down", "--status", "999")).assertFailed().expectsErrorOutput("--status");

      // Bring down
      const downRes = await tester.call(
        "down",
        "--retry",
        "120",
        "--secret",
        "letmein",
        "--except",
        "/up,/health/*",
        "--status",
        "503",
      );
      downRes.assertSuccessful().expectsOutput("Application is now in maintenance mode.");
      assert.equal(maintenance.isDown(), true);

      const payload = readMaintenanceFile(downPath);
      assert.ok(payload);
      assert.equal(payload.retryAfterSeconds, 120);
      assert.equal(payload.secret, "letmein");
      assert.deepEqual(payload.except, ["/up", "/health/*"]);
      assert.equal(payload.status, 503);

      // Live HTTP requests through fileMaintenanceMode middleware
      const blocked = await app.handle(new TarvaRequest({ method: "GET", target: "/" }));
      assert.equal(blocked.status, 503);
      assert.equal(blocked.header("retry-after"), "120");

      const exempt = await app.handle(new TarvaRequest({ method: "GET", target: "/up" }));
      assert.equal(exempt.status, 200);
      assert.equal(exempt.body.kind, "bytes");
      assert.equal(new TextDecoder().decode(exempt.body.bytes), "ok");

      const bypass = await app.handle(new TarvaRequest({ method: "GET", target: "/letmein" }));
      assert.equal(bypass.status, 302);
      assert.ok(bypass.header("set-cookie")?.includes(MaintenanceMode.BYPASS_COOKIE));

      // Bring back up
      const upRes = await tester.call("up");
      upRes.assertSuccessful().expectsOutput("Application is now live.");
      assert.equal(existsSync(downPath), false);
      assert.equal(maintenance.isDown(), false);

      const live = await app.handle(new TarvaRequest({ method: "GET", target: "/" }));
      assert.equal(live.status, 200);
      assert.equal(live.body.kind, "bytes");
      assert.equal(new TextDecoder().decode(live.body.bytes), "welcome");

      // Idempotent second up
      const alreadyUp = await tester.call("up");
      alreadyUp.assertSuccessful().expectsOutput("Application is already up.");
    } finally {
      await app.close();
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("migrate, migrate:status, migrate:fresh, and db:seed work with Migrator & DatabaseSeeders and enforce production --force guard", async () => {
    const db = await openSqlite(":memory:");
    const migrations: Migration[] = [
      {
        id: "001_create_items",
        async up(schema) {
          await schema.create("items", (t) => {
            t.id();
            t.string("name", 100);
          });
        },
      },
      {
        id: "002_create_tags",
        async up(schema) {
          await schema.create("tags", (t) => {
            t.id();
            t.string("label", 50);
          });
        },
      },
    ];

    const itemsSeeder = defineSeeder("ItemsSeeder", async ({ db: d }) => {
      await d.table("items").insert({ name: "Widget" });
    });
    const tagsSeeder = defineSeeder("TagsSeeder", async ({ db: d }) => {
      await d.table("tags").insert({ label: "featured" });
    });
    const seeders = new DatabaseSeeders(itemsSeeder, tagsSeeder);
    const migrator = new Migrator(db, migrations);

    const devApp = buildTestApp({ APP_ENV: "local" });
    const prodApp = buildTestApp({ APP_ENV: "production" });

    try {
      const devTester = TestConsole.of(devApp, { db, migrator, seeders });

      // Status before migrate: both pending
      const statusBefore = await devTester.call("migrate:status");
      statusBefore
        .assertSuccessful()
        .expectsOutputToContain("001_create_items")
        .expectsOutputToContain("Pending");

      // Run migrate
      const migRes = await devTester.call("migrate");
      migRes
        .assertSuccessful()
        .expectsOutputToContain("Migrated: 001_create_items")
        .expectsOutputToContain("Migrated: 002_create_tags");

      // Second migrate is a no-op
      (await devTester.call("migrate")).assertSuccessful().expectsOutput("Nothing to migrate.");

      // Status after migrate: Ran
      const statusAfter = await devTester.call("migrate:status", "--json");
      statusAfter.assertSuccessful();
      const statuses = JSON.parse(statusAfter.output) as Array<{ id: string; status: string }>;
      assert.deepEqual(statuses, [
        { id: "001_create_items", status: "Ran" },
        { id: "002_create_tags", status: "Ran" },
      ]);

      // db:seed with --class runs only selected seeder
      const seedOne = await devTester.call("db:seed", "--class", "ItemsSeeder");
      seedOne
        .assertSuccessful()
        .expectsOutputToContain("Seeded: ItemsSeeder")
        .doesntExpectOutput("TagsSeeder");
      assert.equal(await db.table("items").count(), 1);
      assert.equal(await db.table("tags").count(), 0);

      // Unknown --class fails
      (await devTester.call("db:seed", "--class", "MissingSeeder"))
        .assertFailed()
        .expectsErrorOutput('Seeder "MissingSeeder" not found.');

      // Full db:seed runs all seeders
      (await devTester.call("db:seed"))
        .assertSuccessful()
        .expectsOutputToContain("Seeded: ItemsSeeder")
        .expectsOutputToContain("Seeded: TagsSeeder");
      assert.equal(await db.table("items").count(), 2);
      assert.equal(await db.table("tags").count(), 1);

      // migrate:fresh drops all tables and re-applies migrations (empty tables again)
      const freshRes = await devTester.call("migrate:fresh");
      freshRes
        .assertSuccessful()
        .expectsOutputToContain("Dropped 3 table(s).")
        .expectsOutputToContain("Migrated: 001_create_items");
      assert.equal(await db.table("items").count(), 0);

      // Production --force guard blocks migrate, migrate:fresh, and db:seed without --force
      const prodTester = TestConsole.of(prodApp, { db, migrator, seeders });
      (await prodTester.call("migrate")).assertFailed().expectsErrorOutput("--force");
      (await prodTester.call("migrate:fresh")).assertFailed().expectsErrorOutput("--force");
      (await prodTester.call("db:seed")).assertFailed().expectsErrorOutput("--force");

      // Passing --force in production succeeds
      (await prodTester.call("migrate:fresh", "--force", "--seed"))
        .assertSuccessful()
        .expectsOutputToContain("Seeded: ItemsSeeder");
      assert.equal(await db.table("items").count(), 1);
      assert.equal(await db.table("tags").count(), 1);
    } finally {
      await devApp.close();
      await prodApp.close();
      await db.close();
    }
  });

  it("queue:work runs jobs side by side, within its limits of jobs and time", { timeout: 20_000 }, async () => {
    const app = buildTestApp();
    const driver = new MemoryQueueDriver();
    const retryTimes: Array<number | undefined> = [];
    const pop = driver.pop.bind(driver);
    driver.pop = (queue, now, retryAfterMs) => {
      retryTimes.push(retryAfterMs);
      return pop(queue, now, retryAfterMs);
    };
    const queue = new QueueManager(driver);
    let active = 0;
    let most = 0;
    let done = 0;
    const slow: JobHandler<number> = {
      name: "Slow",
      async handle(followUps) {
        most = Math.max(most, ++active);
        await new Promise((resolve) => setTimeout(resolve, 40));
        active--;
        done++;
        for (let i = 0; i < followUps; i++) await queue.dispatch(slow, 0);
      },
    };
    const push = async (count: number, followUps = 0) => {
      // In the app, whose clock decides when a job is due.
      await app.call(async () => {
        for (let i = 0; i < count; i++) await queue.dispatch(slow, followUps);
      });
    };
    try {
      const tester = TestConsole.of(app, { queue });
      await push(9);
      (await tester.call("queue:work", "--concurrency", "3", "--max-jobs", "7", "--retry-after", "120"))
        .assertSuccessful()
        .expectsOutputToContain("after processing 7 job(s)");
      assert.equal(done, 7);
      assert.equal(most, 3);
      assert.ok(retryTimes.every((ms) => ms === 120_000));

      // One of the jobs adds four more after the other workers have found the queue empty.
      await push(1, 4);
      await tester.call("queue:work", "--concurrency", "3", "--stop-when-empty");
      assert.equal(done, 14);

      const started = performance.now();
      (await tester.call("queue:work", "--max-time", "0.2", "--sleep", "60000")).assertSuccessful();
      const elapsed = performance.now() - started;
      assert.ok(elapsed >= 190 && elapsed < 5_000, `stopped after ${elapsed} ms`);

      for (const [option, value] of [["concurrency", "0"], ["retry-after", "0"], ["max-time", "-1"]]) {
        (await tester.call("queue:work", `--${option}=${value}`)).assertFailed().expectsErrorOutput(`--${option}`);
      }

      driver.pop = async () => {
        throw new Error("connection lost");
      };
      (await tester.call("queue:work", "--concurrency", "3")).assertFailed();
    } finally {
      await app.close();
    }
  });

  it("queue:work, queue:failed, queue:retry, and queue:flush operate on QueueManager", async () => {
    const app = buildTestApp();
    const driver = new MemoryQueueDriver();
    const queue = new QueueManager(driver);

    const processed: string[] = [];
    let shouldFail = true;

    const emailJob: JobHandler<{ to: string }> = {
      name: "SendEmail",
      queue: "emails",
      maxAttempts: 1,
      async handle(payload) {
        processed.push(`email:${payload.to}`);
      },
    };

    const flakyJob: JobHandler<{ id: string }> = {
      name: "FlakyTask",
      maxAttempts: 1,
      async handle(payload) {
        if (shouldFail) {
          throw new Error(`boom:${payload.id}`);
        }
        processed.push(`recovered:${payload.id}`);
      },
    };

    queue.register(emailJob).register(flakyJob);
    await app.call(async () => {
      await queue.dispatch(emailJob, { to: "a@example.com" });
      await queue.dispatch(emailJob, { to: "b@example.com" });
      await queue.dispatch(flakyJob, { id: "job-1" });
      await queue.dispatch(flakyJob, { id: "job-2" });
    });

    try {
      const tester = TestConsole.of(app, { queue });

      // --once processes a single job on the emails queue
      (await tester.call("queue:work", "--once", "--queue", "emails"))
        .assertSuccessful()
        .expectsOutputToContain('Processed 1 job from queue "emails"');
      assert.deepEqual(processed, ["email:a@example.com"]);

      // --max-jobs 2 on default queue processes the two flaky jobs (both fail)
      (await tester.call("queue:work", "--queue", "default", "--max-jobs", "2"))
        .assertSuccessful()
        .expectsOutputToContain("after processing 2 job(s)");

      // queue:failed lists both failed jobs
      const failedRes = await tester.call("queue:failed", "--json");
      failedRes.assertSuccessful();
      const failedList = JSON.parse(failedRes.output) as Array<{ id: string; jobName: string; error: string }>;
      assert.equal(failedList.length, 2);
      assert.equal(failedList[0]!.jobName, "FlakyTask");

      const tableRes = await tester.call("queue:failed");
      tableRes.assertSuccessful().expectsOutputToContain("FlakyTask").expectsOutputToContain("boom:job-1");

      // Retry unknown ID fails
      (await tester.call("queue:retry", "missing-id")).assertFailed().expectsErrorOutput("not found");

      // Retry first failed job and work it successfully
      shouldFail = false;
      const retryOne = await tester.call("queue:retry", failedList[0]!.id);
      retryOne.assertSuccessful().expectsOutputToContain("pushed back onto the queue");

      (await tester.call("queue:work", "--once", "--queue", "default")).assertSuccessful();
      assert.ok(processed.includes("recovered:job-1"));

      // Flush remaining failed job
      const flushRes = await tester.call("queue:flush");
      flushRes.assertSuccessful().expectsOutputToContain("1 removed");
      (await tester.call("queue:failed")).assertSuccessful().expectsOutput("No failed jobs.");
    } finally {
      await app.close();
    }
  });

  it("schedule:list, schedule:run, and schedule:work execute scheduled tasks", async () => {
    const app = buildTestApp(); // FixedClock at 2026-06-15T12:00:00Z
    const scheduler = new Scheduler();
    const runs: string[] = [];

    scheduler.task("heartbeat", () => {
      runs.push("heartbeat");
    }).everyMinute();

    scheduler.task("midnight-cleanup", () => {
      runs.push("midnight-cleanup");
    }).dailyAt(0, 0);

    try {
      const tester = TestConsole.of(app, { scheduler });

      const listRes = await tester.call("schedule:list");
      listRes
        .assertSuccessful()
        .expectsOutputToContain("heartbeat")
        .expectsOutputToContain("* * * * *")
        .expectsOutputToContain("midnight-cleanup")
        .expectsOutputToContain("0 0 * * *");

      const runRes = await tester.call("schedule:run");
      runRes
        .assertSuccessful()
        .expectsOutput("Ran scheduled task: heartbeat")
        .doesntExpectOutput("midnight-cleanup");
      assert.deepEqual(runs, ["heartbeat"]);

      const workRes = await tester.call("schedule:work", "--interval", "10", "--ticks", "2");
      workRes
        .assertSuccessful()
        .expectsOutputToContain("Scheduler worker stopped after 2 tick(s).");
      assert.equal(runs.length, 3);
      (await tester.call("schedule:work", "--interval", "10", "--max-ticks=1")).assertSuccessful();
      assert.equal(runs.length, 4);
    } finally {
      await app.close();
    }
  });

  it("supports custom command registration and verifies PendingCommand assertion failures", async () => {
    const cli = new ConsoleApplication();
    cli.register({
      name: "greet",
      description: "Greet a user by name",
      arguments: [{ name: "target", required: true }],
      options: [
        { name: "loud", alias: "l", type: "boolean", description: "Shout the greeting" },
        { name: "times", alias: "n", type: "number", default: 1, description: "Repeat count" },
      ],
      run(ctx) {
        const target = ctx.argument(0);
        if (!target) {
          ctx.out.error("Missing target name");
          return 2;
        }
        const msg = ctx.flag("loud") ? `HELLO ${target.toUpperCase()}!` : `Hello ${target}`;
        const times = ctx.numberOption("times") ?? 1;
        for (let i = 0; i < times; i++) {
          ctx.out.line(msg);
        }
        return 0;
      },
    });

    const tester = TestConsole.of(cli);

    // String command invocation + short alias + number option
    const res = await tester.call("greet tarva -l --times 2");
    res
      .assertSuccessful()
      .expectsOutput("HELLO TARVA!")
      .expectsOutputToContain("TARVA")
      .doesntExpectOutput("Goodbye");
    assert.deepEqual(res.outputLines(), ["HELLO TARVA!", "HELLO TARVA!"]);

    // Non-zero custom exit code & stderr
    const errRes = await tester.call("greet");
    errRes.assertFailed().assertExitCode(2).expectsErrorOutput("Missing target name");

    // Verify assertion helpers throw when expectations fail
    assert.throws(() => res.assertFailed());
    assert.throws(() => res.assertExitCode(1));
    assert.throws(() => res.expectsOutput("NOT PRESENT"));
    assert.throws(() => res.doesntExpectOutput("HELLO"));
    assert.throws(() => errRes.assertSuccessful());
  });

  it("runs commands and seeders inside the app, so that DB and other services are there", async () => {
    const db = await openSqlite(":memory:");
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withServices(DB_KEY, () => new DatabaseManager(db))
      .build();
    const cli = ConsoleApplication.for(app, {
      migrations: [{ id: "001_items", up: (schema) => schema.create("items", (t) => void t.string("name")) }],
      seeders: [defineSeeder("Items", async () => void (await DB.table("items").insert({ name: "Widget" })))],
    }).command("items", "Count the items", async ({ out }) => out.line(`items: ${await DB.table("items").count()}`));
    const tester = new TestConsole(cli);
    (await tester.call("migrate")).assertSuccessful();
    (await tester.call("db:seed")).assertSuccessful();
    (await tester.call("items")).assertSuccessful().expectsOutputToContain("items: 1");
    await db.close();
  });
});
