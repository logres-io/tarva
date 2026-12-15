import { Current, shouldRunBackgroundWorkers } from "@tarva/core";
import type { CacheStore } from "./cache.js";

/** Standard 5-field UTC cron expression matcher (`min hour dom month dow`). */
export class CronExpression {
  private readonly fields: readonly [string, string, string, string, string];

  constructor(readonly expression: string) {
    const parts = expression.trim().split(/\s+/);
    if (parts.length !== 5) {
      throw new Error(`Invalid 5-field cron expression: "${expression}"`);
    }
    this.fields = parts as unknown as [string, string, string, string, string];
  }

  isDue(date: Date): boolean {
    const [minF, hourF, domF, monthF, dowF] = this.fields;
    return (
      matchesField(minF, date.getUTCMinutes(), 0, 59) &&
      matchesField(hourF, date.getUTCHours(), 0, 23) &&
      matchesField(domF, date.getUTCDate(), 1, 31) &&
      matchesField(monthF, date.getUTCMonth() + 1, 1, 12) &&
      matchesField(dowF, date.getUTCDay(), 0, 6)
    );
  }
}

function matchesField(field: string, value: number, min: number, max: number): boolean {
  for (const part of field.split(",")) {
    const [rangePart, stepPart] = part.split("/");
    const step = stepPart ? Number(stepPart) : 1;
    if (!Number.isInteger(step) || step <= 0) return false;

    let start = min;
    let end = max;
    if (rangePart !== "*" && rangePart !== undefined) {
      if (rangePart.includes("-")) {
        const [a, b] = rangePart.split("-").map(Number);
        if (a === undefined || b === undefined || !Number.isInteger(a) || !Number.isInteger(b)) return false;
        start = a;
        end = b;
      } else {
        const exact = Number(rangePart);
        if (!Number.isInteger(exact)) return false;
        if (!stepPart) {
          if (exact === value) return true;
          continue;
        }
        start = exact;
      }
    }
    if (value >= start && value <= end && (value - start) % step === 0) {
      return true;
    }
  }
  return false;
}

export class ScheduledTask {
  private cronExpr = "* * * * *";
  private preventOverlap = false;
  private overlapTtlSeconds = 300;

  constructor(
    readonly name: string,
    readonly run: () => void | Promise<void>,
  ) {}

  cron(expr: string): this {
    this.cronExpr = expr;
    return this;
  }
  everyMinute(): this {
    return this.cron("* * * * *");
  }
  everyFiveMinutes(): this {
    return this.cron("*/5 * * * *");
  }
  hourly(): this {
    return this.cron("0 * * * *");
  }
  dailyAt(hour: number, minute = 0): this {
    return this.cron(`${minute} ${hour} * * *`);
  }
  withoutOverlapping(ttlSeconds = 300): this {
    this.preventOverlap = true;
    this.overlapTtlSeconds = ttlSeconds;
    return this;
  }

  isDue(at: Date): boolean {
    return new CronExpression(this.cronExpr).isDue(at);
  }
  get preventsOverlap(): boolean {
    return this.preventOverlap;
  }
  get lockTtlSeconds(): number {
    return this.overlapTtlSeconds;
  }
}

export class Scheduler {
  private readonly tasks: ScheduledTask[] = [];

  constructor(private readonly cache?: CacheStore) {}

  task(name: string, fn: () => void | Promise<void>): ScheduledTask {
    const t = new ScheduledTask(name, fn);
    this.tasks.push(t);
    return t;
  }

  /** Evaluates due tasks at `at` (defaults to injected Clock), preventing overlap via CacheLock. */
  async runDue(at?: Date): Promise<readonly string[]> {
    const now = at ?? (Current.hasApp() ? Current.app().clock.now() : new Date());
    const executed: string[] = [];

    for (const t of this.tasks) {
      if (!t.isDue(now)) continue;
      if (t.preventsOverlap && this.cache) {
        const lock = await this.cache.acquireLock(`schedule:${t.name}`, t.lockTtlSeconds);
        if (!lock) continue;
        try {
          await t.run();
          executed.push(t.name);
        } finally {
          await lock.release();
        }
      } else {
        await t.run();
        executed.push(t.name);
      }
    }
    return executed;
  }

  /**
   * Starts a periodic scheduler loop (default: 60s tick). Automatically skips inside
   * HTTP worker processes (`TARVA_HTTP_WORKER_ID >= 1`) so scheduled tasks run once
   * rather than duplicating across all `N` HTTP workers.
   */
  start(options?: {
    intervalMs?: number;
    onError?: (error: Error) => void;
    force?: boolean;
  }): { readonly active: boolean; readonly skipped: boolean; close(): Promise<void> } {
    if (!shouldRunBackgroundWorkers() && !options?.force) {
      return {
        active: false,
        skipped: true,
        close: async () => {},
      };
    }

    const intervalMs = Math.max(50, options?.intervalMs ?? 60_000);
    let stopped = false;
    let inFlight: Promise<void> | undefined;

    const timer = setInterval(() => {
      if (stopped || inFlight) return;
      inFlight = this.runDue()
        .then(() => {})
        .catch((err) => {
          options?.onError?.(err instanceof Error ? err : new Error(String(err)));
        })
        .finally(() => {
          inFlight = undefined;
        });
    }, intervalMs);
    timer.unref?.();

    return {
      active: true,
      skipped: false,
      async close(): Promise<void> {
        if (stopped) return;
        stopped = true;
        clearInterval(timer);
        if (inFlight) await inFlight;
      },
    };
  }
}
