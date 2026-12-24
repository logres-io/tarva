import { randomUUID } from "node:crypto";
import { Current } from "@tarvajs/core";
import { Schema, toSqlTimestamp, type Blueprint, type Database, type SqlRow } from "@tarvajs/database";
import { resolveBackoffMs, type BackoffStrategy } from "./queue.js";

export type WorkflowStatus =
  | "running"
  | "waiting_timer"
  | "waiting_signal"
  | "completed"
  | "failed";

export interface WorkflowState {
  readonly id: string;
  readonly name: string;
  readonly status: WorkflowStatus;
  readonly stepResults: Record<string, unknown>;
  readonly input?: unknown;
  readonly wakeAt?: number;
  readonly waitingTimerKey?: string;
  readonly waitingSignal?: string;
  readonly waitingSignalKey?: string;
  readonly pendingSignals?: Record<string, unknown[]>;
  readonly output?: unknown;
  readonly error?: string;
  readonly updatedAt: string;
  /** Goes up by one with each save. */
  readonly version?: number;
  /** The run that has the workflow now, and when others may assume that its server has stopped. */
  readonly runner?: string;
  readonly leaseUntil?: number;
}

export interface WorkflowStore {
  load(id: string): Promise<WorkflowState | undefined>;
  /**
   * Saves `state` if the stored version is the one just before `state.version`, or if nothing is
   * stored and that is `1`. Answers `false`, and changes nothing, if another server saved first.
   * The comparison and the write must be one atomic operation.
   */
  save(state: WorkflowState): Promise<boolean>;
  findDueTimers?(nowMs: number): Promise<readonly WorkflowState[]>;
  /** Workflows with a `runner` whose `leaseUntil` is at or before `nowMs`. */
  findAbandoned?(nowMs: number): Promise<readonly WorkflowState[]>;
  list?(): Promise<readonly WorkflowState[]>;
}

export class MemoryWorkflowStore implements WorkflowStore {
  private readonly states = new Map<string, WorkflowState>();

  async load(id: string): Promise<WorkflowState | undefined> {
    const s = this.states.get(id);
    return s ? structuredClone(s) : undefined;
  }

  async save(state: WorkflowState): Promise<boolean> {
    if ((this.states.get(state.id)?.version ?? 0) !== (state.version ?? 1) - 1) return false;
    this.states.set(state.id, structuredClone(state));
    return true;
  }

  async findAbandoned(nowMs: number): Promise<readonly WorkflowState[]> {
    return [...this.states.values()]
      .filter((s) => s.runner !== undefined && !isLeased(s, nowMs))
      .map((s) => structuredClone(s));
  }

  async findDueTimers(nowMs: number): Promise<readonly WorkflowState[]> {
    const due: WorkflowState[] = [];
    for (const s of this.states.values()) {
      if (s.status === "waiting_timer" && s.wakeAt !== undefined && s.wakeAt <= nowMs) {
        due.push(structuredClone(s));
      }
    }
    return due;
  }

  async list(): Promise<readonly WorkflowState[]> {
    return [...this.states.values()].map((s) => structuredClone(s));
  }
}

export class DatabaseWorkflowStore implements WorkflowStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_workflows",
  ) {}

  /**
   * Creates the table if it is missing, and adds the columns that an older one lacks. Stop servers
   * with an older Tarva before they share an upgraded table: they save without checking `version`.
   */
  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) {
      await this.addColumnIfMissing("version", (t) => t.bigInteger("version").default(1));
      await this.addColumnIfMissing("lease_until_ms", (t) => t.bigInteger("lease_until_ms").nullable());
      return;
    }
    await schema.create(this.tableName, (t) => {
      t.string("id", 64).primary();
      t.string("name", 191);
      t.string("status", 32).index();
      t.longText("state_json");
      t.timestamp("updated_at");
      t.bigInteger("version").default(1);
      t.bigInteger("lease_until_ms").nullable();
    });
  }

  private async addColumnIfMissing(column: string, define: (t: Blueprint) => void): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasColumn(this.tableName, column)) return;
    try {
      await schema.table(this.tableName, define);
    } catch (err) {
      // Another server that started at the same time may have added it.
      if (!(await schema.hasColumn(this.tableName, column))) throw err;
    }
  }

  private static read(row: SqlRow): WorkflowState {
    const state = JSON.parse(String(row["state_json"])) as WorkflowState;
    return { ...state, version: Number(row["version"]) };
  }

  async load(id: string): Promise<WorkflowState | undefined> {
    const row = await this.db.table(this.tableName).where("id", id).first();
    if (!row) return undefined;
    return DatabaseWorkflowStore.read(row);
  }

  async save(state: WorkflowState): Promise<boolean> {
    const version = state.version ?? 1;
    const values = {
      name: state.name,
      status: state.status,
      state_json: JSON.stringify(state),
      updated_at: toSqlTimestamp(state.updatedAt),
      version,
      lease_until_ms: state.leaseUntil ?? null,
    };
    if (version > 1) {
      const saved = await this.db
        .table(this.tableName)
        .where("id", state.id)
        .where("version", version - 1)
        .update(values);
      return saved === 1;
    }
    try {
      await this.db.table(this.tableName).insert({ id: state.id, ...values });
      return true;
    } catch (err) {
      if (await this.load(state.id)) return false;
      throw err;
    }
  }

  async findAbandoned(nowMs: number): Promise<readonly WorkflowState[]> {
    const rows = await this.db.table(this.tableName).where("lease_until_ms", "<=", nowMs).get();
    return rows.map((row) => DatabaseWorkflowStore.read(row));
  }

  async findDueTimers(nowMs: number): Promise<readonly WorkflowState[]> {
    const rows = await this.db.table(this.tableName).where("status", "waiting_timer").get();
    const due: WorkflowState[] = [];
    for (const row of rows) {
      const state = DatabaseWorkflowStore.read(row);
      if (state.wakeAt !== undefined && state.wakeAt <= nowMs) {
        due.push(state);
      }
    }
    return due;
  }

  async list(): Promise<readonly WorkflowState[]> {
    const rows = await this.db.table(this.tableName).get();
    return rows.map((row) => DatabaseWorkflowStore.read(row));
  }
}

export interface WorkflowStepOptions {
  /** Maximum number of attempts for this step (default: 1). */
  readonly tries?: number;
  /** Backoff delay between retries in ms (number, step array, or `(attempt) => ms`). */
  readonly backoffMs?: BackoffStrategy;
}

export interface WorkflowContext {
  readonly workflowId: string;
  /**
   * Runs a durable step once and memoizes its JSON result across replays/retries. A step whose
   * server stops before its result is saved runs again, so pass an idempotency key, such as
   * `workflowId` and the step name, to services that accept one.
   */
  step<T>(
    stepName: string,
    fn: () => T | Promise<T>,
    options?: WorkflowStepOptions,
  ): Promise<T>;
  /**
   * Durably pauses workflow execution for `durationMs` milliseconds.
   * Persists `status: "waiting_timer"` and `wakeAt`; resumes cleanly via `engine.resumeDueTimers()`.
   */
  sleep(durationMs: number, timerName?: string): Promise<void>;
  /**
   * Durably suspends workflow execution until a signal named `signalName` is delivered via
   * `engine.signal(workflowId, signalName, payload)`, returning the delivered payload.
   */
  awaitSignal<T = unknown>(signalName: string): Promise<T>;
}

const DEFAULT_LEASE_MS = 60_000;
const MAX_SAVE_ATTEMPTS = 100;

function isLeased(state: WorkflowState, nowMs: number): boolean {
  return state.runner !== undefined && state.leaseUntil !== undefined && state.leaseUntil > nowMs;
}

/** A copy to store. JSON has no `undefined`, and a step without a result must still count as done. */
function stored(value: unknown): unknown {
  return value === undefined ? null : structuredClone(value);
}

/** Ends a run whose workflow another server has taken over. */
class WorkflowLeaseLostError extends Error {
  constructor(workflowId: string) {
    super(`Workflow "${workflowId}" was taken over by another server.`);
    this.name = "WorkflowLeaseLostError";
  }
}

class WorkflowSuspendError extends Error {
  constructor(readonly state: WorkflowState) {
    super(`Workflow suspended (${state.status})`);
    this.name = "WorkflowSuspendError";
  }
}

function delayMs(ms: number): Promise<void> {
  if (ms <= 0) return Promise.resolve();
  return new Promise((resolve) => {
    const t = setTimeout(resolve, ms);
    t.unref?.();
  });
}

export type WorkflowDefinition<I = unknown, O = unknown> = (
  ctx: WorkflowContext,
  input: I,
) => Promise<O>;

type WorkflowResult<O = unknown> = {
  readonly id: string;
  readonly output: O;
  readonly state: WorkflowState;
};

/** What a run saves. Everything it leaves out is cleared. */
type RunStatus = Pick<WorkflowState, "status"> &
  Partial<
    Pick<
      WorkflowState,
      "output" | "error" | "wakeAt" | "waitingTimerKey" | "waitingSignal" | "waitingSignalKey"
    >
  >;

/**
 * Durable step-memoized workflow engine supporting per-step retries/backoff, durable timers
 * (`ctx.sleep` + `resumeDueTimers`), and durable signals (`ctx.awaitSignal` + `signal`).
 *
 * Any number of servers can share a store. The one that runs a workflow holds a lease on it, which
 * it renews, and every save fails if another server saved first. Leases compare the servers'
 * clocks, so keep those in sync.
 */
export class WorkflowEngine {
  private readonly definitions = new Map<string, WorkflowDefinition<unknown, unknown>>();
  private readonly leaseMs: number;

  constructor(
    private readonly store: WorkflowStore,
    options: { readonly leaseMs?: number } = {},
  ) {
    this.leaseMs = options.leaseMs ?? DEFAULT_LEASE_MS;
  }

  private nowMs(): number {
    return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
  }

  private nowIso(): string {
    return new Date(this.nowMs()).toISOString();
  }

  private newLease(runner: string = randomUUID()): { readonly runner: string; readonly leaseUntil: number } {
    return { runner, leaseUntil: this.nowMs() + this.leaseMs };
  }

  /** Registers a named workflow definition so timers and signals can resume persisted runs. */
  register<I, O>(name: string, definition: WorkflowDefinition<I, O>): this {
    this.definitions.set(name, definition as WorkflowDefinition<unknown, unknown>);
    return this;
  }

  /** Loads the persisted state of a workflow by ID. */
  getState(workflowId: string): Promise<WorkflowState | undefined> {
    return this.store.load(workflowId);
  }

  /**
   * Applies `change` to the latest state and saves it, starting over if another server saves in
   * between. Returns what was saved, or `undefined` if `change` did.
   */
  private async change(
    workflowId: string,
    change: (latest: WorkflowState | undefined) => WorkflowState | undefined,
  ): Promise<WorkflowState | undefined> {
    for (let attempt = 1; attempt <= MAX_SAVE_ATTEMPTS; attempt++) {
      const latest = await this.store.load(workflowId);
      const changed = change(latest);
      if (!changed) return undefined;
      const next: WorkflowState = {
        ...changed,
        version: latest ? (latest.version ?? 1) + 1 : 1,
        updatedAt: this.nowIso(),
      };
      if (await this.store.save(next)) return next;
      await delayMs(Math.random() * Math.min(attempt, 20));
    }
    throw new Error(`Workflow "${workflowId}" could not be saved: others keep changing it.`);
  }

  private async require(workflowId: string): Promise<WorkflowState> {
    const state = await this.store.load(workflowId);
    if (!state) throw new Error(`Workflow "${workflowId}" not found.`);
    return state;
  }

  /**
   * Runs a workflow until it completes, suspends or fails. With the id of an earlier run it replays
   * the completed steps, or returns the output if that run completed. If another server is running
   * it, returns its state as it is.
   */
  async run<I, O>(
    name: string,
    input: I,
    definition: WorkflowDefinition<I, O>,
    workflowId = `wf_${randomUUID()}`,
  ): Promise<WorkflowResult<O>> {
    this.register(name, definition);
    const claimed = await this.change(workflowId, (latest) => {
      if (latest && (latest.status === "completed" || isLeased(latest, this.nowMs()))) return undefined;
      return {
        ...(latest ?? { id: workflowId, stepResults: {}, updatedAt: "" }),
        name,
        status: latest?.status ?? "running",
        input: latest?.input !== undefined ? latest.input : structuredClone(input),
        ...this.newLease(),
      };
    });
    if (!claimed) {
      const state = await this.require(workflowId);
      return { id: workflowId, output: state.output as O, state };
    }
    return this.execute(claimed, definition);
  }

  /** Runs a workflow that this server holds the lease on. */
  private async execute<I, O>(
    claimed: WorkflowState,
    definition: WorkflowDefinition<I, O>,
  ): Promise<WorkflowResult<O>> {
    const workflowId = claimed.id;
    const runner = claimed.runner!;
    const stepResults: Record<string, unknown> = { ...claimed.stepResults };
    let lost = false;

    const requireLease = () => {
      if (lost) throw new WorkflowLeaseLostError(workflowId);
    };
    // Saves the steps of this run on top of the latest state, which has the signals that arrived since.
    const save = async (decide: (latest: WorkflowState) => RunStatus & Partial<WorkflowState>) => {
      requireLease();
      const saved = await this.change(workflowId, (latest) => {
        if (!latest || latest.runner !== runner) return undefined;
        const decided = decide(latest);
        return {
          id: latest.id,
          name: latest.name,
          input: latest.input,
          pendingSignals: latest.pendingSignals,
          updatedAt: latest.updatedAt,
          stepResults: structuredClone(stepResults),
          ...decided,
          ...(decided.status === "running" ? this.newLease(runner) : {}),
        };
      });
      if (!saved) {
        lost = true;
        throw new WorkflowLeaseLostError(workflowId);
      }
      return saved;
    };
    const saveProgress = () => save(() => ({ status: "running" }));

    let renewing = false;
    const renewal = setInterval(() => {
      if (renewing || lost) return;
      renewing = true;
      this.change(workflowId, (latest) =>
        latest?.runner === runner ? { ...latest, ...this.newLease(runner) } : undefined,
      )
        .then(
          (renewed) => {
            if (!renewed) lost = true;
          },
          // Tried again at the next tick, before the lease ends.
          () => undefined,
        )
        .finally(() => {
          renewing = false;
        });
    }, this.leaseMs / 3);
    renewal.unref?.();

    let sleepCounter = 0;
    let signalCounter = 0;
    const engineNowMs = () => this.nowMs();

    const ctx: WorkflowContext = {
      workflowId,

      async step<T>(
        stepName: string,
        fn: () => T | Promise<T>,
        options?: WorkflowStepOptions,
      ): Promise<T> {
        if (stepName in stepResults) {
          return structuredClone(stepResults[stepName]) as T;
        }
        requireLease();
        const maxTries = Math.max(1, options?.tries ?? 1);
        let lastErr: unknown;
        for (let attempt = 1; attempt <= maxTries; attempt++) {
          let val: T;
          try {
            val = await fn();
            stepResults[stepName] = stored(val);
          } catch (err) {
            lastErr = err;
            if (attempt < maxTries) {
              const wait = resolveBackoffMs(options?.backoffMs, attempt);
              if (wait > 0) await delayMs(wait);
            }
            continue;
          }
          // Not among the tries: the work is done, and must not run again if saving that fails.
          await saveProgress();
          return val;
        }
        throw lastErr;
      },

      async sleep(durationMs: number, timerName?: string): Promise<void> {
        const key = `__sleep:${timerName ?? sleepCounter++}`;
        if (key in stepResults) {
          return;
        }
        const now = engineNowMs();
        const startedAt = claimed.waitingTimerKey === key ? claimed.wakeAt : undefined;
        const wakeAt = startedAt ?? now + durationMs;
        if (durationMs <= 0 || now >= wakeAt) {
          stepResults[key] = true;
          await saveProgress();
          return;
        }
        throw new WorkflowSuspendError(
          await save(() => ({ status: "waiting_timer", wakeAt, waitingTimerKey: key })),
        );
      },

      async awaitSignal<T = unknown>(signalName: string): Promise<T> {
        const key = `__signal:${signalName}:${signalCounter++}`;
        if (key in stepResults) {
          return structuredClone(stepResults[key]) as T;
        }
        // One save either takes the oldest payload or starts to wait, so none can slip in between.
        const saved = await save((latest) => {
          const [payload, ...rest] = latest.pendingSignals?.[signalName] ?? [];
          if (!latest.pendingSignals?.[signalName]?.length) {
            return { status: "waiting_signal", waitingSignal: signalName, waitingSignalKey: key };
          }
          const { [signalName]: _taken, ...others } = latest.pendingSignals;
          return {
            status: "running",
            stepResults: { ...structuredClone(stepResults), [key]: payload },
            pendingSignals: rest.length > 0 ? { ...others, [signalName]: rest } : others,
          };
        });
        if (saved.status === "waiting_signal") throw new WorkflowSuspendError(saved);
        stepResults[key] = saved.stepResults[key];
        return structuredClone(stepResults[key]) as T;
      },
    };

    const current = async (): Promise<WorkflowResult<O>> => {
      const state = await this.require(workflowId);
      return { id: workflowId, output: state.output as O, state };
    };
    try {
      const output = await definition(ctx, claimed.input as I);
      const state = await save(() => ({ status: "completed", output }));
      return { id: workflowId, output, state };
    } catch (err) {
      if (err instanceof WorkflowSuspendError) {
        return { id: workflowId, output: undefined as unknown as O, state: err.state };
      }
      if (lost) return current();
      try {
        await save(() => ({ status: "failed", error: err instanceof Error ? err.message : String(err) }));
      } catch (saveError) {
        if (saveError instanceof WorkflowLeaseLostError) return current();
        throw saveError;
      }
      throw err;
    } finally {
      clearInterval(renewal);
    }
  }

  /**
   * Resumes all workflows whose durable `ctx.sleep()` timers are due at `now` (defaulting to the
   * injected Clock / `Date.now()`), and those whose server stopped while running them. Returns those
   * that this call resumed: servers can call it at the same time, and each workflow is resumed by
   * one of them. Workflows that are not registered here are left. If some fail, the others still run
   * before this throws.
   */
  async resumeDueTimers(now?: Date | number): Promise<readonly WorkflowResult[]> {
    const nowTimestamp =
      now === undefined ? this.nowMs() : now instanceof Date ? now.getTime() : now;
    if (!this.store.findDueTimers) {
      throw new Error("WorkflowStore does not implement findDueTimers().");
    }
    const resumed: WorkflowResult[] = [];
    const failures: unknown[] = [];
    const resume = async (
      found: WorkflowState,
      claim: (latest: WorkflowState) => WorkflowState | undefined,
    ) => {
      const def = this.definitions.get(found.name);
      if (!def) return;
      try {
        const claimed = await this.change(found.id, (latest) =>
          latest && !isLeased(latest, this.nowMs()) ? claim(latest) : undefined,
        );
        if (claimed) resumed.push(await this.execute(claimed, def));
      } catch (error) {
        failures.push(error); // the others are due too
      }
    };

    for (const wf of await this.store.findDueTimers(nowTimestamp)) {
      await resume(wf, (latest) => {
        if (latest.status !== "waiting_timer" || latest.wakeAt === undefined) return undefined;
        if (latest.wakeAt > nowTimestamp) return undefined;
        const { wakeAt: _wakeAt, waitingTimerKey, ...rest } = latest;
        return {
          ...rest,
          status: "running",
          stepResults: waitingTimerKey
            ? { ...latest.stepResults, [waitingTimerKey]: true }
            : latest.stepResults,
          ...this.newLease(),
        };
      });
    }
    for (const wf of (await this.store.findAbandoned?.(this.nowMs())) ?? []) {
      await resume(wf, (latest) =>
        latest.runner !== undefined ? { ...latest, ...this.newLease() } : undefined,
      );
    }
    if (failures.length === 1) throw failures[0];
    if (failures.length > 1) throw new AggregateError(failures, `${failures.length} workflows failed.`);
    return resumed;
  }

  /**
   * Delivers a named signal payload to a workflow. If the workflow is currently suspended in
   * `ctx.awaitSignal(signalName)`, it resumes immediately and returns the resulting state/output.
   * If the workflow has not reached `ctx.awaitSignal(signalName)` yet, the payload is buffered.
   */
  async signal<T = unknown>(
    workflowId: string,
    signalName: string,
    payload: T,
  ): Promise<WorkflowResult> {
    let definition: WorkflowDefinition | undefined;
    let delivered = false;
    const updated = await this.change(workflowId, (latest) => {
      if (!latest) throw new Error(`Workflow "${workflowId}" not found.`);
      if (latest.status === "completed") return undefined;
      delivered =
        latest.status === "waiting_signal" &&
        latest.waitingSignal === signalName &&
        !isLeased(latest, this.nowMs());
      if (!delivered) {
        // Kept for a later awaitSignal(), or for the server that is running it now.
        const pending = latest.pendingSignals ?? {};
        return {
          ...latest,
          pendingSignals: {
            ...pending,
            [signalName]: [...(pending[signalName] ?? []), stored(payload)],
          },
        };
      }
      definition = this.definitions.get(latest.name);
      const { waitingSignal: _signal, waitingSignalKey, ...rest } = latest;
      return {
        ...rest,
        status: "running",
        stepResults: waitingSignalKey
          ? { ...latest.stepResults, [waitingSignalKey]: stored(payload) }
          : latest.stepResults,
        // Claimed in the same write, so that the signal is acted on even if this server stops.
        ...(definition ? this.newLease() : {}),
      };
    });
    if (updated && delivered && definition) return this.execute(updated, definition);
    const state = updated ?? (await this.require(workflowId));
    return { id: workflowId, output: state.output, state };
  }
}
