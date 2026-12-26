import { randomBytes } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import path from "node:path";
import type { Application } from "@tarvajs/core";
import {
  DB_KEY,
  DatabaseSeeders,
  Migrator,
  quoteIdent,
  type Database,
  type Migration,
  type SeederInput,
} from "@tarvajs/database";
import {
  OpenApiGenerator,
  QUEUE_KEY,
  WayfinderGenerator,
  type QueueManager,
  type ScheduledTask,
  type Scheduler,
} from "@tarvajs/async";
import type { ConsoleApplication, ConsoleCommand, ConsoleCommandContext } from "./console.js";
import {
  DEFAULT_MAINTENANCE_RELATIVE_PATH,
  deleteMaintenanceFile,
  writeMaintenanceFile,
} from "./maintenance.js";

function resolveEnvironment(app: Application | undefined): string {
  return app?.env ?? process.env["APP_ENV"] ?? "local";
}

function checkProductionGuard(ctx: ConsoleCommandContext): boolean {
  const env = resolveEnvironment(ctx.app);
  if (env === "production" && !ctx.flag("force")) {
    ctx.out.error("Application in production! Pass --force to run this command.");
    return false;
  }
  return true;
}

function resolveDatabase(consoleApp: ConsoleApplication): Database | undefined {
  if (consoleApp.db) return consoleApp.db;
  if (consoleApp.migrator) {
    const internalDb = (consoleApp.migrator as unknown as { db?: Database }).db;
    if (internalDb) return internalDb;
  }
  if (consoleApp.app) {
    return consoleApp.app.call(() => (DB_KEY.isBound() ? DB_KEY.get().connection() : undefined));
  }
  return undefined;
}

function resolveMigrator(consoleApp: ConsoleApplication): Migrator | undefined {
  if (consoleApp.migrator) return consoleApp.migrator;
  const db = resolveDatabase(consoleApp);
  if (db && consoleApp.migrations) {
    return new Migrator(db, consoleApp.migrations);
  }
  return undefined;
}

function resolveQueue(consoleApp: ConsoleApplication): QueueManager | undefined {
  if (consoleApp.queue) return consoleApp.queue;
  if (consoleApp.app) {
    return consoleApp.app.call(() => (QUEUE_KEY.isBound() ? QUEUE_KEY.get() : undefined));
  }
  return undefined;
}

function extractMigratorMigrations(migrator: Migrator): readonly Migration[] {
  const raw = (migrator as unknown as { migrations?: readonly Migration[] }).migrations;
  return Array.isArray(raw) ? raw : [];
}

function extractSeederInputs(
  source: DatabaseSeeders | readonly SeederInput[] | undefined,
): readonly SeederInput[] {
  if (!source) return [];
  if (Array.isArray(source)) return source;
  const internal = (source as unknown as { seeders?: readonly SeederInput[] }).seeders;
  return Array.isArray(internal) ? internal : [];
}

function seederLabel(input: SeederInput): string {
  if (typeof input === "function") {
    try {
      const inst = new input();
      return inst.name ?? input.name ?? "AnonymousSeeder";
    } catch {
      return input.name || "AnonymousSeeder";
    }
  }
  return input.name ?? input.constructor?.name ?? "InlineSeeder";
}

function extractScheduledTasks(scheduler: Scheduler): readonly ScheduledTask[] {
  const raw = (scheduler as unknown as { tasks?: readonly ScheduledTask[] }).tasks;
  return Array.isArray(raw) ? raw : [];
}

function extractRegisteredServices(app: Application | undefined): readonly string[] {
  if (!app) return [];
  const raw = (app as unknown as { services?: Map<symbol, unknown> }).services;
  if (!(raw instanceof Map)) return [];
  const names: string[] = [];
  for (const sym of raw.keys()) {
    const desc = sym.description ?? sym.toString();
    names.push(desc.startsWith("tarva.service.") ? desc.slice("tarva.service.".length) : desc);
  }
  return names;
}

function runtimeDescription(): string {
  const bunObj = (globalThis as Record<string, unknown>)["Bun"] as { version?: string } | undefined;
  if (bunObj && typeof bunObj.version === "string") {
    return `Bun ${bunObj.version}`;
  }
  return `Node.js ${process.version}`;
}

function writeFileAtomic(filePath: string, content: string): void {
  const resolved = path.resolve(filePath);
  const dir = path.dirname(resolved);
  mkdirSync(dir, { recursive: true });
  const tmpPath = path.join(
    dir,
    `.${path.basename(resolved)}.${process.pid}.${randomBytes(6).toString("hex")}.tmp`,
  );
  writeFileSync(tmpPath, content, "utf8");
  renameSync(tmpPath, resolved);
}

function updateEnvAppKey(content: string, key: string, force: boolean): string | null {
  const lines = content.length === 0 ? [] : content.split("\n");
  let found = false;
  const out: string[] = [];

  for (const line of lines) {
    if (line.startsWith("APP_KEY=")) {
      const current = line.slice("APP_KEY=".length).trim();
      if (current.length > 0 && !force) {
        return null;
      }
      out.push(`APP_KEY=${key}`);
      found = true;
    } else {
      out.push(line);
    }
  }

  if (!found) {
    if (out.length > 0 && out[out.length - 1] !== "") {
      out.push(`APP_KEY=${key}`);
    } else if (out.length > 0 && out[out.length - 1] === "") {
      out[out.length - 1] = `APP_KEY=${key}`;
      out.push("");
    } else {
      out.push(`APP_KEY=${key}`, "");
    }
  }

  return out.join("\n");
}

/** Not `unref`ed: between jobs, this timer is all that keeps a worker process alive. */
function sleepAbortable(ms: number, signal?: AbortSignal): Promise<void> {
  if (signal?.aborted) return Promise.resolve();
  return new Promise((resolve) => {
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      signal?.removeEventListener("abort", onAbort);
      resolve();
    }, Math.max(1, ms));
    signal?.addEventListener("abort", onAbort, { once: true });
  });
}

async function dropAllTables(db: Database): Promise<number> {
  if (db.dialect === "sqlite") {
    await db.execute("PRAGMA foreign_keys = OFF");
    try {
      const rows = await db.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\'",
      );
      for (const row of rows) {
        const name = String(row["name"]);
        await db.execute(`DROP TABLE IF EXISTS ${quoteIdent("sqlite", name)}`);
      }
      return rows.length;
    } finally {
      await db.execute("PRAGMA foreign_keys = ON");
    }
  }

  if (db.dialect === "postgres") {
    const rows = await db.query(
      "SELECT tablename AS name FROM pg_tables WHERE schemaname = current_schema()",
    );
    for (const row of rows) {
      const name = String(row["name"]);
      await db.execute(`DROP TABLE IF EXISTS ${quoteIdent("postgres", name)} CASCADE`);
    }
    return rows.length;
  }

  await db.execute("SET FOREIGN_KEY_CHECKS = 0");
  try {
    const rows = await db.query(
      "SELECT table_name AS name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'",
    );
    for (const row of rows) {
      const name = String(row["name"]);
      await db.execute(`DROP TABLE IF EXISTS ${quoteIdent("mysql", name)}`);
    }
    return rows.length;
  } finally {
    await db.execute("SET FOREIGN_KEY_CHECKS = 1");
  }
}

export function createBuiltInCommands(): ConsoleCommand[] {
  const aboutCmd: ConsoleCommand = {
    name: "about",
    description: "Display basic information about the Tarva application and runtime",
    options: [
      { name: "json", type: "boolean", description: "Output application info as JSON" },
    ],
    run(ctx) {
      const services = extractRegisteredServices(ctx.app);
      const routeCount = ctx.app ? ctx.app.routes().routes().length : 0;
      const info = {
        application: ctx.app?.name ?? "Tarva",
        tarvaVersion: ctx.console.version,
        runtime: runtimeDescription(),
        environment: resolveEnvironment(ctx.app),
        debug: ctx.app ? ctx.app.debug : false,
        routes: routeCount,
        services,
      };

      if (ctx.flag("json")) {
        ctx.out.line(JSON.stringify(info, null, 2));
        return 0;
      }

      ctx.out.table(
        ["Setting", "Value"],
        [
          ["Application", info.application],
          ["Tarva TS Version", info.tarvaVersion],
          ["Runtime", info.runtime],
          ["Environment", info.environment],
          ["Debug Mode", info.debug ? "ENABLED" : "OFF"],
          ["Routes", String(info.routes)],
          [
            "Registered Services",
            services.length > 0 ? `${services.length} (${services.join(", ")})` : "0",
          ],
        ],
      );
      return 0;
    },
  };

  const keyGenerateCmd: ConsoleCommand = {
    name: "key:generate",
    description: "Set the application encryption key (base64:<32-random-bytes>)",
    options: [
      { name: "show", type: "boolean", description: "Display the generated key instead of modifying .env" },
      { name: "force", alias: "f", type: "boolean", description: "Overwrite an existing APP_KEY in .env" },
      { name: "env", type: "string", description: "Path to the .env file to update" },
    ],
    run(ctx) {
      const generated = `base64:${randomBytes(32).toString("base64")}`;
      if (ctx.flag("show")) {
        ctx.out.line(generated);
        return 0;
      }

      const envPath = path.resolve(ctx.option<string | undefined>("env") ?? ctx.console.envFile);
      const existing = existsSync(envPath) ? readFileSync(envPath, "utf8") : "";
      const updated = updateEnvAppKey(existing, generated, ctx.flag("force"));
      if (updated === null) {
        ctx.out.error("APP_KEY is already set. Pass --force to replace it.");
        return 1;
      }

      writeFileAtomic(envPath, updated);
      ctx.out.success("Application key set successfully.");
      return 0;
    },
  };

  const routeListCmd: ConsoleCommand = {
    name: "route:list",
    description: "List all registered HTTP routes",
    options: [
      { name: "method", alias: "m", type: "string", description: "Filter routes by HTTP method" },
      { name: "path", alias: "p", type: "string", description: "Filter routes whose URI contains this substring" },
      { name: "name", type: "string", description: "Filter routes whose name contains this substring" },
      { name: "json", type: "boolean", description: "Output routes as JSON" },
    ],
    run(ctx) {
      if (!ctx.app) {
        ctx.out.error("No Application instance is attached to this console.");
        return 1;
      }

      const methodFilter = ctx.option<string | undefined>("method")?.toUpperCase();
      const pathFilter = ctx.option<string | undefined>("path");
      const nameFilter = ctx.option<string | undefined>("name");

      const routes = ctx.app.routes().routes().filter((r) => {
        if (methodFilter && !r.methods.some((m) => m.toUpperCase() === methodFilter)) {
          return false;
        }
        if (pathFilter && !r.uri.includes(pathFilter)) {
          return false;
        }
        if (nameFilter && !(r.name ?? "").includes(nameFilter)) {
          return false;
        }
        return true;
      });

      if (ctx.flag("json")) {
        ctx.out.line(
          JSON.stringify(
            routes.map((r) => ({
              methods: r.methods,
              uri: r.uri,
              name: r.name ?? null,
              middleware: r.middlewareNames,
            })),
            null,
            2,
          ),
        );
        return 0;
      }

      if (routes.length === 0) {
        ctx.out.info("No routes found.");
        return 0;
      }

      ctx.out.table(
        ["METHOD", "URI", "NAME", "MIDDLEWARE"],
        routes.map((r) => [
          r.methods.join("|"),
          r.uri,
          r.name ?? "",
          r.middlewareNames.join(", "),
        ]),
      );
      return 0;
    },
  };

  const wayfinderGenerateCmd: ConsoleCommand = {
    name: "wayfinder:generate",
    description: "Generate typed TypeScript route URL helpers (Wayfinder)",
    options: [
      { name: "out", alias: "o", type: "string", description: "Output file path (default: resources/js/wayfinder/routes.ts)" },
      { name: "stdout", type: "boolean", description: "Print generated TypeScript to stdout instead of writing a file" },
    ],
    run(ctx) {
      if (!ctx.app) {
        ctx.out.error("No Application instance is attached to this console.");
        return 1;
      }

      const generated = WayfinderGenerator.generate(ctx.app.routes());
      if (ctx.flag("stdout")) {
        ctx.out.write(generated);
        return 0;
      }

      const outOpt = ctx.option<string | undefined>("out");
      const target = outOpt
        ? path.resolve(outOpt)
        : path.join(ctx.console.projectRoot, "resources", "js", "wayfinder", "routes.ts");
      writeFileAtomic(target, generated);
      ctx.out.success(`Wrote Wayfinder routes to ${target}`);
      return 0;
    },
  };

  const openapiGenerateCmd: ConsoleCommand = {
    name: "openapi:generate",
    description: "Generate an OpenAPI 3.1.0 JSON specification from registered routes",
    options: [
      { name: "out", alias: "o", type: "string", description: "Output JSON file path (default: openapi.json)" },
      { name: "stdout", type: "boolean", description: "Print OpenAPI JSON to stdout instead of writing a file" },
      { name: "title", type: "string", description: "API title (defaults to application name)" },
      { name: "version", type: "string", default: "1.0.0", description: "API version (default: 1.0.0)" },
    ],
    run(ctx) {
      if (!ctx.app) {
        ctx.out.error("No Application instance is attached to this console.");
        return 1;
      }

      const title = ctx.option<string | undefined>("title") ?? ctx.app.name;
      const version = ctx.option<string | undefined>("version") ?? "1.0.0";
      const spec = OpenApiGenerator.generate(ctx.app.routes(), { title, version });
      const json = JSON.stringify(spec, null, 2) + "\n";

      if (ctx.flag("stdout")) {
        ctx.out.write(json);
        return 0;
      }

      const outOpt = ctx.option<string | undefined>("out");
      const target = outOpt
        ? path.resolve(outOpt)
        : path.join(ctx.console.projectRoot, "openapi.json");
      writeFileAtomic(target, json);
      ctx.out.success(`Wrote OpenAPI 3.1.0 spec to ${target}`);
      return 0;
    },
  };

  const downCmd: ConsoleCommand = {
    name: "down",
    description: "Put the application into maintenance mode",
    options: [
      { name: "retry", type: "number", description: "Retry-After header value in seconds" },
      { name: "secret", type: "string", description: "Secret phrase allowing maintenance bypass" },
      { name: "except", type: "string[]", description: "Paths exempt from maintenance mode (repeatable or comma-separated)" },
      { name: "status", type: "number", default: 503, description: "HTTP status code returned while down (default: 503)" },
      { name: "redirect", type: "string", description: "Redirect path after successful bypass" },
      { name: "path", type: "string", description: `Maintenance file path (default: ${DEFAULT_MAINTENANCE_RELATIVE_PATH})` },
    ],
    run(ctx) {
      const retry = ctx.numberOption("retry");
      if (retry !== undefined && (!Number.isInteger(retry) || retry < 0)) {
        ctx.out.error(`--retry must be a non-negative integer, got: ${retry}`);
        return 1;
      }

      const status = ctx.numberOption("status") ?? 503;
      if (!Number.isInteger(status) || status < 100 || status > 599) {
        ctx.out.error(`--status must be a valid HTTP status code (100-599), got: ${status}`);
        return 1;
      }

      const secret = ctx.option<string | undefined>("secret");
      const redirect = ctx.option<string | undefined>("redirect");
      const rawExcept = ctx.stringListOption("except");
      const except = [...new Set(rawExcept.map((p) => (p.startsWith("/") ? p : `/${p}`)))];

      const filePath = path.resolve(
        ctx.option<string | undefined>("path") ?? ctx.console.maintenancePath,
      );

      writeMaintenanceFile(filePath, {
        time: ctx.app ? ctx.app.clock.now().getTime() : Date.now(),
        ...(retry !== undefined ? { retry, retryAfterSeconds: retry } : {}),
        ...(secret ? { secret } : {}),
        except,
        status,
        ...(redirect ? { redirect } : {}),
      });

      if (ctx.console.maintenance) {
        ctx.console.maintenance.down({
          ...(retry !== undefined ? { retryAfterSeconds: retry } : {}),
          ...(secret ? { secret } : {}),
          except,
          status,
          ...(redirect ? { redirectTo: redirect } : {}),
        });
      }

      ctx.out.success("Application is now in maintenance mode.");
      return 0;
    },
  };

  const upCmd: ConsoleCommand = {
    name: "up",
    description: "Bring the application out of maintenance mode",
    options: [
      { name: "path", type: "string", description: `Maintenance file path (default: ${DEFAULT_MAINTENANCE_RELATIVE_PATH})` },
    ],
    run(ctx) {
      const filePath = path.resolve(
        ctx.option<string | undefined>("path") ?? ctx.console.maintenancePath,
      );
      const removed = deleteMaintenanceFile(filePath);
      const wasDownInMemory = ctx.console.maintenance?.isDown() ?? false;
      ctx.console.maintenance?.up();

      if (!removed && !wasDownInMemory) {
        ctx.out.info("Application is already up.");
        return 0;
      }
      ctx.out.success("Application is now live.");
      return 0;
    },
  };

  const migrateCmd: ConsoleCommand = {
    name: "migrate",
    description: "Run all pending database migrations",
    options: [
      { name: "force", alias: "f", type: "boolean", description: "Force running migrations in production" },
    ],
    async run(ctx) {
      if (!checkProductionGuard(ctx)) return 1;
      const migrator = resolveMigrator(ctx.console);
      if (!migrator) {
        ctx.out.error("No Migrator configured on this console.");
        return 1;
      }

      const ran = await migrator.migrate(ctx.app?.clock);
      if (ran.length === 0) {
        ctx.out.info("Nothing to migrate.");
        return 0;
      }
      for (const id of ran) {
        ctx.out.success(`Migrated: ${id}`);
      }
      ctx.out.info(`Applied ${ran.length} migration(s).`);
      return 0;
    },
  };

  const migrateStatusCmd: ConsoleCommand = {
    name: "migrate:status",
    description: "Show the status of each migration",
    options: [
      { name: "json", type: "boolean", description: "Output migration status as JSON" },
    ],
    async run(ctx) {
      const migrator = resolveMigrator(ctx.console);
      if (!migrator) {
        ctx.out.error("No Migrator configured on this console.");
        return 1;
      }

      const appliedIds = new Set(await migrator.applied());
      const registered = extractMigratorMigrations(migrator);
      const allIds = new Set<string>([...appliedIds, ...registered.map((m) => m.id)]);

      const rows = [...allIds].map((id) => ({
        id,
        status: appliedIds.has(id) ? "Ran" : "Pending",
      }));

      if (ctx.flag("json")) {
        ctx.out.line(JSON.stringify(rows, null, 2));
        return 0;
      }

      if (rows.length === 0) {
        ctx.out.info("No migrations found.");
        return 0;
      }

      ctx.out.table(
        ["Migration", "Status"],
        rows.map((r) => [r.id, r.status]),
      );
      return 0;
    },
  };

  const migrateFreshCmd: ConsoleCommand = {
    name: "migrate:fresh",
    description: "Drop all tables and re-run all migrations from scratch",
    options: [
      { name: "force", alias: "f", type: "boolean", description: "Force running in production" },
      { name: "seed", type: "boolean", description: "Run configured database seeders after migrating" },
    ],
    async run(ctx) {
      if (!checkProductionGuard(ctx)) return 1;
      const migrator = resolveMigrator(ctx.console);
      const db = resolveDatabase(ctx.console);
      if (!migrator || !db) {
        ctx.out.error("migrate:fresh requires both a Database and a Migrator configured on this console.");
        return 1;
      }

      const dropped = await dropAllTables(db);
      ctx.out.info(`Dropped ${dropped} table(s).`);

      const ran = await migrator.migrate(ctx.app?.clock);
      for (const id of ran) {
        ctx.out.success(`Migrated: ${id}`);
      }
      ctx.out.info(`Applied ${ran.length} migration(s).`);

      if (ctx.flag("seed")) {
        const seedInputs = extractSeederInputs(ctx.console.seeders);
        if (seedInputs.length > 0) {
          const executed = await DatabaseSeeders.call(db, ...seedInputs);
          for (const label of executed) {
            ctx.out.success(`Seeded: ${label}`);
          }
        }
      }

      return 0;
    },
  };

  const dbSeedCmd: ConsoleCommand = {
    name: "db:seed",
    description: "Seed the database with records",
    options: [
      { name: "class", type: "string", description: "The specific seeder name/class to run" },
      { name: "force", alias: "f", type: "boolean", description: "Force running seeders in production" },
    ],
    async run(ctx) {
      if (!checkProductionGuard(ctx)) return 1;
      const db = resolveDatabase(ctx.console);
      if (!db) {
        ctx.out.error("No Database configured on this console.");
        return 1;
      }

      const inputs = extractSeederInputs(ctx.console.seeders);
      if (inputs.length === 0) {
        ctx.out.error("No seeders registered on this console.");
        return 1;
      }

      const targetClass = ctx.option<string | undefined>("class");
      let selected: readonly SeederInput[] = inputs;
      if (targetClass) {
        const matched = inputs.filter((s) => seederLabel(s) === targetClass);
        if (matched.length === 0) {
          ctx.out.error(`Seeder "${targetClass}" not found.`);
          return 1;
        }
        selected = matched;
      }

      const executed = await DatabaseSeeders.call(db, ...selected);
      for (const label of executed) {
        ctx.out.success(`Seeded: ${label}`);
      }
      ctx.out.info("Database seeding completed successfully.");
      return 0;
    },
  };

  const queueWorkCmd: ConsoleCommand = {
    name: "queue:work",
    description: "Start processing jobs on the queue",
    options: [
      { name: "once", type: "boolean", description: "Process only the next available job and exit" },
      { name: "queue", alias: "q", type: "string", default: "default", description: "Comma-separated queue names to process (default: default)" },
      { name: "max-jobs", type: "number", description: "Maximum number of jobs to process before stopping" },
      { name: "sleep", type: "number", default: 50, description: "Milliseconds to sleep between empty polls (default: 50)" },
      { name: "stop-when-empty", type: "boolean", description: "Stop automatically when the queue is empty" },
      { name: "concurrency", type: "number", default: 1, description: "Number of jobs to work on at the same time (default: 1)" },
      { name: "retry-after", type: "number", description: "Seconds before a job that is not done goes to another worker" },
      { name: "max-time", type: "number", description: "Seconds to run before stopping (0 = no limit)" },
    ],
    async run(ctx) {
      const queue = resolveQueue(ctx.console);
      if (!queue) {
        ctx.out.error("No QueueManager configured on this console.");
        return 1;
      }

      const queueArg = ctx.option<string | undefined>("queue") ?? "default";
      const queues = queueArg
        .split(",")
        .map((q) => q.trim())
        .filter(Boolean);
      if (queues.length === 0) queues.push("default");

      const retryAfter = ctx.numberOption("retry-after");
      if (retryAfter !== undefined && !(retryAfter > 0)) {
        ctx.out.error(`--retry-after must be a positive number of seconds, got: ${retryAfter}`);
        return 1;
      }
      const retryAfterMs = retryAfter === undefined ? undefined : retryAfter * 1000;

      const runOne = async (): Promise<string | undefined> => {
        for (const q of queues) {
          const worked = ctx.app
            ? await ctx.app.call(() => queue.workOnce(q, retryAfterMs))
            : await queue.workOnce(q, retryAfterMs);
          if (worked) return q;
        }
        return undefined;
      };

      if (ctx.flag("once")) {
        const workedQueue = await runOne();
        if (workedQueue) {
          ctx.out.success(`Processed 1 job from queue "${workedQueue}".`);
        } else {
          ctx.out.info(`No jobs available on queue(s): ${queues.join(", ")}.`);
        }
        return 0;
      }

      const maxJobs = ctx.numberOption("max-jobs");
      if (maxJobs !== undefined && (!Number.isInteger(maxJobs) || maxJobs <= 0)) {
        ctx.out.error(`--max-jobs must be a positive integer, got: ${maxJobs}`);
        return 1;
      }

      const concurrency = ctx.numberOption("concurrency") ?? 1;
      if (!Number.isInteger(concurrency) || concurrency <= 0) {
        ctx.out.error(`--concurrency must be a positive integer, got: ${concurrency}`);
        return 1;
      }
      const maxTime = ctx.numberOption("max-time") ?? 0;
      if (!(maxTime >= 0)) {
        ctx.out.error(`--max-time must be a number of seconds, got: ${maxTime}`);
        return 1;
      }
      const deadline = maxTime > 0 ? performance.now() + maxTime * 1000 : Number.POSITIVE_INFINITY;

      const sleepMs = Math.max(5, ctx.numberOption("sleep") ?? 50);
      const stopWhenEmpty = ctx.flag("stop-when-empty");

      const ac = new AbortController();
      const onExternalAbort = () => ac.abort();
      if (ctx.signal) {
        if (ctx.signal.aborted) ac.abort();
        else ctx.signal.addEventListener("abort", onExternalAbort, { once: true });
      }
      const onSignal = () => ac.abort();
      process.on("SIGINT", onSignal);
      process.on("SIGTERM", onSignal);

      let processed = 0;
      let running = 0;
      const work = async (): Promise<void> => {
        while (!ac.signal.aborted && performance.now() < deadline) {
          if (maxJobs !== undefined && processed + running >= maxJobs) {
            if (processed >= maxJobs) break;
            // The jobs that run now may be the last ones, unless one of them finds the queue empty.
            await sleepAbortable(sleepMs, ac.signal);
            continue;
          }
          running += 1;
          let workedQueue: string | undefined;
          try {
            workedQueue = await runOne();
          } finally {
            running -= 1;
          }
          if (workedQueue) {
            processed += 1;
            ctx.out.info(`Processed job #${processed} from queue "${workedQueue}".`);
          } else if (stopWhenEmpty && running === 0) {
            break;
          } else {
            // While others still run, they may add jobs, so an empty queue is not the end yet.
            await sleepAbortable(Math.min(sleepMs, Math.max(0, deadline - performance.now())), ac.signal);
          }
        }
      };
      try {
        const workers = Array.from({ length: concurrency }, () =>
          work().catch((error: unknown) => {
            ac.abort(); // the others finish the job they have
            throw error;
          }),
        );
        const failed = (await Promise.allSettled(workers)).find((w) => w.status === "rejected");
        if (failed) throw failed.reason;
      } finally {
        process.off("SIGINT", onSignal);
        process.off("SIGTERM", onSignal);
        ctx.signal?.removeEventListener("abort", onExternalAbort);
      }

      ctx.out.success(`Queue worker stopped after processing ${processed} job(s).`);
      return 0;
    },
  };

  const queueFailedCmd: ConsoleCommand = {
    name: "queue:failed",
    description: "List all failed queue jobs",
    options: [
      { name: "json", type: "boolean", description: "Output failed jobs as JSON" },
    ],
    async run(ctx) {
      const queue = resolveQueue(ctx.console);
      if (!queue) {
        ctx.out.error("No QueueManager configured on this console.");
        return 1;
      }

      const failed = await queue.driver.failedJobs();
      if (ctx.flag("json")) {
        ctx.out.line(JSON.stringify(failed, null, 2));
        return 0;
      }

      if (failed.length === 0) {
        ctx.out.info("No failed jobs.");
        return 0;
      }

      ctx.out.table(
        ["ID", "QUEUE", "JOB", "FAILED AT", "ERROR"],
        failed.map((f) => [f.id, f.queue, f.jobName, f.failedAt, f.error]),
      );
      return 0;
    },
  };

  const queueRetryCmd: ConsoleCommand = {
    name: "queue:retry",
    description: "Retry a failed queue job by ID (or 'all')",
    arguments: [
      { name: "id", description: "Failed job ID or 'all'", required: true },
    ],
    async run(ctx) {
      const queue = resolveQueue(ctx.console);
      if (!queue) {
        ctx.out.error("No QueueManager configured on this console.");
        return 1;
      }

      const target = ctx.argument(0);
      if (!target) {
        ctx.out.error("Missing required argument <id> (or 'all').");
        return 1;
      }

      if (target === "all") {
        const runAll = async (): Promise<{ count: number; retried: number }> => {
          const failed = await queue.driver.failedJobs();
          let retried = 0;
          for (const f of failed) {
            if (await queue.driver.retryFailed(f.id)) {
              retried += 1;
            }
          }
          return { count: failed.length, retried };
        };
        const { count, retried } = ctx.app ? await ctx.app.call(runAll) : await runAll();
        if (count === 0) {
          ctx.out.info("No failed jobs to retry.");
          return 0;
        }
        ctx.out.success(`Pushed ${retried} failed job(s) back onto the queue.`);
        return 0;
      }

      const ok = ctx.app
        ? await ctx.app.call(() => queue.driver.retryFailed(target))
        : await queue.driver.retryFailed(target);
      if (!ok) {
        ctx.out.error(`Failed job [${target}] not found.`);
        return 1;
      }
      ctx.out.success(`The failed job [${target}] has been pushed back onto the queue.`);
      return 0;
    },
  };

  const queueFlushCmd: ConsoleCommand = {
    name: "queue:flush",
    description: "Delete all failed queue jobs",
    async run(ctx) {
      const queue = resolveQueue(ctx.console);
      if (!queue) {
        ctx.out.error("No QueueManager configured on this console.");
        return 1;
      }

      const removed = await queue.driver.flushFailed();
      ctx.out.success(`All failed jobs deleted successfully (${removed} removed).`);
      return 0;
    },
  };

  const scheduleRunCmd: ConsoleCommand = {
    name: "schedule:run",
    description: "Run all scheduled tasks that are currently due",
    async run(ctx) {
      const scheduler = ctx.console.scheduler;
      if (!scheduler) {
        ctx.out.error("No Scheduler configured on this console.");
        return 1;
      }

      const ran = ctx.app
        ? await ctx.app.call(() => scheduler.runDue(ctx.app!.clock.now()))
        : await scheduler.runDue();

      if (ran.length === 0) {
        ctx.out.info("No scheduled tasks are ready to run.");
        return 0;
      }
      for (const name of ran) {
        ctx.out.success(`Ran scheduled task: ${name}`);
      }
      return 0;
    },
  };

  const scheduleListCmd: ConsoleCommand = {
    name: "schedule:list",
    description: "List all registered scheduled tasks",
    options: [
      { name: "json", type: "boolean", description: "Output scheduled tasks as JSON" },
    ],
    run(ctx) {
      const scheduler = ctx.console.scheduler;
      if (!scheduler) {
        ctx.out.error("No Scheduler configured on this console.");
        return 1;
      }

      const tasks = extractScheduledTasks(scheduler);
      const now = ctx.app ? ctx.app.clock.now() : new Date();

      if (ctx.flag("json")) {
        ctx.out.line(
          JSON.stringify(
            tasks.map((t) => ({
              name: t.name,
              expression: t.expression,
              timezone: t.taskTimezone ?? "UTC",
              due: t.isDue(now),
            })),
            null,
            2,
          ),
        );
        return 0;
      }

      if (tasks.length === 0) {
        ctx.out.info("No scheduled tasks registered.");
        return 0;
      }

      ctx.out.table(
        ["TASK", "EXPRESSION", "TIMEZONE", "DUE"],
        tasks.map((t) => [t.name, t.expression, t.taskTimezone ?? "UTC", t.isDue(now) ? "yes" : "no"]),
      );
      return 0;
    },
  };

  const scheduleWorkCmd: ConsoleCommand = {
    name: "schedule:work",
    description: "Run due tasks at the start of each minute until stopped",
    options: [
      { name: "interval", type: "number", default: 60_000, description: "Run every so many milliseconds instead of each minute" },
      { name: "max-ticks", type: "number", description: "Maximum number of scheduler ticks to execute before stopping" },
      { name: "ticks", type: "number", description: "The same as --max-ticks" },
      { name: "once", type: "boolean", description: "Run a single scheduler tick and exit" },
    ],
    async run(ctx) {
      const scheduler = ctx.console.scheduler;
      if (!scheduler) {
        ctx.out.error("No Scheduler configured on this console.");
        return 1;
      }

      const intervalMs = Math.max(10, ctx.numberOption("interval") ?? 60_000);
      const maxTicks = ctx.flag("once") ? 1 : (ctx.numberOption("max-ticks") ?? ctx.numberOption("ticks"));
      if (maxTicks !== undefined && (!Number.isInteger(maxTicks) || maxTicks <= 0)) {
        ctx.out.error(`--ticks must be a positive integer, got: ${maxTicks}`);
        return 1;
      }

      const ac = new AbortController();
      const onExternalAbort = () => ac.abort();
      if (ctx.signal) {
        if (ctx.signal.aborted) ac.abort();
        else ctx.signal.addEventListener("abort", onExternalAbort, { once: true });
      }
      const onSignal = () => ac.abort();
      process.on("SIGINT", onSignal);
      process.on("SIGTERM", onSignal);

      let ticks = 0;
      let failed = false;
      const tick = async (at?: Date): Promise<void> => {
        ticks += 1;
        try {
          const ran = ctx.app
            ? await ctx.app.call(() => scheduler.runDue(at ?? ctx.app!.clock.now()))
            : await scheduler.runDue(at);
          for (const name of ran) {
            ctx.out.success(`Ran scheduled task: ${name}`);
          }
        } catch (error) {
          failed = true;
          const errors: unknown[] = error instanceof AggregateError ? error.errors : [error];
          for (const e of errors) {
            ctx.out.error(`Scheduled task failed: ${e instanceof Error ? e.message : String(e)}`);
          }
        }
      };
      try {
        if (intervalMs === 60_000 && maxTicks === undefined) {
          const first = tick();
          await scheduler.everyMinute(tick, ac.signal);
          await first;
        }
        while (!ac.signal.aborted) {
          await tick();
          if (maxTicks !== undefined && ticks >= maxTicks) {
            break;
          }
          await sleepAbortable(intervalMs, ac.signal);
        }
      } finally {
        process.off("SIGINT", onSignal);
        process.off("SIGTERM", onSignal);
        ctx.signal?.removeEventListener("abort", onExternalAbort);
      }

      ctx.out.info(`Scheduler worker stopped after ${ticks} tick(s).`);
      return maxTicks !== undefined && failed ? 1 : 0;
    },
  };

  return [
    aboutCmd,
    keyGenerateCmd,
    routeListCmd,
    wayfinderGenerateCmd,
    openapiGenerateCmd,
    downCmd,
    upCmd,
    migrateCmd,
    migrateStatusCmd,
    migrateFreshCmd,
    dbSeedCmd,
    queueWorkCmd,
    queueFailedCmd,
    queueRetryCmd,
    queueFlushCmd,
    scheduleRunCmd,
    scheduleListCmd,
    scheduleWorkCmd,
  ];
}
