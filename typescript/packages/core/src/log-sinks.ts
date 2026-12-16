import { appendFileSync, mkdirSync, readdirSync, unlinkSync } from "node:fs";
import path from "node:path";
import type { Clock } from "./clock.js";
import { SystemClock } from "./clock.js";
import type { Config } from "./env.js";

export interface LogSink {
  write(line: string): void;
}

/** Appends log lines to a single file, creating parent directories on demand. */
export class FileLogSink implements LogSink {
  private dirEnsured = false;

  constructor(readonly filePath: string) {}

  write(line: string): void {
    if (!this.dirEnsured) {
      mkdirSync(path.dirname(path.resolve(this.filePath)), { recursive: true });
      this.dirEnsured = true;
    }
    appendFileSync(this.filePath, `${line}\n`, "utf8");
  }
}

export interface DailyFileLogSinkOptions {
  /** Number of daily log files to retain (default: `14`; `<= 0` disables pruning). */
  readonly days?: number;
  readonly clock?: Clock;
}

function formatUtcDate(date: Date): string {
  const y = date.getUTCFullYear();
  const m = String(date.getUTCMonth() + 1).padStart(2, "0");
  const d = String(date.getUTCDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function utcDayNumber(year: number, month: number, day: number): number {
  return Math.floor(Date.UTC(year, month - 1, day) / 86_400_000);
}

/**
 * Daily rotating file log sink (`tarva.log` -> `tarva-YYYY-MM-DD.log`) with automatic
 * retention pruning after `days` days.
 */
export class DailyFileLogSink implements LogSink {
  readonly basePath: string;
  readonly days: number;
  private readonly clock: Clock;
  private readonly dir: string;
  private readonly stem: string;
  private readonly ext: string;
  private lastDate?: string;

  constructor(
    basePath: string,
    daysOrOptions: number | DailyFileLogSinkOptions = 14,
    clock?: Clock,
  ) {
    this.basePath = basePath;
    if (typeof daysOrOptions === "number") {
      this.days = daysOrOptions;
      this.clock = clock ?? SystemClock;
    } else {
      this.days = daysOrOptions.days ?? 14;
      this.clock = daysOrOptions.clock ?? clock ?? SystemClock;
    }
    const resolved = path.resolve(basePath);
    this.dir = path.dirname(resolved);
    this.ext = path.extname(resolved);
    this.stem = path.basename(resolved, this.ext);
  }

  /** Returns the log file path for the given `date` (defaults to `clock.now()`). */
  pathForDate(date: Date = this.clock.now()): string {
    return path.join(this.dir, `${this.stem}-${formatUtcDate(date)}${this.ext}`);
  }

  write(line: string): void {
    const now = this.clock.now();
    const today = formatUtcDate(now);
    mkdirSync(this.dir, { recursive: true });
    appendFileSync(this.pathForDate(now), `${line}\n`, "utf8");
    if (this.lastDate !== today) {
      this.lastDate = today;
      this.prune(now);
    }
  }

  /** Deletes rotated daily files older than `this.days` days relative to `now`. */
  prune(now: Date = this.clock.now()): number {
    if (this.days <= 0) return 0;
    const todayNum = utcDayNumber(now.getUTCFullYear(), now.getUTCMonth() + 1, now.getUTCDate());
    const pattern = new RegExp(
      `^${escapeRegExp(this.stem)}-(\\d{4})-(\\d{2})-(\\d{2})${escapeRegExp(this.ext)}$`,
    );
    let deleted = 0;
    let entries: string[];
    try {
      entries = readdirSync(this.dir);
    } catch {
      return 0;
    }
    for (const name of entries) {
      const m = pattern.exec(name);
      if (!m) continue;
      const fileDayNum = utcDayNumber(
        Number.parseInt(m[1]!, 10),
        Number.parseInt(m[2]!, 10),
        Number.parseInt(m[3]!, 10),
      );
      if (todayNum - fileDayNum >= this.days) {
        try {
          unlinkSync(path.join(this.dir, name));
          deleted++;
        } catch {
          // Best-effort pruning
        }
      }
    }
    return deleted;
  }
}

/** Composes multiple `LogSink`s, forwarding each log line to every sink in order. */
export class StackLogSink implements LogSink {
  readonly sinks: readonly LogSink[];

  constructor(sinks: readonly LogSink[]) {
    this.sinks = [...sinks];
  }

  static of(...sinks: LogSink[]): StackLogSink {
    return new StackLogSink(sinks);
  }

  write(line: string): void {
    for (const sink of this.sinks) {
      sink.write(line);
    }
  }
}

export const NULL_LOG_SINK: LogSink = { write: () => {} };
export const STDOUT_LOG_SINK: LogSink = { write: (line) => process.stdout.write(`${line}\n`) };
export const STDERR_LOG_SINK: LogSink = { write: (line) => process.stderr.write(`${line}\n`) };

/**
 * Resolves a `LogSink` from `LOG_CHANNEL` (`stderr`, `stdout`, `null`, `single`/`file`, `daily`,
 * `stack`), `LOG_PATH`, `LOG_DAYS`, and `LOG_STACK`.
 */
export function createLogSinkFromConfig(
  config: Config,
  clock: Clock = SystemClock,
  channelOverride?: string,
  visited: Set<string> = new Set(),
): LogSink {
  const channel = (channelOverride ?? config.string("LOG_CHANNEL", "stderr")).trim().toLowerCase();
  if (channel === "null") return NULL_LOG_SINK;
  if (channel === "stdout") return STDOUT_LOG_SINK;
  if (channel === "stderr" || channel === "") return STDERR_LOG_SINK;
  if (channel === "single" || channel === "file") {
    return new FileLogSink(config.string("LOG_PATH", "storage/logs/tarva.log"));
  }
  if (channel === "daily") {
    return new DailyFileLogSink(config.string("LOG_PATH", "storage/logs/tarva.log"), {
      days: config.int("LOG_DAYS", 14),
      clock,
    });
  }
  if (channel === "stack") {
    if (visited.has("stack")) return STDERR_LOG_SINK;
    visited.add("stack");
    const rawStack = config.string("LOG_STACK", "stderr");
    const names = rawStack
      .split(",")
      .map((s) => s.trim().toLowerCase())
      .filter((s) => s.length > 0 && s !== "stack");
    if (names.length === 0) return STDERR_LOG_SINK;
    return new StackLogSink(
      names.map((name) => createLogSinkFromConfig(config, clock, name, visited)),
    );
  }
  return STDERR_LOG_SINK;
}
