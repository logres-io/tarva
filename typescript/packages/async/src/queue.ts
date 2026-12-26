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
} from "@tarvajs/core";
import {
  DB,
  fromSqlTimestamp,
  Schema,
  toSqlTimestamp,
  type Database,
  type SqlRow,
} from "@tarvajs/database";
import { TooManyAttemptsException } from "./cache.js";

export type BackoffStrategy = number | readonly number[] | ((attempt: number) => number);

/**
 * Fluent backoff strategy helpers returning millisecond delays for 1-indexed retry attempts.
 */
export const Backoff = {
  /** Constant delay in milliseconds for every retry attempt. */
  fixed(ms: number): (attempt: number) => number {
    const safe = Math.max(0, ms);
    return () => safe;
  },

  /** Step-wise delays in milliseconds (clamps to the last step for subsequent attempts). */
  steps(...ms: number[]): (attempt: number) => number {
    const list = ms.map((v) => Math.max(0, v));
    return (attempt: number) => {
      if (list.length === 0) return 0;
      const idx = Math.min(Math.max(0, attempt - 1), list.length - 1);
      return list[idx]!;
    };
  },

  /** Exponential backoff (`baseMs * 2^(attempt - 1)`), optionally capped at `maxMs`. */
  exponential(baseMs: number, maxMs?: number): (attempt: number) => number {
    const safeBase = Math.max(0, baseMs);
    return (attempt: number) => {
      const delay = safeBase * 2 ** Math.max(0, attempt - 1);
      return maxMs !== undefined ? Math.min(delay, Math.max(0, maxMs)) : delay;
    };
  },
} as const;

export function resolveBackoffMs(strategy: BackoffStrategy | undefined, attempt: number): number {
  if (strategy === undefined) return 0;
  if (typeof strategy === "number") return Math.max(0, strategy);
  if (typeof strategy === "function") return Math.max(0, strategy(attempt));
  if (strategy.length === 0) return 0;
  const idx = Math.min(Math.max(0, attempt - 1), strategy.length - 1);
  return Math.max(0, strategy[idx]!);
}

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
  readonly retryUntil?: number;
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
  /** The job as it was queued, so that a retry keeps its context, attempts and the rest of its chain. */
  readonly job?: QueuedJobEnvelope;
}

/**
 * The job to queue when `record` is retried. It leaves its batch, which has counted the failure.
 * @internal
 */
export function retryEnvelope(record: FailedJobRecord): QueuedJobEnvelope {
  const { batchId: _batch, ...job } = record.job ?? {
    context: { visible: {}, hidden: {} },
    maxAttempts: 3,
    backoffSeconds: 0,
  };
  return {
    ...job,
    id: randomUUID(),
    queue: record.queue,
    jobName: record.jobName,
    payload: record.payload,
    attempts: 0,
    availableAt: nowMs(),
  };
}

export interface JobHandler<P = unknown> {
  readonly name: string;
  readonly queue?: string;
  readonly maxAttempts?: number;
  readonly backoffSeconds?: number;
  readonly backoff?: BackoffStrategy;
  readonly retryUntil?: number | Date | ((dispatchedAtMs: number) => number | Date);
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
  /** Deletes one failed job; `false` if there is none with this id. */
  forgetFailed?(id: string): Promise<boolean>;
  flushFailed(): Promise<number>;
  size(queue?: string): Promise<number>;
}

const DEFAULT_RETRY_AFTER_MS = 90_000;

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

function failureOf(job: QueuedJobEnvelope, error: Error): FailedJobRecord {
  return {
    id: job.id,
    queue: job.queue,
    jobName: job.jobName,
    payload: job.payload,
    error: error.message,
    failedAt: new Date(nowMs()).toISOString(),
    job,
  };
}

function reportError(message: string, error: unknown): void {
  const text = error instanceof Error ? error.message : String(error);
  if (Current.hasApp()) Current.app().logger.error(message, { error: text });
  else console.error(`${message}: ${text}`);
}

function captureContext(): JobContextSnapshot {
  if (!Current.hasApp()) return { visible: {}, hidden: {} };
  return {
    visible: Context.all(),
    hidden: Context.allHidden(),
  };
}

function resolveRetryUntil(
  spec: number | Date | ((dispatchedAtMs: number) => number | Date) | undefined,
  dispatchedAtMs: number,
): number | undefined {
  if (spec === undefined) return undefined;
  const raw = typeof spec === "function" ? spec(dispatchedAtMs) : spec;
  return raw instanceof Date ? raw.getTime() : raw;
}

function isTooManyAttempts(err: unknown): err is TooManyAttemptsException {
  return (
    err instanceof TooManyAttemptsException ||
    (typeof err === "object" &&
      err !== null &&
      (err as { isTarvaTooManyAttempts?: unknown }).isTarvaTooManyAttempts === true)
  );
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
    await this.push(retryEnvelope(f!));
    return true;
  }

  async forgetFailed(id: string): Promise<boolean> {
    const idx = this.failed.findIndex((f) => f.id === id);
    if (idx >= 0) this.failed.splice(idx, 1);
    return idx >= 0;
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

/**
 * Synchronous queue driver that executes pushed jobs immediately in-process when bound to a
 * `QueueManager` (or custom executor callback). Ideal for local development and tests.
 */
export class SyncQueueDriver implements QueueDriver {
  private readonly failed: FailedJobRecord[] = [];
  private executor?: (envelope: QueuedJobEnvelope) => Promise<void>;

  constructor(executor?: (envelope: QueuedJobEnvelope) => Promise<void>) {
    this.executor = executor;
  }

  /** Attaches the job executor (automatically invoked by `QueueManager`). */
  setExecutor(executor: (envelope: QueuedJobEnvelope) => Promise<void>): void {
    this.executor = executor;
  }

  async push(envelope: QueuedJobEnvelope): Promise<void> {
    if (!this.executor) {
      throw new Error("SyncQueueDriver requires a QueueManager or executor callback.");
    }
    await this.executor(structuredClone(envelope));
  }

  async pop(): Promise<QueuedJobEnvelope | undefined> {
    return undefined;
  }

  async ack(): Promise<void> {}

  async release(): Promise<void> {}

  async fail(_job: QueuedJobEnvelope, record: FailedJobRecord): Promise<void> {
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
    await this.push(retryEnvelope(f!));
    return true;
  }

  async forgetFailed(id: string): Promise<boolean> {
    const idx = this.failed.findIndex((f) => f.id === id);
    if (idx >= 0) this.failed.splice(idx, 1);
    return idx >= 0;
  }

  async flushFailed(): Promise<number> {
    const n = this.failed.length;
    this.failed.length = 0;
    return n;
  }

  async size(): Promise<number> {
    return 0;
  }
}

/**
 * Null / discard queue driver that silently drops all pushed jobs without executing or storing them.
 */
export class DiscardQueueDriver implements QueueDriver {
  async push(): Promise<void> {}
  async pop(): Promise<QueuedJobEnvelope | undefined> {
    return undefined;
  }
  async ack(): Promise<void> {}
  async release(): Promise<void> {}
  async fail(): Promise<void> {}
  async recordFailure(): Promise<void> {}
  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    return [];
  }
  async retryFailed(): Promise<boolean> {
    return false;
  }
  async forgetFailed(): Promise<boolean> {
    return false;
  }
  async flushFailed(): Promise<number> {
    return 0;
  }
  async size(): Promise<number> {
    return 0;
  }
}

/** Marks a stored payload that holds the whole job; older rows hold the payload alone. */
const STORED_JOB = "__tarva_job";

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
        t.longText("envelope");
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
        t.longText("payload");
        t.longText("error");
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
      await this.recordFailure(record);
    });
  }

  async recordFailure(record: FailedJobRecord): Promise<void> {
    await this.db.table(this.failedTable).insert({
      id: record.id,
      queue: record.queue,
      job_name: record.jobName,
      payload: JSON.stringify(record.job ? { [STORED_JOB]: record.job } : record.payload),
      error: record.error,
      failed_at: toSqlTimestamp(record.failedAt),
    });
  }

  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    const rows = await this.db.table(this.failedTable).orderBy("failed_at", "desc").get();
    return rows.map((row) => this.failedRecord(row));
  }

  private failedRecord(row: SqlRow): FailedJobRecord {
    const stored = JSON.parse(String(row["payload"])) as unknown;
    const job =
      typeof stored === "object" && stored !== null && STORED_JOB in stored
        ? (stored[STORED_JOB] as QueuedJobEnvelope)
        : undefined;
    return {
      id: String(row["id"]),
      queue: String(row["queue"]),
      jobName: String(row["job_name"]),
      payload: job ? job.payload : stored,
      error: String(row["error"]),
      failedAt: fromSqlTimestamp(row["failed_at"]),
      ...(job ? { job } : {}),
    };
  }

  async retryFailed(id: string): Promise<boolean> {
    return this.db.transaction(async () => {
      const row = await this.db.table(this.failedTable).where("id", id).first();
      if (!row) return false;
      if (!(await this.forgetFailed(id))) return false; // another call is retrying it
      await this.push(retryEnvelope(this.failedRecord(row)));
      return true;
    });
  }

  async forgetFailed(id: string): Promise<boolean> {
    return (await this.db.table(this.failedTable).where("id", id).delete()) > 0;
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

// ---- Job Batches ----

export interface JobBatchData {
  readonly id: string;
  readonly name: string;
  readonly totalJobs: number;
  readonly pendingJobs: number;
  readonly failedJobs: number;
  readonly failedJobIds: readonly string[];
  readonly allowFailures: boolean;
  readonly createdAt: string;
  readonly cancelledAt?: string;
  readonly finishedAt?: string;
}

export class JobBatch implements JobBatchData {
  readonly id: string;
  readonly name: string;
  readonly totalJobs: number;
  readonly pendingJobs: number;
  readonly failedJobs: number;
  readonly failedJobIds: readonly string[];
  readonly allowFailures: boolean;
  readonly createdAt: string;
  readonly cancelledAt?: string;
  readonly finishedAt?: string;

  constructor(data: JobBatchData) {
    this.id = data.id;
    this.name = data.name;
    this.totalJobs = data.totalJobs;
    this.pendingJobs = data.pendingJobs;
    this.failedJobs = data.failedJobs;
    this.failedJobIds = [...data.failedJobIds];
    this.allowFailures = data.allowFailures;
    this.createdAt = data.createdAt;
    this.cancelledAt = data.cancelledAt;
    this.finishedAt = data.finishedAt;
  }

  /** Percentage of completed jobs (0..100). */
  progress(): number {
    if (this.totalJobs <= 0) return 100;
    const processed = Math.max(0, this.totalJobs - this.pendingJobs);
    return Math.round((processed / this.totalJobs) * 100);
  }

  finished(): boolean {
    return this.finishedAt !== undefined;
  }

  cancelled(): boolean {
    return this.cancelledAt !== undefined;
  }

  hasFailures(): boolean {
    return this.failedJobs > 0;
  }
}

export interface BatchRepository {
  store(batch: JobBatchData): Promise<void>;
  find(batchId: string): Promise<JobBatch | undefined>;
  decrementPending(batchId: string, nowIso: string): Promise<JobBatch | undefined>;
  recordFailure(batchId: string, jobId: string, nowIso: string): Promise<JobBatch | undefined>;
  cancel(batchId: string, nowIso: string): Promise<JobBatch | undefined>;
}

export class MemoryBatchRepository implements BatchRepository {
  private readonly batches = new Map<string, JobBatchData>();

  async store(batch: JobBatchData): Promise<void> {
    this.batches.set(batch.id, structuredClone(batch));
  }

  async find(batchId: string): Promise<JobBatch | undefined> {
    const b = this.batches.get(batchId);
    return b ? new JobBatch(structuredClone(b)) : undefined;
  }

  async decrementPending(batchId: string, nowIso: string): Promise<JobBatch | undefined> {
    const curr = this.batches.get(batchId);
    if (!curr) return undefined;
    const pendingJobs = Math.max(0, curr.pendingJobs - 1);
    const updated: JobBatchData = {
      ...curr,
      pendingJobs,
      finishedAt: pendingJobs === 0 ? (curr.finishedAt ?? nowIso) : curr.finishedAt,
    };
    this.batches.set(batchId, updated);
    return new JobBatch(structuredClone(updated));
  }

  async recordFailure(
    batchId: string,
    jobId: string,
    nowIso: string,
  ): Promise<JobBatch | undefined> {
    const curr = this.batches.get(batchId);
    if (!curr) return undefined;
    const pendingJobs = Math.max(0, curr.pendingJobs - 1);
    const failedJobIds = [...curr.failedJobIds, jobId];
    const cancelledAt = !curr.allowFailures ? (curr.cancelledAt ?? nowIso) : curr.cancelledAt;
    const finishedAt =
      pendingJobs === 0 || cancelledAt !== undefined ? (curr.finishedAt ?? nowIso) : curr.finishedAt;
    const updated: JobBatchData = {
      ...curr,
      pendingJobs,
      failedJobs: curr.failedJobs + 1,
      failedJobIds,
      cancelledAt,
      finishedAt,
    };
    this.batches.set(batchId, updated);
    return new JobBatch(structuredClone(updated));
  }

  async cancel(batchId: string, nowIso: string): Promise<JobBatch | undefined> {
    const curr = this.batches.get(batchId);
    if (!curr) return undefined;
    const updated: JobBatchData = {
      ...curr,
      cancelledAt: curr.cancelledAt ?? nowIso,
      finishedAt: curr.finishedAt ?? nowIso,
    };
    this.batches.set(batchId, updated);
    return new JobBatch(structuredClone(updated));
  }
}

export class DatabaseBatchRepository implements BatchRepository {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_job_batches",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 64).primary();
      t.string("name", 191);
      t.integer("total_jobs");
      t.integer("pending_jobs");
      t.integer("failed_jobs");
      t.longText("failed_job_ids");
      t.integer("allow_failures").default(0);
      t.timestamp("created_at");
      t.timestamp("cancelled_at").nullable();
      t.timestamp("finished_at").nullable();
    });
  }

  private mapRow(row: Record<string, unknown>): JobBatch {
    return new JobBatch({
      id: String(row["id"]),
      name: String(row["name"] ?? ""),
      totalJobs: Number(row["total_jobs"]),
      pendingJobs: Number(row["pending_jobs"]),
      failedJobs: Number(row["failed_jobs"]),
      failedJobIds: JSON.parse(String(row["failed_job_ids"] ?? "[]")) as string[],
      allowFailures: Boolean(Number(row["allow_failures"])),
      createdAt: fromSqlTimestamp(row["created_at"]),
      cancelledAt: row["cancelled_at"] ? fromSqlTimestamp(row["cancelled_at"]) : undefined,
      finishedAt: row["finished_at"] ? fromSqlTimestamp(row["finished_at"]) : undefined,
    });
  }

  async store(batch: JobBatchData): Promise<void> {
    await this.db.table(this.tableName).insert({
      id: batch.id,
      name: batch.name,
      total_jobs: batch.totalJobs,
      pending_jobs: batch.pendingJobs,
      failed_jobs: batch.failedJobs,
      failed_job_ids: JSON.stringify(batch.failedJobIds),
      allow_failures: batch.allowFailures ? 1 : 0,
      created_at: toSqlTimestamp(batch.createdAt),
      cancelled_at: toSqlTimestamp(batch.cancelledAt ?? null),
      finished_at: toSqlTimestamp(batch.finishedAt ?? null),
    });
  }

  async find(batchId: string): Promise<JobBatch | undefined> {
    const row = await this.db.table(this.tableName).where("id", batchId).first();
    return row ? this.mapRow(row) : undefined;
  }

  async decrementPending(batchId: string, nowIso: string): Promise<JobBatch | undefined> {
    return this.db.transactionWithAttempts(5, async () => {
      const row = await this.db.table(this.tableName).where("id", batchId).lockForUpdate().first();
      if (!row) return undefined;
      const curr = this.mapRow(row);
      const pendingJobs = Math.max(0, curr.pendingJobs - 1);
      const finishedAt = pendingJobs === 0 ? (curr.finishedAt ?? nowIso) : curr.finishedAt;
      await this.db.table(this.tableName).where("id", batchId).update({
        pending_jobs: pendingJobs,
        finished_at: toSqlTimestamp(finishedAt ?? null),
      });
      return new JobBatch({ ...curr, pendingJobs, finishedAt });
    });
  }

  async recordFailure(
    batchId: string,
    jobId: string,
    nowIso: string,
  ): Promise<JobBatch | undefined> {
    return this.db.transactionWithAttempts(5, async () => {
      const row = await this.db.table(this.tableName).where("id", batchId).lockForUpdate().first();
      if (!row) return undefined;
      const curr = this.mapRow(row);
      const pendingJobs = Math.max(0, curr.pendingJobs - 1);
      const failedJobs = curr.failedJobs + 1;
      const failedJobIds = [...curr.failedJobIds, jobId];
      const cancelledAt = !curr.allowFailures ? (curr.cancelledAt ?? nowIso) : curr.cancelledAt;
      const finishedAt =
        pendingJobs === 0 || cancelledAt !== undefined ? (curr.finishedAt ?? nowIso) : curr.finishedAt;
      await this.db.table(this.tableName).where("id", batchId).update({
        pending_jobs: pendingJobs,
        failed_jobs: failedJobs,
        failed_job_ids: JSON.stringify(failedJobIds),
        cancelled_at: toSqlTimestamp(cancelledAt ?? null),
        finished_at: toSqlTimestamp(finishedAt ?? null),
      });
      return new JobBatch({
        ...curr,
        pendingJobs,
        failedJobs,
        failedJobIds,
        cancelledAt,
        finishedAt,
      });
    });
  }

  async cancel(batchId: string, nowIso: string): Promise<JobBatch | undefined> {
    return this.db.transactionWithAttempts(5, async () => {
      const row = await this.db.table(this.tableName).where("id", batchId).lockForUpdate().first();
      if (!row) return undefined;
      const curr = this.mapRow(row);
      const cancelledAt = curr.cancelledAt ?? nowIso;
      const finishedAt = curr.finishedAt ?? nowIso;
      await this.db.table(this.tableName).where("id", batchId).update({
        cancelled_at: toSqlTimestamp(cancelledAt),
        finished_at: toSqlTimestamp(finishedAt),
      });
      return new JobBatch({ ...curr, cancelledAt, finishedAt });
    });
  }
}

export interface BatchJobSpec<P = unknown> {
  readonly handler: JobHandler<P>;
  readonly payload: P;
}

interface BatchCallbacks {
  readonly thenCbs: Array<(batch: JobBatch) => void | Promise<void>>;
  readonly failureCbs: Array<(batch: JobBatch, error: Error) => void | Promise<void>>;
  readonly finallyCbs: Array<(batch: JobBatch) => void | Promise<void>>;
  readonly progressCbs: Array<(batch: JobBatch) => void | Promise<void>>;
  finallyInvoked: boolean;
}

/**
 * Fluent builder for dispatching a tracked batch of jobs (`queueManager.batch(jobs)`).
 */
export class PendingBatch {
  private batchName = "";
  private queueName?: string;
  private allowFail = false;
  private readonly thenCbs: Array<(batch: JobBatch) => void | Promise<void>> = [];
  private readonly failureCbs: Array<(batch: JobBatch, error: Error) => void | Promise<void>> = [];
  private readonly finallyCbs: Array<(batch: JobBatch) => void | Promise<void>> = [];
  private readonly progressCbs: Array<(batch: JobBatch) => void | Promise<void>> = [];

  constructor(
    private readonly manager: QueueManager,
    private readonly jobs: readonly BatchJobSpec[],
  ) {}

  name(batchName: string): this {
    this.batchName = batchName;
    return this;
  }

  onQueue(queue: string): this {
    this.queueName = queue;
    return this;
  }

  allowFailures(allow = true): this {
    this.allowFail = allow;
    return this;
  }

  then(cb: (batch: JobBatch) => void | Promise<void>): this {
    this.thenCbs.push(cb);
    return this;
  }

  onFailure(cb: (batch: JobBatch, error: Error) => void | Promise<void>): this {
    this.failureCbs.push(cb);
    return this;
  }

  finallyDo(cb: (batch: JobBatch) => void | Promise<void>): this {
    this.finallyCbs.push(cb);
    return this;
  }

  /** Runs after each job that succeeds, before `then` and `finallyDo`. */
  progress(cb: (batch: JobBatch) => void | Promise<void>): this {
    this.progressCbs.push(cb);
    return this;
  }

  async dispatch(): Promise<JobBatch> {
    return this.manager._dispatchBatch({
      name: this.batchName,
      queue: this.queueName,
      allowFailures: this.allowFail,
      jobs: this.jobs,
      callbacks: {
        thenCbs: [...this.thenCbs],
        failureCbs: [...this.failureCbs],
        finallyCbs: [...this.finallyCbs],
        progressCbs: [...this.progressCbs],
        finallyInvoked: false,
      },
    });
  }
}

export class QueueManager {
  private readonly handlers = new Map<string, JobHandler<unknown>>();
  private readonly batchCallbacks = new Map<string, BatchCallbacks>();
  private batchRepo: BatchRepository;

  constructor(
    readonly driver: QueueDriver,
    private readonly retryAfterMs = DEFAULT_RETRY_AFTER_MS,
    batchRepository?: BatchRepository,
  ) {
    this.batchRepo = batchRepository ?? new MemoryBatchRepository();
    if (driver instanceof SyncQueueDriver) {
      driver.setExecutor((envelope) => this.executeSyncEnvelope(envelope));
    }
  }

  setBatchRepository(repo: BatchRepository): this {
    this.batchRepo = repo;
    return this;
  }

  register<P>(handler: JobHandler<P>): this {
    this.handlers.set(handler.name, handler as JobHandler<unknown>);
    return this;
  }

  async dispatch<P>(
    handler: JobHandler<P>,
    payload: P,
    opts?: {
      queue?: string;
      delaySeconds?: number;
      afterCommit?: boolean;
      retryUntil?: number | Date;
    },
  ): Promise<string> {
    if (!this.handlers.has(handler.name)) {
      this.register(handler);
    }
    const id = randomUUID();
    const now = nowMs();
    const retryUntil = resolveRetryUntil(opts?.retryUntil ?? handler.retryUntil, now);
    const defaultMaxAttempts =
      handler.maxAttempts ?? (retryUntil !== undefined ? Number.MAX_SAFE_INTEGER : 3);
    const envelope: QueuedJobEnvelope = {
      id,
      queue: opts?.queue ?? handler.queue ?? "default",
      jobName: handler.name,
      payload,
      context: captureContext(),
      attempts: 0,
      maxAttempts: defaultMaxAttempts,
      backoffSeconds: handler.backoffSeconds ?? 0,
      availableAt: now + (opts?.delaySeconds ?? 0) * 1000,
      retryUntil,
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

  /** Creates a fluent `PendingBatch` for dispatching and tracking a batch of jobs. */
  batch(jobs: readonly BatchJobSpec[]): PendingBatch {
    return new PendingBatch(this, jobs);
  }

  async findBatch(batchId: string): Promise<JobBatch | undefined> {
    return this.batchRepo.find(batchId);
  }

  async cancelBatch(batchId: string): Promise<JobBatch | undefined> {
    return this.batchRepo.cancel(batchId, new Date(nowMs()).toISOString());
  }

  /** @internal */
  async _dispatchBatch(config: {
    name: string;
    queue?: string;
    allowFailures: boolean;
    jobs: readonly BatchJobSpec[];
    callbacks: BatchCallbacks;
  }): Promise<JobBatch> {
    const batchId = randomUUID();
    const now = nowMs();
    const nowIso = new Date(now).toISOString();
    const batchData: JobBatchData = {
      id: batchId,
      name: config.name,
      totalJobs: config.jobs.length,
      pendingJobs: config.jobs.length,
      failedJobs: 0,
      failedJobIds: [],
      allowFailures: config.allowFailures,
      createdAt: nowIso,
      finishedAt: config.jobs.length === 0 ? nowIso : undefined,
    };
    await this.batchRepo.store(batchData);
    const { thenCbs, failureCbs, finallyCbs, progressCbs } = config.callbacks;
    const callbackCount =
      thenCbs.length + failureCbs.length + finallyCbs.length + progressCbs.length;
    if (config.jobs.length > 0 && callbackCount > 0) {
      this.batchCallbacks.set(batchId, config.callbacks);
    }

    if (config.jobs.length === 0) {
      const emptyBatch = new JobBatch(batchData);
      for (const cb of config.callbacks.thenCbs) await cb(emptyBatch);
      config.callbacks.finallyInvoked = true;
      for (const cb of config.callbacks.finallyCbs) await cb(emptyBatch);
      return emptyBatch;
    }

    for (const spec of config.jobs) {
      if (!this.handlers.has(spec.handler.name)) {
        this.register(spec.handler);
      }
      const retryUntil = resolveRetryUntil(spec.handler.retryUntil, now);
      const maxAttempts =
        spec.handler.maxAttempts ?? (retryUntil !== undefined ? Number.MAX_SAFE_INTEGER : 3);
      const envelope: QueuedJobEnvelope = {
        id: randomUUID(),
        queue: config.queue ?? spec.handler.queue ?? "default",
        jobName: spec.handler.name,
        payload: spec.payload,
        context: captureContext(),
        attempts: 0,
        maxAttempts,
        backoffSeconds: spec.handler.backoffSeconds ?? 0,
        availableAt: now,
        retryUntil,
        batchId,
      };
      try {
        await this.driver.push(envelope);
      } catch (err) {
        if (!(this.driver instanceof SyncQueueDriver)) {
          throw err;
        }
        // SyncQueueDriver already updated batch state in executeSyncEnvelope
      }
    }

    return (await this.batchRepo.find(batchId)) ?? new JobBatch(batchData);
  }

  /** Dispatches an ordered chain of jobs where each step enqueues the next upon success. */
  async dispatchChain(
    steps: readonly { readonly handler: JobHandler<unknown>; readonly payload: unknown }[],
    queue = "default",
  ): Promise<void> {
    if (steps.length === 0) return;
    for (const s of steps) this.register(s.handler);
    const [first, ...rest] = steps;
    const now = nowMs();
    const retryUntil = resolveRetryUntil(first!.handler.retryUntil, now);
    await this.driver.push({
      id: randomUUID(),
      queue: first!.handler.queue ?? queue,
      jobName: first!.handler.name,
      payload: first!.payload,
      context: captureContext(),
      attempts: 0,
      maxAttempts: first!.handler.maxAttempts ?? (retryUntil !== undefined ? Number.MAX_SAFE_INTEGER : 3),
      backoffSeconds: first!.handler.backoffSeconds ?? 0,
      availableAt: now,
      retryUntil,
      chain: rest.map((r) => ({ jobName: r.handler.name, payload: r.payload })),
    });
  }

  private async executeSyncEnvelope(envelope: QueuedJobEnvelope): Promise<void> {
    const job: QueuedJobEnvelope = { ...envelope, attempts: envelope.attempts + 1 };
    if (job.batchId) {
      const batch = await this.batchRepo.find(job.batchId);
      if (batch?.cancelled()) {
        return;
      }
    }

    const handler = this.handlers.get(job.jobName);
    if (!handler) {
      const error = new Error(`No handler registered for job "${job.jobName}"`);
      await this.driver.recordFailure(failureOf(job, error));
      await this.handleBatchFailure(job, error);
      throw error;
    }

    try {
      await this.invokeHandler(handler, job);
      await this.handleBatchSuccess(job);
      await this.advanceChain(job);
    } catch (err) {
      const error = err instanceof Error ? err : new Error(String(err));
      await this.driver.recordFailure(failureOf(job, error));
      await this.handleBatchFailure(job, error);
      throw err;
    }
  }

  private async invokeHandler(handler: JobHandler<unknown>, job: QueuedJobEnvelope): Promise<void> {
    const runBody = async () => {
      for (const [k, v] of Object.entries(job.context.visible)) Context.add(k, v);
      for (const [k, v] of Object.entries(job.context.hidden)) Context.addHidden(k, v);
      await handler.handle(job.payload);
    };

    if (Current.hasApp()) {
      await Current.app().call(runBody);
    } else {
      await handler.handle(job.payload);
    }
  }

  private async advanceChain(job: QueuedJobEnvelope): Promise<void> {
    if (!job.chain || job.chain.length === 0) return;
    const [nextStep, ...remaining] = job.chain;
    const nextHandler = this.handlers.get(nextStep!.jobName);
    const now = nowMs();
    const retryUntil = resolveRetryUntil(nextHandler?.retryUntil, now);
    await this.driver.push({
      id: randomUUID(),
      queue: nextHandler?.queue ?? job.queue,
      jobName: nextStep!.jobName,
      payload: nextStep!.payload,
      context: job.context,
      attempts: 0,
      maxAttempts: nextHandler?.maxAttempts ?? (retryUntil !== undefined ? Number.MAX_SAFE_INTEGER : 3),
      backoffSeconds: nextHandler?.backoffSeconds ?? 0,
      availableAt: now,
      retryUntil,
      chain: remaining.length > 0 ? remaining : undefined,
    });
  }

  private async handleBatchSuccess(job: QueuedJobEnvelope): Promise<void> {
    if (!job.batchId) return;
    const updated = await this.batchRepo.decrementPending(job.batchId, new Date(nowMs()).toISOString());
    if (!updated) return;
    for (const cb of this.batchCallbacks.get(job.batchId)?.progressCbs ?? []) {
      await this.runBatchCallback(() => cb(updated));
    }
    if (updated.finished()) await this.finishBatch(updated);
  }

  private async handleBatchFailure(job: QueuedJobEnvelope, error: Error): Promise<void> {
    if (!job.batchId) return;
    const updated = await this.batchRepo.recordFailure(
      job.batchId,
      job.id,
      new Date(nowMs()).toISOString(),
    );
    if (!updated) return;
    for (const cb of this.batchCallbacks.get(job.batchId)?.failureCbs ?? []) {
      await this.runBatchCallback(() => cb(updated, error));
    }
    if (updated.finished() || updated.cancelled()) await this.finishBatch(updated);
  }

  private async finishBatch(batch: JobBatch): Promise<void> {
    const cbs = this.batchCallbacks.get(batch.id);
    if (!cbs || cbs.finallyInvoked) return;
    cbs.finallyInvoked = true;
    if (!batch.cancelled() && !batch.hasFailures()) {
      for (const cb of cbs.thenCbs) await this.runBatchCallback(() => cb(batch));
    }
    for (const cb of cbs.finallyCbs) await this.runBatchCallback(() => cb(batch));
    // Jobs that were running when the batch was cancelled may still report a failure.
    if (batch.pendingJobs === 0) this.batchCallbacks.delete(batch.id);
  }

  /** The job itself is done, so an error in a callback must not count as its failure. */
  private async runBatchCallback(callback: () => void | Promise<void>): Promise<void> {
    try {
      await callback();
    } catch (error) {
      reportError("A batch callback failed", error);
    }
  }

  /**
   * Processes a single due job on `queue`, restoring `Context`, retrying with backoff on failure.
   * Another worker may take the job over when it is not done after `retryAfterMs`.
   */
  async workOnce(queue = "default", retryAfterMs = this.retryAfterMs): Promise<boolean> {
    const job = await this.driver.pop(queue, nowMs(), retryAfterMs);
    if (!job) return false;

    if (job.batchId) {
      const batch = await this.batchRepo.find(job.batchId);
      if (batch?.cancelled()) {
        await this.driver.ack(job);
        return true;
      }
    }

    const handler = this.handlers.get(job.jobName);
    if (!handler) {
      const error = new Error(`No handler registered for job "${job.jobName}"`);
      await this.driver.fail(job, failureOf(job, error));
      await this.handleBatchFailure(job, error);
      return true;
    }

    const outOfTime =
      job.attempts > job.maxAttempts ||
      (job.retryUntil !== undefined && job.attempts > 1 && nowMs() > job.retryUntil);
    if (outOfTime) {
      // Earlier attempts ended without a result, for example because the job stopped the worker.
      const error = new Error(
        `Job "${job.jobName}" has been attempted too many times (${job.attempts - 1}).`,
      );
      await this.driver.fail(job, failureOf(job, error));
      await this.handleBatchFailure(job, error);
      return true;
    }

    try {
      await this.invokeHandler(handler, job);
      // Before ack(): a worker that stops in between runs this job again, but never loses the rest.
      await this.advanceChain(job);
      await this.driver.ack(job);
    } catch (err) {
      const now = nowMs();
      const error = err instanceof Error ? err : new Error(String(err));

      if (isTooManyAttempts(err)) {
        const delayMs = err.retryAfterSeconds * 1000;
        const withinDeadline = job.retryUntil === undefined || now + delayMs <= job.retryUntil;
        if (withinDeadline && job.attempts < job.maxAttempts) {
          await this.driver.release(job, now + delayMs);
          return true;
        }
      } else {
        const withinDeadline = job.retryUntil === undefined || now < job.retryUntil;
        if (withinDeadline && job.attempts < job.maxAttempts) {
          const delayMs =
            handler.backoff !== undefined
              ? resolveBackoffMs(handler.backoff, job.attempts)
              : job.backoffSeconds * 1000;
          if (job.retryUntil === undefined || now + delayMs <= job.retryUntil) {
            await this.driver.release(job, now + delayMs);
            return true;
          }
        }
      }

      await this.driver.fail(job, failureOf(job, error));
      await this.handleBatchFailure(job, error);
      return true;
    }
    await this.handleBatchSuccess(job);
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
  /**
   * Error callback when polling itself throws (job failures are handled by retry/fail). Without it
   * the error is logged; either way the worker goes on.
   */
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
              if (this.onError) this.onError(err instanceof Error ? err : new Error(String(err)));
              else reportError("The queue worker could not process the queue", err);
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
