import { randomUUID } from "node:crypto";
import { Current } from "@seroni/core";
import { Schema, type Database } from "@seroni/database";

export type WorkflowStatus = "running" | "completed" | "failed";

export interface WorkflowState {
  readonly id: string;
  readonly name: string;
  readonly status: WorkflowStatus;
  readonly stepResults: Record<string, unknown>;
  readonly output?: unknown;
  readonly error?: string;
  readonly updatedAt: string;
}

export interface WorkflowStore {
  load(id: string): Promise<WorkflowState | undefined>;
  save(state: WorkflowState): Promise<void>;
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
}

export class DatabaseWorkflowStore implements WorkflowStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "seroni_workflows",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 64).primary();
      t.string("name", 191);
      t.string("status", 32);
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
}

export interface WorkflowContext {
  readonly workflowId: string;
  /** Runs a durable step once and memoizes its JSON result across replays/retries. */
  step<T>(stepName: string, fn: () => T | Promise<T>): Promise<T>;
}

/**
 * Durable step-memoized workflow engine. When a workflow fails mid-flight and is
 * re-run with the same `workflowId`, previously completed steps replay from persisted
 * state without re-executing side effects.
 */
export class WorkflowEngine {
  constructor(private readonly store: WorkflowStore) {}

  private nowIso(): string {
    return (Current.hasApp() ? Current.app().clock.now() : new Date()).toISOString();
  }

  async run<I, O>(
    name: string,
    input: I,
    definition: (ctx: WorkflowContext, input: I) => Promise<O>,
    workflowId = `wf_${randomUUID()}`,
  ): Promise<{ readonly id: string; readonly output: O; readonly state: WorkflowState }> {
    const existing = await this.store.load(workflowId);
    if (existing && existing.status === "completed") {
      return { id: workflowId, output: existing.output as O, state: existing };
    }

    const stepResults: Record<string, unknown> = existing ? { ...existing.stepResults } : {};
    const saveState = async (status: WorkflowStatus, output?: unknown, error?: string): Promise<WorkflowState> => {
      const state: WorkflowState = {
        id: workflowId,
        name,
        status,
        stepResults: { ...stepResults },
        output,
        error,
        updatedAt: this.nowIso(),
      };
      await this.store.save(state);
      return state;
    };

    await saveState("running");

    const ctx: WorkflowContext = {
      workflowId,
      async step<T>(stepName: string, fn: () => T | Promise<T>): Promise<T> {
        if (stepName in stepResults) {
          return structuredClone(stepResults[stepName]) as T;
        }
        const val = await fn();
        stepResults[stepName] = structuredClone(val);
        await saveState("running");
        return val;
      },
    };

    try {
      const output = await definition(ctx, input);
      const state = await saveState("completed", output);
      return { id: workflowId, output, state };
    } catch (err) {
      await saveState("failed", undefined, err instanceof Error ? err.message : String(err));
      throw err;
    }
  }
}
