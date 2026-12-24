import { Current, shouldRunBackgroundWorkers } from "@tarvajs/core";
import { MemoryCacheStore, type CacheStore } from "./cache.js";
import { QUEUE_KEY, type JobHandler, type QueueManager } from "./queue.js";
import { ProcessRunner } from "./storage-mail.js";

interface ZonedDateParts {
  readonly year: number;
  readonly month: number; // 1-12
  readonly day: number; // 1-31
  readonly hour: number; // 0-23
  readonly minute: number; // 0-59
  readonly dayOfWeek: number; // 0 (Sun) - 6 (Sat)
}

const WEEKDAY_MAP: Record<string, number> = {
  Sun: 0,
  Mon: 1,
  Tue: 2,
  Wed: 3,
  Thu: 4,
  Fri: 5,
  Sat: 6,
};

function getDateParts(date: Date, timezone?: string): ZonedDateParts {
  if (!timezone || timezone.toUpperCase() === "UTC" || timezone.toUpperCase() === "ETC/UTC") {
    return {
      year: date.getUTCFullYear(),
      month: date.getUTCMonth() + 1,
      day: date.getUTCDate(),
      hour: date.getUTCHours(),
      minute: date.getUTCMinutes(),
      dayOfWeek: date.getUTCDay(),
    };
  }
  const fmt = new Intl.DateTimeFormat("en-US", {
    timeZone: timezone,
    hour12: false,
    year: "numeric",
    month: "numeric",
    day: "numeric",
    weekday: "short",
    hour: "numeric",
    minute: "numeric",
  });
  let year = 0;
  let month = 0;
  let day = 0;
  let hour = 0;
  let minute = 0;
  let dayOfWeek = 0;
  for (const part of fmt.formatToParts(date)) {
    if (part.type === "year") year = Number.parseInt(part.value, 10);
    else if (part.type === "month") month = Number.parseInt(part.value, 10);
    else if (part.type === "day") day = Number.parseInt(part.value, 10);
    else if (part.type === "hour") {
      const h = Number.parseInt(part.value, 10);
      hour = h === 24 ? 0 : h;
    } else if (part.type === "minute") minute = Number.parseInt(part.value, 10);
    else if (part.type === "weekday") dayOfWeek = WEEKDAY_MAP[part.value] ?? 0;
  }
  return { year, month, day, hour, minute, dayOfWeek };
}

function parseHHMM(spec: string): number {
  const m = /^(\d{1,2}):(\d{2})$/.exec(spec.trim());
  if (!m) {
    throw new Error(`Invalid HH:MM time specification: "${spec}"`);
  }
  const h = Number.parseInt(m[1]!, 10);
  const min = Number.parseInt(m[2]!, 10);
  if (h < 0 || h > 23 || min < 0 || min > 59) {
    throw new Error(`Out-of-range HH:MM time specification: "${spec}"`);
  }
  return h * 60 + min;
}

function isMinutesBetween(currentMinutes: number, startMinutes: number, endMinutes: number): boolean {
  if (startMinutes <= endMinutes) {
    return currentMinutes >= startMinutes && currentMinutes <= endMinutes;
  }
  // Wraps across midnight (e.g. 22:00 .. 04:00)
  return currentMinutes >= startMinutes || currentMinutes <= endMinutes;
}

/** Standard 5-field cron expression matcher (`min hour dom month dow`) with optional IANA timezone. */
export class CronExpression {
  private readonly fields: readonly [string, string, string, string, string];

  constructor(readonly expression: string) {
    const parts = expression.trim().split(/\s+/);
    if (parts.length !== 5) {
      throw new Error(`Invalid 5-field cron expression: "${expression}"`);
    }
    this.fields = parts as unknown as [string, string, string, string, string];
  }

  isDue(date: Date, timezone?: string): boolean {
    const [minF, hourF, domF, monthF, dowF] = this.fields;
    const parts = getDateParts(date, timezone);
    const dowMatches =
      matchesField(dowF, parts.dayOfWeek, 0, 7) ||
      (parts.dayOfWeek === 0 && matchesField(dowF, 7, 0, 7));
    return (
      matchesField(minF, parts.minute, 0, 59) &&
      matchesField(hourF, parts.hour, 0, 23) &&
      matchesField(domF, parts.day, 1, 31) &&
      matchesField(monthF, parts.month, 1, 12) &&
      dowMatches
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
  private tz?: string;
  private preventOverlap = false;
  private overlapTtlSeconds = 300;
  private oneServer = false;
  private oneServerLockStore?: CacheStore;
  private oneServerTtlSeconds = 60;
  private allowedEnvs?: Set<string>;
  private readonly whenPredicates: Array<() => boolean | Promise<boolean>> = [];
  private readonly skipPredicates: Array<() => boolean | Promise<boolean>> = [];
  private readonly betweenWindows: Array<{ start: number; end: number }> = [];
  private readonly unlessBetweenWindows: Array<{ start: number; end: number }> = [];
  private readonly beforeHooks: Array<() => unknown> = [];
  private readonly afterHooks: Array<() => unknown> = [];
  private readonly successHooks: Array<() => unknown> = [];
  private readonly failureHooks: Array<(error: unknown) => void | Promise<void>> = [];

  constructor(
    readonly name: string,
    readonly run: () => unknown,
  ) {}

  private setField(index: number, value: string): this {
    const parts = this.cronExpr.trim().split(/\s+/);
    if (parts.length !== 5) {
      throw new Error(`Invalid cron expression: "${this.cronExpr}"`);
    }
    parts[index] = value;
    this.cronExpr = parts.join(" ");
    return this;
  }

  get expression(): string {
    return this.cronExpr;
  }

  cron(expr: string): this {
    // Validate immediately
    new CronExpression(expr);
    this.cronExpr = expr.trim();
    return this;
  }

  everyMinute(): this {
    return this.cron("* * * * *");
  }

  everyTwoMinutes(): this {
    return this.cron("*/2 * * * *");
  }

  everyThreeMinutes(): this {
    return this.cron("*/3 * * * *");
  }

  everyFourMinutes(): this {
    return this.cron("*/4 * * * *");
  }

  everyFiveMinutes(): this {
    return this.cron("*/5 * * * *");
  }

  everyTenMinutes(): this {
    return this.cron("*/10 * * * *");
  }

  everyFifteenMinutes(): this {
    return this.cron("*/15 * * * *");
  }

  everyThirtyMinutes(): this {
    return this.cron("*/30 * * * *");
  }

  hourly(): this {
    return this.cron("0 * * * *");
  }

  hourlyAt(minute: number): this {
    return this.cron(`${minute} * * * *`);
  }

  everyTwoHours(): this {
    return this.cron("0 */2 * * *");
  }

  everyThreeHours(): this {
    return this.cron("0 */3 * * *");
  }

  everyFourHours(): this {
    return this.cron("0 */4 * * *");
  }

  everySixHours(): this {
    return this.cron("0 */6 * * *");
  }

  daily(): this {
    return this.cron("0 0 * * *");
  }

  /** Runs at a time of day: `dailyAt(8, 30)` or `dailyAt("08:30")`. */
  dailyAt(hour: number | string, minute = 0): this {
    if (typeof hour === "string") {
      const time = parseHHMM(hour);
      return this.dailyAt(Math.floor(time / 60), time % 60);
    }
    return this.cron(`${minute} ${hour} * * *`);
  }

  /** Runs on the hour at both hours of the day. */
  twiceDaily(firstHour = 1, secondHour = 13): this {
    return this.cron(`0 ${firstHour},${secondHour} * * *`);
  }

  weekly(): this {
    return this.cron("0 0 * * 0");
  }

  weeklyOn(dayOfWeek: number, hour = 0, minute = 0): this {
    return this.cron(`${minute} ${hour} * * ${dayOfWeek}`);
  }

  monthly(dayOfMonth = 1, hour = 0, minute = 0): this {
    return this.cron(`${minute} ${hour} ${dayOfMonth} * *`);
  }

  monthlyOn(dayOfMonth: number, hour = 0, minute = 0): this {
    return this.monthly(dayOfMonth, hour, minute);
  }

  /** Runs at midnight on the first day of January, April, July and October. */
  quarterly(): this {
    return this.cron("0 0 1 1-12/3 *");
  }

  yearly(): this {
    return this.cron("0 0 1 1 *");
  }

  weekdays(): this {
    return this.setField(4, "1-5");
  }

  weekends(): this {
    return this.setField(4, "0,6");
  }

  sundays(): this {
    return this.setField(4, "0");
  }

  mondays(): this {
    return this.setField(4, "1");
  }

  tuesdays(): this {
    return this.setField(4, "2");
  }

  wednesdays(): this {
    return this.setField(4, "3");
  }

  thursdays(): this {
    return this.setField(4, "4");
  }

  fridays(): this {
    return this.setField(4, "5");
  }

  saturdays(): this {
    return this.setField(4, "6");
  }

  days(...daysOfWeek: number[]): this {
    return this.setField(4, daysOfWeek.join(","));
  }

  timezone(tz: string): this {
    // Validate timezone immediately via Intl
    new Intl.DateTimeFormat("en-US", { timeZone: tz });
    this.tz = tz;
    return this;
  }

  withoutOverlapping(ttlSeconds = 300): this {
    this.preventOverlap = true;
    this.overlapTtlSeconds = ttlSeconds;
    return this;
  }

  /** Ensures the task executes on only one server per scheduled minute slot using a distributed lock. */
  onOneServer(lockStore?: CacheStore, ttlSeconds = 60): this {
    this.oneServer = true;
    if (lockStore) this.oneServerLockStore = lockStore;
    this.oneServerTtlSeconds = ttlSeconds;
    return this;
  }

  environments(...envs: string[]): this {
    this.allowedEnvs = new Set(envs);
    return this;
  }

  when(predicate: () => boolean | Promise<boolean>): this {
    this.whenPredicates.push(predicate);
    return this;
  }

  skip(predicate: () => boolean | Promise<boolean>): this {
    this.skipPredicates.push(predicate);
    return this;
  }

  between(startHHMM: string, endHHMM: string): this {
    this.betweenWindows.push({ start: parseHHMM(startHHMM), end: parseHHMM(endHHMM) });
    return this;
  }

  unlessBetween(startHHMM: string, endHHMM: string): this {
    this.unlessBetweenWindows.push({ start: parseHHMM(startHHMM), end: parseHHMM(endHHMM) });
    return this;
  }

  before(hook: () => unknown): this {
    this.beforeHooks.push(hook);
    return this;
  }

  after(hook: () => unknown): this {
    this.afterHooks.push(hook);
    return this;
  }

  onSuccess(hook: () => unknown): this {
    this.successHooks.push(hook);
    return this;
  }

  onFailure(hook: (error: unknown) => void | Promise<void>): this {
    this.failureHooks.push(hook);
    return this;
  }

  isDue(at: Date): boolean {
    return new CronExpression(this.cronExpr).isDue(at, this.tz);
  }

  /** Evaluates cron due-ness plus environment, time-window, `when`, and `skip` filters. */
  async shouldRun(at: Date, currentEnv?: string): Promise<boolean> {
    if (!this.isDue(at)) return false;

    if (this.allowedEnvs && this.allowedEnvs.size > 0) {
      const env =
        currentEnv ??
        (Current.hasApp() ? Current.app().env : undefined) ??
        process.env["APP_ENV"] ??
        "production";
      if (!this.allowedEnvs.has(env)) return false;
    }

    if (this.betweenWindows.length > 0 || this.unlessBetweenWindows.length > 0) {
      const parts = getDateParts(at, this.tz);
      const mins = parts.hour * 60 + parts.minute;
      for (const w of this.betweenWindows) {
        if (!isMinutesBetween(mins, w.start, w.end)) return false;
      }
      for (const w of this.unlessBetweenWindows) {
        if (isMinutesBetween(mins, w.start, w.end)) return false;
      }
    }

    for (const pred of this.whenPredicates) {
      if (!(await pred())) return false;
    }
    for (const pred of this.skipPredicates) {
      if (await pred()) return false;
    }

    return true;
  }

  get preventsOverlap(): boolean {
    return this.preventOverlap;
  }

  get lockTtlSeconds(): number {
    return this.overlapTtlSeconds;
  }

  get isOneServer(): boolean {
    return this.oneServer;
  }

  get oneServerStore(): CacheStore | undefined {
    return this.oneServerLockStore;
  }

  get oneServerLockTtlSeconds(): number {
    return this.oneServerTtlSeconds;
  }

  get taskTimezone(): string | undefined {
    return this.tz;
  }

  /** @internal */
  async _executeWithHooks(): Promise<boolean> {
    for (const hook of this.beforeHooks) {
      await hook();
    }
    try {
      await this.run();
      for (const hook of this.successHooks) {
        await hook();
      }
      return true;
    } catch (err) {
      if (this.failureHooks.length > 0) {
        for (const hook of this.failureHooks) {
          await hook(err);
        }
        return false;
      }
      throw err;
    } finally {
      for (const hook of this.afterHooks) {
        await hook();
      }
    }
  }
}

function pause(ms: number, signal: AbortSignal, keepAlive: boolean): Promise<void> {
  return new Promise((resolve) => {
    const timer = setTimeout(done, ms);
    if (!keepAlive) timer.unref?.();
    function done() {
      clearTimeout(timer);
      signal.removeEventListener("abort", done);
      resolve();
    }
    signal.addEventListener("abort", done, { once: true });
  });
}

export interface SchedulerOptions {
  readonly queue?: QueueManager;
  readonly processRunner?: ProcessRunner;
  readonly environment?: string;
}

export class Scheduler {
  private readonly tasks: ScheduledTask[] = [];
  /** Keeps tasks from overlapping in this process when no shared cache was given. */
  private readonly ownLocks = new MemoryCacheStore();

  constructor(
    private readonly cache?: CacheStore,
    private readonly options: SchedulerOptions = {},
  ) {}

  task(name: string, fn: () => unknown): ScheduledTask {
    const t = new ScheduledTask(name, fn);
    this.tasks.push(t);
    return t;
  }

  /** Schedules a queued job dispatch. */
  job<P>(
    handler: JobHandler<P>,
    payload: P,
    opts?: { readonly name?: string; readonly queue?: string; readonly queueManager?: QueueManager },
  ): ScheduledTask {
    const taskName = opts?.name ?? `job:${handler.name}`;
    return this.task(taskName, async () => {
      const qm = opts?.queueManager ?? this.options.queue ?? (QUEUE_KEY.isBound() ? QUEUE_KEY.get() : undefined);
      if (!qm) {
        throw new Error(
          `Scheduled job "${taskName}" requires a QueueManager (pass via Scheduler options, job opts, or bind QUEUE_KEY).`,
        );
      }
      await qm.dispatch(handler, payload, { queue: opts?.queue });
    });
  }

  /** Schedules an external process command via `ProcessRunner`. */
  exec(
    command: string,
    args: readonly string[] = [],
    opts?: { readonly name?: string; readonly cwd?: string; readonly runner?: ProcessRunner },
  ): ScheduledTask {
    const taskName = opts?.name ?? `exec:${[command, ...args].join(" ")}`;
    return this.task(taskName, async () => {
      const baseRunner = opts?.runner ?? this.options.processRunner ?? new ProcessRunner();
      const runner = opts?.cwd ? baseRunner.dir(opts.cwd) : baseRunner;
      const res = await runner.run(command, args);
      if (res.exitCode !== 0) {
        throw new Error(
          `Scheduled command "${taskName}" exited with code ${res.exitCode}: ${res.stderr.trim()}`,
        );
      }
    });
  }

  /**
   * Runs the tasks that are due at `at` (defaults to the injected Clock) and returns the names of
   * those that succeeded. A task that fails without an `onFailure` hook does not stop the others:
   * this throws its error when all have run, or an `AggregateError` for several.
   */
  async runDue(at?: Date): Promise<readonly string[]> {
    const now = at ?? (Current.hasApp() ? Current.app().clock.now() : new Date());
    const executed: string[] = [];
    const minuteBucket = Math.floor(now.getTime() / 60_000);

    const failures: unknown[] = [];
    for (const t of this.tasks) {
      try {
        if (await this.runTask(t, now, minuteBucket)) executed.push(t.name);
      } catch (error) {
        failures.push(error);
      }
    }
    if (failures.length === 1) throw failures[0];
    if (failures.length > 1) {
      throw new AggregateError(failures, `${failures.length} scheduled tasks failed.`);
    }
    return executed;
  }

  private async runTask(t: ScheduledTask, now: Date, minuteBucket: number): Promise<boolean> {
    if (!(await t.shouldRun(now, this.options.environment))) return false;

    if (t.isOneServer) {
      const lockStore = t.oneServerStore ?? this.cache;
      if (!lockStore) {
        throw new Error(
          `Scheduled task "${t.name}" uses onOneServer() but no CacheStore lock store was provided.`,
        );
      }
      const serverLock = await lockStore.acquireLock(
        `schedule:one-server:${t.name}:${minuteBucket}`,
        t.oneServerLockTtlSeconds,
      );
      if (!serverLock) return false;
      // Intentionally kept locked for the minute slot TTL so other servers skip this tick
    }

    if (!t.preventsOverlap) return t._executeWithHooks();
    const lock = await (this.cache ?? this.ownLocks).acquireLock(`schedule:${t.name}`, t.lockTtlSeconds);
    if (!lock) return false;
    try {
      return await t._executeWithHooks();
    } finally {
      await lock.release();
    }
  }

  /**
   * Calls `tick` at the start of each minute until `signal` aborts, then waits for the calls that are
   * still running. A tick does not wait for the one before it, so a long task delays no other: use
   * `withoutOverlapping()` for tasks that must not run twice at once.
   */
  async everyMinute(
    tick: (minute: Date) => Promise<void>,
    signal: AbortSignal,
    /** Whether waiting for the next minute keeps the process running. */
    keepAlive = true,
  ): Promise<void> {
    const running = new Set<Promise<void>>();
    let next = (Math.floor(Date.now() / 60_000) + 1) * 60_000;
    while (!signal.aborted) {
      const wait = next - Date.now();
      if (wait > 0) {
        await pause(wait, signal, keepAlive);
        continue;
      }
      const run = tick(new Date(next)).finally(() => running.delete(run));
      running.add(run);
      // After a pause, as when a laptop sleeps, go on with the current minute.
      next = (Math.floor(Math.max(Date.now(), next) / 60_000) + 1) * 60_000;
    }
    await Promise.allSettled(running);
  }

  /**
   * Runs due tasks at the start of each minute, or every `intervalMs` when given. Automatically skips inside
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

    const onError = (error: unknown) => {
      const failure = error instanceof Error ? error : new Error(String(error));
      if (options?.onError) options.onError(failure);
      else console.error(`Scheduled task failed: ${failure.message}`);
    };
    if (options?.intervalMs === undefined) {
      const ac = new AbortController();
      const tick = (minute: Date) => this.runDue(minute).then(() => {}, onError);
      const done = this.everyMinute(tick, ac.signal, false);
      return {
        active: true,
        skipped: false,
        async close(): Promise<void> {
          ac.abort();
          await done;
        },
      };
    }

    const intervalMs = Math.max(50, options.intervalMs);
    let stopped = false;
    let inFlight: Promise<void> | undefined;

    const timer = setInterval(() => {
      if (stopped || inFlight) return;
      inFlight = this.runDue()
        .then(() => {}, onError)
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
