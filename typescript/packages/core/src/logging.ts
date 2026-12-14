import type { Clock } from "./clock.js";
import { SystemClock } from "./clock.js";
import type { Config } from "./env.js";
import { Context } from "./scope.js";

export type LogLevel = "debug" | "info" | "warn" | "error" | "off";

const LEVEL_RANK: Record<LogLevel, number> = {
  debug: 10,
  info: 20,
  warn: 30,
  error: 40,
  off: 100,
};

export interface LogSink {
  write(line: string): void;
}

export class Logger {
  private readonly minRank: number;
  private readonly format: "text" | "json";
  private readonly clock: Clock;
  private readonly sink: LogSink;

  constructor(
    level: LogLevel = "info",
    format: "text" | "json" = "text",
    clock: Clock = SystemClock,
    sink: LogSink = { write: (line) => process.stderr.write(line + "\n") },
  ) {
    this.minRank = LEVEL_RANK[level];
    this.format = format;
    this.clock = clock;
    this.sink = sink;
  }

  static fromConfig(config: Config, clock: Clock = SystemClock): Logger {
    const rawLevel = config.string("LOG_LEVEL", "info").toLowerCase();
    const level: LogLevel =
      rawLevel === "debug" || rawLevel === "info" || rawLevel === "warn" || rawLevel === "error" || rawLevel === "off"
        ? rawLevel
        : "info";
    const format = config.string("LOG_FORMAT", "text").toLowerCase() === "json" ? "json" : "text";
    const channel = config.string("LOG_CHANNEL", "stderr").toLowerCase();
    const sink: LogSink =
      channel === "null"
        ? { write: () => {} }
        : channel === "stdout"
          ? { write: (line) => process.stdout.write(line + "\n") }
          : { write: (line) => process.stderr.write(line + "\n") };
    return new Logger(level, format, clock, sink);
  }

  debug(message: string, fields?: Record<string, unknown>): void {
    this.emit("debug", message, fields);
  }

  info(message: string, fields?: Record<string, unknown>): void {
    this.emit("info", message, fields);
  }

  warn(message: string, fields?: Record<string, unknown>): void {
    this.emit("warn", message, fields);
  }

  error(message: string, fields?: Record<string, unknown>): void {
    this.emit("error", message, fields);
  }

  private emit(level: LogLevel, message: string, fields?: Record<string, unknown>): void {
    if (LEVEL_RANK[level] < this.minRank) return;
    const ts = this.clock.now().toISOString();
    const merged: Record<string, unknown> = { ...Context.all(), ...fields };
    if (this.format === "json") {
      this.sink.write(JSON.stringify({ timestamp: ts, level, message, ...merged }));
      return;
    }
    const parts: string[] = [`${ts} ${level.toUpperCase().padEnd(5)} ${message}`];
    for (const [k, v] of Object.entries(merged)) {
      if (v !== undefined) {
        parts.push(`${k}=${typeof v === "string" ? v : JSON.stringify(v)}`);
      }
    }
    this.sink.write(parts.join(" "));
  }
}
