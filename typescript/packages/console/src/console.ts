import path from "node:path";
import type { Application, MaintenanceMode } from "@tarvajs/core";
import type { Database, DatabaseSeeders, Migration, Migrator, SeederInput } from "@tarvajs/database";
import type { QueueManager, Scheduler } from "@tarvajs/async";
import { createBuiltInCommands } from "./commands.js";
import { DEFAULT_MAINTENANCE_RELATIVE_PATH } from "./maintenance.js";
import { ConsoleOutput, type ConsoleWriter } from "./output.js";
import {
  OptionParseError,
  parseCommandArgs,
  type CommandArgumentDef,
  type CommandOptionDef,
} from "./parser.js";

export interface ConsoleCommandContext {
  readonly app?: Application;
  readonly console: ConsoleApplication;
  readonly args: readonly string[];
  readonly options: Readonly<Record<string, boolean | string | number | readonly string[] | undefined>>;
  readonly out: ConsoleOutput;
  readonly signal?: AbortSignal;
  option<T = string | undefined>(name: string): T;
  flag(name: string): boolean;
  numberOption(name: string): number | undefined;
  stringListOption(name: string): readonly string[];
  argument(index: number): string | undefined;
}

export type ConsoleCommandHandler = (
  ctx: ConsoleCommandContext,
) => number | void | Promise<number | void>;

export interface ConsoleCommand {
  readonly name: string;
  readonly description: string;
  readonly arguments?: readonly CommandArgumentDef[];
  readonly options?: readonly CommandOptionDef[];
  readonly hidden?: boolean;
  run: ConsoleCommandHandler;
}

export interface ConsoleOptions {
  readonly app?: Application;
  readonly name?: string;
  readonly version?: string;
  readonly projectRoot?: string;
  readonly envFile?: string;
  readonly maintenancePath?: string;
  readonly maintenance?: MaintenanceMode;
  readonly db?: Database;
  readonly migrator?: Migrator;
  readonly migrations?: readonly Migration[];
  readonly seeders?: DatabaseSeeders | readonly SeederInput[];
  readonly queue?: QueueManager;
  readonly scheduler?: Scheduler;
  readonly stdout?: ConsoleWriter;
  readonly stderr?: ConsoleWriter;
  readonly ansi?: boolean;
  readonly signal?: AbortSignal;
}

/**
 * Zero-dependency Tarva TypeScript CLI application & command kernel.
 *
 * Registers all built-in Tarva operational commands (`about`, `key:generate`, `route:list`,
 * `wayfinder:generate`, `openapi:generate`, `down`, `up`, `migrate*`, `db:seed`, `queue:*`,
 * `schedule:*`) and supports custom command registration via `register(command)`.
 */
export class ConsoleApplication {
  readonly app?: Application;
  readonly name: string;
  readonly version: string;
  projectRoot: string;
  envFile: string;
  maintenancePath: string;
  maintenance?: MaintenanceMode;
  db?: Database;
  migrator?: Migrator;
  migrations?: readonly Migration[];
  seeders?: DatabaseSeeders | readonly SeederInput[];
  queue?: QueueManager;
  scheduler?: Scheduler;
  signal?: AbortSignal;

  private stdoutWriter: ConsoleWriter;
  private stderrWriter: ConsoleWriter;
  private ansiOption: boolean | undefined;
  private readonly registry = new Map<string, ConsoleCommand>();

  constructor(options: ConsoleOptions = {}) {
    this.app = options.app;
    this.name = options.name ?? "tarva";
    this.version = options.version ?? "0.1.0";
    this.projectRoot = path.resolve(options.projectRoot ?? process.cwd());
    this.envFile = options.envFile
      ? path.resolve(options.envFile)
      : path.join(this.projectRoot, ".env");
    this.maintenancePath = options.maintenancePath
      ? path.resolve(options.maintenancePath)
      : path.join(this.projectRoot, DEFAULT_MAINTENANCE_RELATIVE_PATH);
    this.maintenance = options.maintenance;
    this.db = options.db;
    this.migrator = options.migrator;
    this.migrations = options.migrations;
    this.seeders = options.seeders;
    this.queue = options.queue;
    this.scheduler = options.scheduler;
    this.stdoutWriter = options.stdout ?? process.stdout;
    this.stderrWriter = options.stderr ?? process.stderr;
    this.ansiOption = options.ansi;
    this.signal = options.signal;

    for (const cmd of createBuiltInCommands()) {
      this.register(cmd);
    }
  }

  static for(app: Application, options: Omit<ConsoleOptions, "app"> = {}): ConsoleApplication {
    return new ConsoleApplication({ ...options, app });
  }

  /** Registers (or replaces) a console command. */
  register(command: ConsoleCommand): this {
    this.registry.set(command.name, command);
    return this;
  }

  /** Convenience helper to register an inline command without constructing an object manually. */
  command(
    name: string,
    description: string,
    run: ConsoleCommandHandler,
    meta: {
      readonly arguments?: readonly CommandArgumentDef[];
      readonly options?: readonly CommandOptionDef[];
      readonly hidden?: boolean;
    } = {},
  ): this {
    return this.register({
      name,
      description,
      arguments: meta.arguments,
      options: meta.options,
      hidden: meta.hidden,
      run,
    });
  }

  withProjectRoot(root: string): this {
    this.projectRoot = path.resolve(root);
    this.envFile = path.join(this.projectRoot, ".env");
    this.maintenancePath = path.join(this.projectRoot, DEFAULT_MAINTENANCE_RELATIVE_PATH);
    return this;
  }

  withEnvFile(envFile: string): this {
    this.envFile = path.resolve(envFile);
    return this;
  }

  withMaintenancePath(filePath: string): this {
    this.maintenancePath = path.resolve(filePath);
    return this;
  }

  withMaintenance(mode: MaintenanceMode): this {
    this.maintenance = mode;
    return this;
  }

  withDatabase(db: Database): this {
    this.db = db;
    return this;
  }

  withMigrator(migrator: Migrator): this {
    this.migrator = migrator;
    return this;
  }

  withMigrations(migrations: readonly Migration[]): this {
    this.migrations = migrations;
    return this;
  }

  withSeeders(seeders: DatabaseSeeders | readonly SeederInput[]): this {
    this.seeders = seeders;
    return this;
  }

  withQueue(queue: QueueManager): this {
    this.queue = queue;
    return this;
  }

  withScheduler(scheduler: Scheduler): this {
    this.scheduler = scheduler;
    return this;
  }

  withOutput(stdout: ConsoleWriter, stderr?: ConsoleWriter, ansi?: boolean): this {
    this.stdoutWriter = stdout;
    if (stderr) this.stderrWriter = stderr;
    this.ansiOption = ansi;
    return this;
  }

  withSignal(signal: AbortSignal | undefined): this {
    this.signal = signal;
    return this;
  }

  commands(): readonly ConsoleCommand[] {
    return [...this.registry.values()];
  }

  getCommand(name: string): ConsoleCommand | undefined {
    return this.registry.get(name);
  }

  /** Executes the given CLI argv (excluding `node`/`bun` and script path) and returns an exit code. */
  async run(argv: readonly string[] = process.argv.slice(2)): Promise<number> {
    const out = new ConsoleOutput(this.stdoutWriter, this.stderrWriter, this.ansiOption);

    if (argv.length === 0) {
      this.printRootHelp(out);
      return 0;
    }

    const first = argv[0]!;
    if (first === "--help" || first === "-h" || first === "help" || first === "list") {
      if (first === "help" && argv[1]) {
        const target = this.registry.get(argv[1]!);
        if (!target) {
          out.error(`Command "${argv[1]}" is not defined.`);
          return 1;
        }
        this.printCommandHelp(out, target);
        return 0;
      }
      this.printRootHelp(out);
      return 0;
    }

    if (first === "--version" || first === "-V") {
      out.line(`${this.name} ${this.version}`);
      return 0;
    }

    const command = this.registry.get(first);
    if (!command) {
      out.error(`Command "${first}" is not defined.`);
      out.error(`Run "${this.name} --help" to see available commands.`);
      return 1;
    }

    let parsed;
    try {
      parsed = parseCommandArgs(argv.slice(1), command.options ?? []);
    } catch (err) {
      if (err instanceof OptionParseError) {
        out.error(err.message);
        return 1;
      }
      throw err;
    }

    if (parsed.helpRequested) {
      this.printCommandHelp(out, command);
      return 0;
    }

    const ctx: ConsoleCommandContext = {
      app: this.app,
      console: this,
      args: parsed.args,
      options: parsed.options,
      out,
      signal: this.signal,
      option<T = string | undefined>(name: string): T {
        return parsed.options[name] as T;
      },
      flag(name: string): boolean {
        return Boolean(parsed.options[name]);
      },
      numberOption(name: string): number | undefined {
        const v = parsed.options[name];
        return typeof v === "number" ? v : undefined;
      },
      stringListOption(name: string): readonly string[] {
        const v = parsed.options[name];
        return Array.isArray(v) ? (v as readonly string[]) : [];
      },
      argument(index: number): string | undefined {
        return parsed.args[index];
      },
    };

    try {
      // Inside the app, so that a command or seeder can use DB, models and other services.
      const result = await (this.app ? this.app.call(() => command.run(ctx)) : command.run(ctx));
      return typeof result === "number" ? result : 0;
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      out.error(msg);
      return 1;
    }
  }

  private printRootHelp(out: ConsoleOutput): void {
    out.line(out.bold(`${this.name} ${this.version}`));
    out.line();
    out.line(out.bold("Usage:"));
    out.line(`  ${this.name} <command> [options] [arguments]`);
    out.line();
    out.line(out.bold("Global Options:"));
    out.line("  -h, --help      Display help for the given command or list all commands");
    out.line("  -V, --version   Display the console version");
    out.line();
    out.line(out.bold("Available Commands:"));

    const visible = [...this.registry.values()]
      .filter((c) => !c.hidden)
      .sort((a, b) => a.name.localeCompare(b.name));
    const padWidth = visible.reduce((max, c) => Math.max(max, c.name.length), 0) + 2;
    for (const cmd of visible) {
      out.line(`  ${cmd.name.padEnd(padWidth)}${cmd.description}`);
    }
  }

  private printCommandHelp(out: ConsoleOutput, command: ConsoleCommand): void {
    out.line(out.bold(command.name));
    out.line(`  ${command.description}`);
    out.line();
    const argUsage = (command.arguments ?? [])
      .map((a) => (a.required ? `<${a.name}>` : `[${a.name}]`))
      .join(" ");
    out.line(out.bold("Usage:"));
    out.line(`  ${this.name} ${command.name}${argUsage ? ` ${argUsage}` : ""} [options]`);

    if (command.arguments && command.arguments.length > 0) {
      out.line();
      out.line(out.bold("Arguments:"));
      const pad = command.arguments.reduce((m, a) => Math.max(m, a.name.length), 0) + 2;
      for (const a of command.arguments) {
        out.line(`  ${a.name.padEnd(pad)}${a.description ?? ""}`);
      }
    }

    const opts: CommandOptionDef[] = [
      ...(command.options ?? []),
      { name: "help", alias: "h", type: "boolean", description: "Display help for this command" },
    ];
    out.line();
    out.line(out.bold("Options:"));
    const labels = opts.map((o) => {
      const short = o.alias ? `-${o.alias}, ` : "    ";
      const suffix = o.type && o.type !== "boolean" ? ` <${o.type === "number" ? "n" : "value"}>` : "";
      return `${short}--${o.name}${suffix}`;
    });
    const pad = labels.reduce((m, l) => Math.max(m, l.length), 0) + 2;
    for (let i = 0; i < opts.length; i++) {
      out.line(`  ${labels[i]!.padEnd(pad)}${opts[i]!.description ?? ""}`);
    }
  }
}

/** Alias of `ConsoleApplication` matching Laravel's `ConsoleKernel` terminology. */
export class ConsoleKernel extends ConsoleApplication {}
