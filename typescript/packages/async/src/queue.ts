import { randomUUID } from "node:crypto";
import {
  Context,
  Current,
  ServiceKey,
  getHttpWorkerInfo,
  shouldRunBackgroundWorkers,
  startQueueWorker,
  type QueueWorkerHandle,
  type StartQueueWorkerOptions,
} from "@tarva/core";
import { DB, Schema, type Database } from "@tarva/database";

export interface JobContextSnapshot {
  readonly visible: Record<string, unknown>;
  readonly hidden: Record<string, unknown>;
}

export interface QueuedJobEnvelope {
  readonly id: string;
  readonly queue: string;
  readonly jobName: string;
  readonly payload: unknown;
  readonly context: JobContextSnapshot;
  readonly attempts: number;
  readonly maxAttempts: number;
  readonly backoffSeconds: number;
  readonly availableAt: number;
  readonly batchId?: string;
  readonly chain?: readonly { readonly jobName: string; readonly payload: unknown }[];
}

export interface FailedJobRecord {
  readonly id: string;
  readonly queue: string;
  readonly jobName: string;
  readonly payload: unknown;
  readonly error: string;
  readonly failedAt: string;
}

export interface JobHandler<P = unknown> {
  readonly name: string;
  readonly queue?: string;
  readonly maxAttempts?: number;
  readonly backoffSeconds?: number;
  readonly afterCommit?: boolean;
  handle(payload: P): void | Promise<void>;
}

export interface QueueDriver {
  push(envelope: QueuedJobEnvelope): Promise<void>;
  pop(queue: string, nowMs: number, retryAfterMs?: number): Promise<QueuedJobEnvelope | undefined>;
  ack(job: QueuedJobEnvelope): Promise<void>;
  release(job: QueuedJobEnvelope, availableAtMs: number): Promise<void>;
  fail(job: QueuedJobEnvelope, record: FailedJobRecord): Promise<void>;
  recordFailure(record: FailedJobRecord): Promise<void>;
  failedJobs(): Promise<readonly FailedJobRecord[]>;
  retryFailed(id: string): Promise<boolean>;
  flushFailed(): Promise<number>;
  size(queue?: string): Promise<number>;
}

const DEFAULT_RETRY_AFTER_MS = 90_000;

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

function captureContext(): JobContextSnapshot {
  if (!Current.hasApp()) return { visible: {}, hidden: {} };
  return {
    visible: Context.all(),
    hidden: Context.allHidden(),
  };
}

interface MemoryEntry {
  envelope: QueuedJobEnvelope;
  reservedAt?: number;
}

export class MemoryQueueDriver implements QueueDriver {
  private readonly pending: MemoryEntry[] = [];
  private readonly failed: FailedJobRecord[] = [];

  async push(envelope: QueuedJobEnvelope): Promise<void> {
    this.pending.push({ envelope: structuredClone(envelope) });
  }

  async pop(
    queue: string,
    now: number,
    retryAfterMs = DEFAULT_RETRY_AFTER_MS,
  ): Promise<QueuedJobEnvelope | undefined> {
    const staleBefore = now - retryAfterMs;
    const entry = this.pending.find(
      (e) =>
        e.envelope.queue === queue &&
        e.envelope.availableAt <= now &&
        (e.reservedAt === undefined || e.reservedAt <= staleBefore),
    );
    if (!entry) return undefined;
    entry.envelope = { ...entry.envelope, attempts: entry.envelope.attempts + 1 };
    entry.reservedAt = now;
    return structuredClone(entry.envelope);
  }

  async ack(job: QueuedJobEnvelope): Promise<void> {
    const idx = this.pending.findIndex(
      (e) =>
        e.envelope.id === job.id &&
        e.envelope.attempts === job.attempts &&
        e.reservedAt !== undefined,
    );
    if (idx >= 0) this.pending.splice(idx, 1);
  }

  async release(job: QueuedJobEnvelope, availableAtMs: number): Promise<void> {
    const entry = this.pending.find(
      (e) =>
        e.envelope.id === job.id &&
        e.envelope.attempts === job.attempts &&
        e.reservedAt !== undefined,
    );
    if (!entry) return;
    entry.reservedAt = undefined;
    entry.envelope = { ...entry.envelope, availableAt: availableAtMs };
  }

  async fail(job: QueuedJobEnvelope, record: FailedJobRecord): Promise<void> {
    const idx = this.pending.findIndex(
      (e) =>
        e.envelope.id === job.id &&
        e.envelope.attempts === job.attempts &&
        e.reservedAt !== undefined,
    );
    if (idx < 0) return;
    this.pending.splice(idx, 1);
    this.failed.push(record);
  }

  async recordFailure(record: FailedJobRecord): Promise<void> {
    this.failed.push(record);
  }

  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    return [...this.failed];
  }

  async retryFailed(id: string): Promise<boolean> {
    const idx = this.failed.findIndex((f) => f.id === id);
    if (idx < 0) return false;
    const [f] = this.failed.splice(idx, 1);
    await this.push({
      id: randomUUID(),
      queue: f!.queue,
      jobName: f!.jobName,
      payload: f!.payload,
      context: { visible: {}, hidden: {} },
      attempts: 0,
      maxAttempts: 3,
      backoffSeconds: 0,
      availableAt: nowMs(),
    });
    return true;
  }

  async flushFailed(): Promise<number> {
    const n = this.failed.length;
    this.failed.length = 0;
    return n;
  }

  async size(queue?: string): Promise<number> {
    return queue
      ? this.pending.filter((e) => e.envelope.queue === queue).length
      : this.pending.length;
  }
}

export class DatabaseQueueDriver implements QueueDriver {
  constructor(
    private readonly db: Database,
    private readonly jobsTable = "tarva_jobs",
    private readonly failedTable = "tarva_failed_jobs",
  ) {}

  async ensureTables(): Promise<void> {
    const schema = new Schema(this.db);
    if (!(await schema.hasTable(this.jobsTable))) {
      await schema.create(this.jobsTable, (t) => {
        t.string("id", 64).primary();
        t.string("queue", 64).index();
        t.text("envelope");
        t.integer("attempts").default(0);
        t.bigInteger("available_at").index();
        t.bigInteger("reserved_at").nullable();
      });
    }
    if (!(await schema.hasTable(this.failedTable))) {
      await schema.create(this.failedTable, (t) => {
        t.string("id", 64).primary();
        t.string("queue", 64);
        t.string("job_name", 191);
        t.text("payload");
        t.text("error");
        t.timestamp("failed_at");
      });
    }
  }

  async push(envelope: QueuedJobEnvelope): Promise<void> {
    await this.db.table(this.jobsTable).insert({
      id: envelope.id,
      queue: envelope.queue,
      envelope: JSON.stringify(envelope),
      attempts: envelope.attempts,
      available_at: envelope.availableAt,
      reserved_at: null,
    });
  }

  async pop(
    queue: string,
    now: number,
    retryAfterMs = DEFAULT_RETRY_AFTER_MS,
  ): Promise<QueuedJobEnvelope | undefined> {
    const staleBefore = now - retryAfterMs;
    return this.db.transaction(async () => {
      const row = await this.db
        .table(this.jobsTable)
        .where("queue", queue)
        .where("available_at", "<=", now)
        .whereRaw("reserved_at IS NULL OR reserved_at <= ?", [staleBefore])
        .orderBy("available_at", "asc")
        .lockForUpdateSkipLocked()
        .first();
      if (!row) return undefined;
      const parsed = JSON.parse(String(row["envelope"])) as QueuedJobEnvelope;
      const nextAttempts = Number(row["attempts"] ?? parsed.attempts ?? 0) + 1;
      const claimed: QueuedJobEnvelope = { ...parsed, attempts: nextAttempts };
      await this.db
        .table(this.jobsTable)
        .where("id", String(row["id"]))
        .update({
          reserved_at: now,
          attempts: nextAttempts,
          envelope: JSON.stringify(claimed),
        });
      return claimed;
    });
  }

  async ack(job: QueuedJobEnvelope): Promise<void> {
    await this.db
      .table(this.jobsTable)
      .where("id", job.id)
      .where("attempts", job.attempts)
      .whereNotNull("reserved_at")
      .delete();
  }

  async release(job: QueuedJobEnvelope, availableAtMs: number): Promise<void> {
    const updated: QueuedJobEnvelope = { ...job, availableAt: availableAtMs };
    await this.db
      .table(this.jobsTable)
      .where("id", job.id)
      .where("attempts", job.attempts)
      .whereNotNull("reserved_at")
      .update({
        reserved_at: null,
        available_at: availableAtMs,
        envelope: JSON.stringify(updated),
      });
  }

  async fail(job: QueuedJobEnvelope, record: FailedJobRecord): Promise<void> {
    await this.db.transaction(async () => {
      const deleted = await this.db
        .table(this.jobsTable)
        .where("id", job.id)
        .where("attempts", job.attempts)
        .whereNotNull("reserved_at")
        .delete();
      if (deleted === 0) return;
      await this.db.table(this.failedTable).insert({
        id: record.id,
        queue: record.queue,
        job_name: record.jobName,
        payload: JSON.stringify(record.payload),
        error: record.error,
        failed_at: record.failedAt,
      });
    });
  }

  async recordFailure(record: FailedJobRecord): Promise<void> {
    await this.db.table(this.failedTable).insert({
      id: record.id,
      queue: record.queue,
      job_name: record.jobName,
      payload: JSON.stringify(record.payload),
      error: record.error,
      failed_at: record.failedAt,
    });
  }

  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    const rows = await this.db.table(this.failedTable).orderBy("failed_at", "desc").get();
    return rows.map((r) => ({
      id: String(r["id"]),
      queue: String(r["queue"]),
      jobName: String(r["job_name"]),
      payload: JSON.parse(String(r["payload"])),
      error: String(r["error"]),
      failedAt: String(r["failed_at"]),
    }));
  }

  async retryFailed(id: string): Promise<boolean> {
    return this.db.transaction(async () => {
      const row = await this.db.table(this.failedTable).where("id", id).first();
      if (!row) return false;
      const deleted = await this.db.table(this.failedTable).where("id", id).delete();
      if (deleted === 0) return false;
      await this.push({
        id: randomUUID(),
        queue: String(row["queue"]),
        jobName: String(row["job_name"]),
        payload: JSON.parse(String(row["payload"])),
        context: { visible: {}, hidden: {} },
        attempts: 0,
        maxAttempts: 3,
        backoffSeconds: 0,
        availableAt: nowMs(),
      });
      return true;
    });
  }

  async flushFailed(): Promise<number> {
    return this.db.table(this.failedTable).delete();
  }

  async size(queue?: string): Promise<number> {
    const q = this.db.table(this.jobsTable);
    if (queue) q.where("queue", queue);
    return q.count();
  }
}

export class QueueManager {
  private readonly handlers = new Map<string, JobHandler<unknown>>();

  constructor(
    readonly driver: QueueDriver,
    private readonly retryAfterMs = DEFAULT_RETRY_AFTER_MS,
  ) {}

  register<P>(handler: JobHandler<P>): this {
    this.handlers.set(handler.name, handler as JobHandler<unknown>);
    return this;
  }

  async dispatch<P>(
    handler: JobHandler<P>,
    payload: P,
    opts?: { queue?: string; delaySeconds?: number; afterCommit?: boolean },
  ): Promise<string> {
    if (!this.handlers.has(handler.name)) {
      this.register(handler);
    }
    const id = randomUUID();
    const envelope: QueuedJobEnvelope = {
      id,
      queue: opts?.queue ?? handler.queue ?? "default",
      jobName: handler.name,
      payload,
      context: captureContext(),
      attempts: 0,
      maxAttempts: handler.maxAttempts ?? 3,
      backoffSeconds: handler.backoffSeconds ?? 0,
      availableAt: nowMs() + (opts?.delaySeconds ?? 0) * 1000,
    };

    const shouldDefer = opts?.afterCommit ?? handler.afterCommit ?? false;
    if (shouldDefer && Current.hasApp()) {
      try {
        await DB.afterCommit(() => this.driver.push(envelope));
        return id;
      } catch {
        // No DB bound in scope; push immediately
      }
    }
    await this.driver.push(envelope);
    return id;
  }

  /** Dispatches an ordered chain of jobs where each step enqueues the next upon success. */
  async dispatchChain(
    steps: readonly { readonly handler: JobHandler<unknown>; readonly payload: unknown }[],
    queue = "default",
  ): Promise<void> {
    if (steps.length === 0) return;
    for (const s of steps) this.register(s.handler);
    const [first, ...rest] = steps;
    await this.driver.push({
      id: randomUUID(),
      queue: first!.handler.queue ?? queue,
      jobName: first!.handler.name,
      payload: first!.payload,
      context: captureContext(),
      attempts: 0,
      maxAttempts: first!.handler.maxAttempts ?? 3,
      backoffSeconds: first!.handler.backoffSeconds ?? 0,
      availableAt: nowMs(),
      chain: rest.map((r) => ({ jobName: r.handler.name, payload: r.payload })),
    });
  }

  /** Processes a single due job on `queue`, restoring `Context`, retrying with backoff on failure. */
  async workOnce(queue = "default"): Promise<boolean> {
    const job = await this.driver.pop(queue, nowMs(), this.retryAfterMs);
    if (!job) return false;
    const handler = this.handlers.get(job.jobName);
    if (!handler) {
      await this.driver.fail(job, {
        id: job.id,
        queue: job.queue,
        jobName: job.jobName,
        payload: job.payload,
        error: `No handler registered for job "${job.jobName}"`,
        failedAt: new Date(nowMs()).toISOString(),
      });
      return true;
    }

    const runBody = async () => {
      for (const [k, v] of Object.entries(job.context.visible)) Context.add(k, v);
      for (const [k, v] of Object.entries(job.context.hidden)) Context.addHidden(k, v);
      await handler.handle(job.payload);
    };

    try {
      if (Current.hasApp()) {
        await Current.app().call(runBody);
      } else {
        await handler.handle(job.payload);
      }

      await this.driver.ack(job);

      // Advance chain on success
      if (job.chain && job.chain.length > 0) {
        const [nextStep, ...remaining] = job.chain;
        const nextHandler = this.handlers.get(nextStep!.jobName);
        await this.driver.push({
          id: randomUUID(),
          queue: nextHandler?.queue ?? job.queue,
          jobName: nextStep!.jobName,
          payload: nextStep!.payload,
          context: job.context,
          attempts: 0,
          maxAttempts: nextHandler?.maxAttempts ?? 3,
          backoffSeconds: nextHandler?.backoffSeconds ?? 0,
          availableAt: nowMs(),
          chain: remaining.length > 0 ? remaining : undefined,
        });
      }
    } catch (err) {
      if (job.attempts < job.maxAttempts) {
        await this.driver.release(job, nowMs() + job.backoffSeconds * 1000);
      } else {
        await this.driver.fail(job, {
          id: job.id,
          queue: job.queue,
          jobName: job.jobName,
          payload: job.payload,
          error: err instanceof Error ? err.message : String(err),
          failedAt: new Date(nowMs()).toISOString(),
        });
      }
    }
    return true;
  }

  async drain(queue = "default"): Promise<number> {
    let count = 0;
    while (await this.workOnce(queue)) count++;
    return count;
  }

  /** Creates a polling `QueueWorker` bound to this `QueueManager`. */
  worker(options?: QueueWorkerOptions): QueueWorker {
    return new QueueWorker(this, options);
  }
}

export const QUEUE_KEY = ServiceKey.create<QueueManager>("tarva.queue");

export interface QueueWorkerOptions {
  /** Queue names polled in priority order (default: `["default"]`). */
  readonly queues?: readonly string[];
  /** Sleep interval between empty polls in milliseconds (default: 100). */
  readonly pollIntervalMs?: number;
  /** Optional maximum number of jobs to process before stopping. */
  readonly maxJobs?: number;
  /** Stop automatically once all queues are empty (default: false). */
  readonly stopWhenEmpty?: boolean;
  /** Error callback when polling itself throws (job failures are handled by retry/fail). */
  readonly onError?: (error: Error) => void;
  /** Bypass multi-worker HTTP skip guard (default: false). */
  readonly force?: boolean;
}

function sleepAbortable(ms: number, signal: AbortSignal): Promise<void> {
  if (signal.aborted) return Promise.resolve();
  return new Promise((resolve) => {
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    timer.unref?.();
    signal.addEventListener("abort", onAbort, { once: true });
  });
}

/**
 * Continuous queue consumer with graceful shutdown and automatic multi-worker HTTP
 * coordination (skips inside HTTP workers so jobs run once). For full event-loop isolation
 * under heavy job bursts, use `QueueWorker.isolated(...)` or `app.queue({ isolate: "thread" })`.
 */
export class QueueWorker {
  private readonly queues: readonly string[];
  private readonly pollIntervalMs: number;
  private readonly maxJobs: number | undefined;
  private readonly stopWhenEmpty: boolean;
  private readonly onError: ((error: Error) => void) | undefined;
  private readonly force: boolean;

  private ac: AbortController | undefined;
  private loopPromise: Promise<void> | undefined;
  private processedCount = 0;

  constructor(
    private readonly queue: QueueManager,
    options: QueueWorkerOptions = {},
  ) {
    this.queues = options.queues && options.queues.length > 0 ? [...options.queues] : ["default"];
    this.pollIntervalMs = Math.max(5, options.pollIntervalMs ?? 100);
    this.maxJobs = options.maxJobs;
    this.stopWhenEmpty = options.stopWhenEmpty ?? false;
    this.onError = options.onError;
    this.force = options.force ?? false;
  }

  get running(): boolean {
    return this.loopPromise !== undefined && !(this.ac?.signal.aborted ?? true);
  }

  get processed(): number {
    return this.processedCount;
  }

  /** Launches a dedicated isolated queue worker (`node:worker_threads` thread by default). */
  static isolated(options: StartQueueWorkerOptions): Promise<QueueWorkerHandle> {
    return startQueueWorker({
      isolate: "thread",
      ...options,
    });
  }

  /** Starts polling queues; returns a handle whose `close()` drains the in-flight job cleanly. */
  async start(externalSignal?: AbortSignal): Promise<QueueWorkerHandle> {
    const info = getHttpWorkerInfo();
    if (!shouldRunBackgroundWorkers() && !this.force) {
      return {
        active: false,
        skipped: true,
        mode: "inline",
        role: info.role,
        postMessage() {},
        close: async () => {},
      };
    }

    if (this.loopPromise) {
      return {
        active: true,
        skipped: false,
        mode: "inline",
        role: info.role,
        postMessage() {},
        close: () => this.stop(),
      };
    }

    const ac = new AbortController();
    this.ac = ac;

    const onExternalAbort = () => ac.abort();
    if (externalSignal) {
      if (externalSignal.aborted) ac.abort();
      else externalSignal.addEventListener("abort", onExternalAbort, { once: true });
    }

    this.loopPromise = (async () => {
      try {
        while (!ac.signal.aborted) {
          let worked = false;
          for (const q of this.queues) {
            if (ac.signal.aborted) break;
            try {
              if (await this.queue.workOnce(q)) {
                this.processedCount++;
                worked = true;
                break;
              }
            } catch (err) {
              this.onError?.(err instanceof Error ? err : new Error(String(err)));
            }
          }

          if (this.maxJobs !== undefined && this.processedCount >= this.maxJobs) {
            break;
          }
          if (!worked) {
            if (this.stopWhenEmpty) break;
            await sleepAbortable(this.pollIntervalMs, ac.signal);
          }
        }
      } finally {
        externalSignal?.removeEventListener("abort", onExternalAbort);
      }
    })();

    return {
      active: true,
      skipped: false,
      mode: "inline",
      role: info.role,
      postMessage() {},
      close: () => this.stop(),
    };
  }

  /** Gracefully stops polling and waits for any currently executing job to finish. */
  async stop(): Promise<void> {
    this.ac?.abort();
    const p = this.loopPromise;
    if (p) {
      await p;
      this.loopPromise = undefined;
    }
  }
}

/** Zero-execution test double recording dispatched jobs for assertions. */
export class QueueFake {
  readonly dispatched: Array<{ readonly jobName: string; readonly payload: unknown; readonly queue: string }> = [];

  dispatch<P>(handler: JobHandler<P>, payload: P, queue?: string): void {
    this.dispatched.push({
      jobName: handler.name,
      payload,
      queue: queue ?? handler.queue ?? "default",
    });
  }

  assertPushed(jobName: string, predicate?: (payload: unknown) => boolean): void {
    const matches = this.dispatched.filter(
      (d) => d.jobName === jobName && (predicate ? predicate(d.payload) : true),
    );
    if (matches.length === 0) {
      throw new Error(`Expected job "${jobName}" to be pushed, but it was not.`);
    }
  }

  assertNothingPushed(): void {
    if (this.dispatched.length > 0) {
      throw new Error(`Expected no jobs pushed, found ${this.dispatched.length}.`);
    }
  }
}
