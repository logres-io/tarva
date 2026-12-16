import { randomUUID } from "node:crypto";
import { Current } from "@tarva/core";
import { Schema, type Database } from "@tarva/database";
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
}

export interface WorkflowStore {
  load(id: string): Promise<WorkflowState | undefined>;
  save(state: WorkflowState): Promise<void>;
  findDueTimers?(nowMs: number): Promise<readonly WorkflowState[]>;
  list?(): Promise<readonly WorkflowState[]>;
}

export class MemoryWorkflowStore implements WorkflowStore {
  private readonly states = new Map<string, WorkflowState>();

  async load(id: string): Promise<WorkflowState | undefined> {
    const s = this.states.get(id);
    return s ? structuredClone(s) : undefined;
  }

  async save(state: WorkflowState): Promise<void> {
    this.states.set(state.id, structuredClone(state));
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

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 64).primary();
      t.string("name", 191);
      t.string("status", 32).index();
      t.text("state_json");
      t.timestamp("updated_at");
    });
  }

  async load(id: string): Promise<WorkflowState | undefined> {
    const row = await this.db.table(this.tableName).where("id", id).first();
    if (!row) return undefined;
    return JSON.parse(String(row["state_json"])) as WorkflowState;
  }

  async save(state: WorkflowState): Promise<void> {
    await this.db.table(this.tableName).upsert(
      {
        id: state.id,
        name: state.name,
        status: state.status,
        state_json: JSON.stringify(state),
        updated_at: state.updatedAt,
      },
      ["id"],
    );
  }

  async findDueTimers(nowMs: number): Promise<readonly WorkflowState[]> {
    const rows = await this.db.table(this.tableName).where("status", "waiting_timer").get();
    const due: WorkflowState[] = [];
    for (const row of rows) {
      const state = JSON.parse(String(row["state_json"])) as WorkflowState;
      if (state.wakeAt !== undefined && state.wakeAt <= nowMs) {
        due.push(state);
      }
    }
    return due;
  }

  async list(): Promise<readonly WorkflowState[]> {
    const rows = await this.db.table(this.tableName).get();
    return rows.map((row) => JSON.parse(String(row["state_json"])) as WorkflowState);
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
  /** Runs a durable step once and memoizes its JSON result across replays/retries. */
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

/**
 * Durable step-memoized workflow engine supporting per-step retries/backoff, durable timers
 * (`ctx.sleep` + `resumeDueTimers`), and durable signals (`ctx.awaitSignal` + `signal`).
 */
export class WorkflowEngine {
  private readonly definitions = new Map<string, WorkflowDefinition<unknown, unknown>>();

  constructor(private readonly store: WorkflowStore) {}

  private nowMs(): number {
    return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
  }

  private nowIso(): string {
    return new Date(this.nowMs()).toISOString();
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

  async run<I, O>(
    name: string,
    input: I,
    definition: WorkflowDefinition<I, O>,
    workflowId = `wf_${randomUUID()}`,
  ): Promise<{ readonly id: string; readonly output: O; readonly state: WorkflowState }> {
    this.register(name, definition);
    const existing = await this.store.load(workflowId);
    if (existing && existing.status === "completed") {
      return { id: workflowId, output: existing.output as O, state: existing };
    }

    const stepResults: Record<string, unknown> = existing ? { ...existing.stepResults } : {};
    const pendingSignals: Record<string, unknown[]> = existing?.pendingSignals
      ? structuredClone(existing.pendingSignals)
      : {};
    const storedInput = existing && existing.input !== undefined ? existing.input : structuredClone(input);

    const saveState = async (
      status: WorkflowStatus,
      extra?: {
        output?: unknown;
        error?: string;
        wakeAt?: number;
        waitingTimerKey?: string;
        waitingSignal?: string;
        waitingSignalKey?: string;
      },
    ): Promise<WorkflowState> => {
      const state: WorkflowState = {
        id: workflowId,
        name,
        status,
        stepResults: structuredClone(stepResults),
        input: storedInput,
        pendingSignals: structuredClone(pendingSignals),
        wakeAt: extra?.wakeAt,
        waitingTimerKey: extra?.waitingTimerKey,
        waitingSignal: extra?.waitingSignal,
        waitingSignalKey: extra?.waitingSignalKey,
        output: extra?.output,
        error: extra?.error,
        updatedAt: this.nowIso(),
      };
      await this.store.save(state);
      return state;
    };

    await saveState("running");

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
        const maxTries = Math.max(1, options?.tries ?? 1);
        let lastErr: unknown;
        for (let attempt = 1; attempt <= maxTries; attempt++) {
          try {
            const val = await fn();
            stepResults[stepName] = structuredClone(val);
            await saveState("running");
            return val;
          } catch (err) {
            lastErr = err;
            if (attempt < maxTries) {
              const wait = resolveBackoffMs(options?.backoffMs, attempt);
              if (wait > 0) await delayMs(wait);
            }
          }
        }
        throw lastErr;
      },

      async sleep(durationMs: number, timerName?: string): Promise<void> {
        const key = `__sleep:${timerName ?? sleepCounter++}`;
        if (key in stepResults) {
          return;
        }
        if (durationMs <= 0) {
          stepResults[key] = true;
          await saveState("running");
          return;
        }
        const now = engineNowMs();
        // If resuming from a timer that has already reached its wakeAt timestamp, mark complete
        if (
          existing?.waitingTimerKey === key &&
          existing.wakeAt !== undefined &&
          now >= existing.wakeAt
        ) {
          stepResults[key] = true;
          await saveState("running");
          return;
        }
        const wakeAt =
          existing?.waitingTimerKey === key && existing.wakeAt !== undefined
            ? existing.wakeAt
            : now + durationMs;
        const suspended = await saveState("waiting_timer", {
          wakeAt,
          waitingTimerKey: key,
        });
        throw new WorkflowSuspendError(suspended);
      },

      async awaitSignal<T = unknown>(signalName: string): Promise<T> {
        const key = `__signal:${signalName}:${signalCounter++}`;
        if (key in stepResults) {
          return structuredClone(stepResults[key]) as T;
        }
        const queue = pendingSignals[signalName];
        if (queue && queue.length > 0) {
          const delivered = queue.shift();
          if (queue.length === 0) delete pendingSignals[signalName];
          stepResults[key] = structuredClone(delivered);
          await saveState("running");
          return delivered as T;
        }
        const suspended = await saveState("waiting_signal", {
          waitingSignal: signalName,
          waitingSignalKey: key,
        });
        throw new WorkflowSuspendError(suspended);
      },
    };

    try {
      const output = await definition(ctx, storedInput as I);
      const state = await saveState("completed", { output });
      return { id: workflowId, output, state };
    } catch (err) {
      if (err instanceof WorkflowSuspendError) {
        return {
          id: workflowId,
          output: undefined as unknown as O,
          state: err.state,
        };
      }
      await saveState("failed", {
        error: err instanceof Error ? err.message : String(err),
      });
      throw err;
    }
  }

  /**
   * Finds all persisted workflows whose durable `ctx.sleep()` timers are due at `now`
   * (defaulting to the injected Clock / `Date.now()`) and resumes them cleanly.
   */
  async resumeDueTimers(
    now?: Date | number,
  ): Promise<readonly { readonly id: string; readonly output: unknown; readonly state: WorkflowState }[]> {
    const nowTimestamp =
      now === undefined ? this.nowMs() : now instanceof Date ? now.getTime() : now;
    if (!this.store.findDueTimers) {
      throw new Error("WorkflowStore does not implement findDueTimers().");
    }
    const due = await this.store.findDueTimers(nowTimestamp);
    const resumed: Array<{ readonly id: string; readonly output: unknown; readonly state: WorkflowState }> = [];

    for (const wf of due) {
      const def = this.definitions.get(wf.name);
      if (!def) continue;
      const nextSteps = { ...wf.stepResults };
      if (wf.waitingTimerKey) {
        nextSteps[wf.waitingTimerKey] = true;
      }
      await this.store.save({
        ...wf,
        status: "running",
        stepResults: nextSteps,
        wakeAt: undefined,
        waitingTimerKey: undefined,
        updatedAt: this.nowIso(),
      });
      const result = await this.run(wf.name, wf.input, def, wf.id);
      resumed.push(result);
    }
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
  ): Promise<{ readonly id: string; readonly output: unknown; readonly state: WorkflowState }> {
    const existing = await this.store.load(workflowId);
    if (!existing) {
      throw new Error(`Workflow "${workflowId}" not found.`);
    }
    if (existing.status === "completed") {
      return { id: workflowId, output: existing.output, state: existing };
    }

    if (existing.status === "waiting_signal" && existing.waitingSignal === signalName) {
      const nextSteps = { ...existing.stepResults };
      if (existing.waitingSignalKey) {
        nextSteps[existing.waitingSignalKey] = structuredClone(payload);
      }
      const updated: WorkflowState = {
        ...existing,
        status: "running",
        stepResults: nextSteps,
        waitingSignal: undefined,
        waitingSignalKey: undefined,
        updatedAt: this.nowIso(),
      };
      await this.store.save(updated);

      const def = this.definitions.get(existing.name);
      if (!def) {
        return { id: workflowId, output: undefined, state: updated };
      }
      return this.run(existing.name, existing.input, def, workflowId);
    }

    // Buffer signal for future awaitSignal()
    const pendingSignals: Record<string, unknown[]> = existing.pendingSignals
      ? structuredClone(existing.pendingSignals)
      : {};
    if (!pendingSignals[signalName]) pendingSignals[signalName] = [];
    pendingSignals[signalName]!.push(structuredClone(payload));

    const buffered: WorkflowState = {
      ...existing,
      pendingSignals,
      updatedAt: this.nowIso(),
    };
    await this.store.save(buffered);
    return { id: workflowId, output: buffered.output, state: buffered };
  }
}
