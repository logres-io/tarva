import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Schema } from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";
import {
  DatabaseWorkflowStore,
  MemoryWorkflowStore,
  WorkflowEngine,
  type WorkflowContext,
  type WorkflowState,
} from "@tarvajs/async";

function gate(): { readonly opened: Promise<void>; open(): void } {
  let open!: () => void;
  const opened = new Promise<void>((resolve) => (open = resolve));
  return { opened, open };
}

// Two engines over one store stand for two servers over one database.
describe("@tarvajs/async — workflows on several servers", () => {
  it("keeps signals that arrive while another server runs a step", async () => {
    const store = new MemoryWorkflowStore();
    const [a, b] = [new WorkflowEngine(store), new WorkflowEngine(store)];
    const [inStep, signalled] = [gate(), gate()];
    const order = async (ctx: WorkflowContext, id: string) => {
      await ctx.step("prepare", async () => {
        inStep.open();
        await signalled.opened;
      });
      return [id, await ctx.awaitSignal("paid"), await ctx.awaitSignal("paid")];
    };
    const run = a.run("order", "7", order, "wf-1");
    await inStep.opened;
    await b.signal("wf-1", "paid", "first");
    await b.signal("wf-1", "paid", "second");
    signalled.open();
    const { state, output } = await run;
    assert.equal(state.status, "completed");
    assert.deepEqual(output, ["7", "first", "second"]);
  });

  it("runs a step once when two servers wake the same timer", async () => {
    const store = new MemoryWorkflowStore();
    const [a, b] = [new WorkflowEngine(store), new WorkflowEngine(store)];
    let charges = 0;
    const renewal = async (ctx: WorkflowContext) => {
      await ctx.sleep(1_000);
      return ctx.step("charge", async () => {
        charges++;
        await new Promise((resolve) => setTimeout(resolve, 50));
        return "paid";
      });
    };
    b.register("renewal", renewal);
    await a.run("renewal", null, renewal, "wf-1");
    const later = Date.now() + 2_000;
    const woken = await Promise.all([a.resumeDueTimers(later), b.resumeDueTimers(later)]);
    assert.equal(woken.flat().length, 1);
    assert.equal(charges, 1);
    assert.equal((await a.getState("wf-1"))?.status, "completed");
  });

  it("runs a step once when two servers start the same workflow id", async () => {
    const store = new MemoryWorkflowStore();
    const [a, b] = [new WorkflowEngine(store), new WorkflowEngine(store)];
    let charges = 0;
    const order = (ctx: WorkflowContext) =>
      ctx.step("charge", async () => {
        charges++;
        await new Promise((resolve) => setTimeout(resolve, 50));
        return "paid";
      });
    const runs = await Promise.all([a.run("order", null, order, "wf-1"), b.run("order", null, order, "wf-1")]);
    assert.equal(charges, 1);
    assert.deepEqual(runs.map((r) => r.state.status).sort(), ["completed", "running"]);
  });

  it("does not run a step again when saving its result fails", async () => {
    let [charges, down] = [0, false];
    class Unreliable extends MemoryWorkflowStore {
      override async save(state: WorkflowState): Promise<boolean> {
        if (down) {
          down = false;
          throw new Error("database down");
        }
        return super.save(state);
      }
    }
    const engine = new WorkflowEngine(new Unreliable());
    const order = (ctx: WorkflowContext) =>
      ctx.step(
        "charge",
        () => {
          down = true;
          return ++charges;
        },
        { tries: 3 },
      );
    await assert.rejects(engine.run("order", null, order, "wf-1"), /database down/);
    assert.equal((await engine.run("order", null, order, "wf-1")).output, 1);
    assert.equal(charges, 1);
  });

  it("finishes a run whose server stopped, and leaves one that is still running", async () => {
    const store = new MemoryWorkflowStore();
    const engine = new WorkflowEngine(store);
    engine.register("order", async (ctx, id) => `${id}:${await ctx.step("one", () => "done")}`);
    const run = (id: string, leaseUntil: number): WorkflowState => ({
      id,
      name: "order",
      status: "running",
      stepResults: {},
      input: "7",
      updatedAt: "",
      version: 1,
      runner: "another server",
      leaseUntil,
    });
    await store.save(run("stopped", Date.now() - 1));
    await store.save(run("busy", Date.now() + 60_000));
    const resumed = await engine.resumeDueTimers();
    assert.deepEqual(resumed.map((r) => [r.id, r.output]), [["stopped", "7:done"]]);
    assert.equal((await engine.getState("busy"))?.runner, "another server");
  });

  it("keeps the lease during a step that takes longer than it", async () => {
    const store = new MemoryWorkflowStore();
    const [a, b] = [1, 2].map(() => new WorkflowEngine(store, { leaseMs: 150 }));
    let runs = 0;
    const slow = (ctx: WorkflowContext) =>
      ctx.step("slow", async () => {
        runs++;
        await new Promise((resolve) => setTimeout(resolve, 600));
      });
    b!.register("slow", slow);
    const run = a!.run("slow", null, slow, "wf-1");
    for (let i = 0; i < 5; i++) {
      await new Promise((resolve) => setTimeout(resolve, 100));
      assert.equal((await b!.resumeDueTimers()).length, 0);
    }
    assert.equal((await run).state.status, "completed");
    assert.equal(runs, 1);
  });

  it("remembers steps and signals without a value in the database", async () => {
    const db = await openSqlite(":memory:");
    try {
      const store = new DatabaseWorkflowStore(db);
      await store.ensureTable();
      const engine = new WorkflowEngine(store);
      let mails = 0;
      const flow = async (ctx: WorkflowContext) => {
        await ctx.step("mail", async () => {
          mails++;
        });
        await ctx.awaitSignal("go");
        await ctx.awaitSignal("go");
      };
      await engine.run("flow", null, flow, "wf-1");
      await engine.signal("wf-1", "go", undefined);
      assert.equal((await engine.signal("wf-1", "go", undefined)).state.status, "completed");
      assert.equal(mails, 1);
    } finally {
      await db.close();
    }
  });

  it("upgrades a table from an older version, and refuses to overwrite another server's save", async () => {
    const db = await openSqlite(":memory:");
    try {
      await new Schema(db).create("tarva_workflows", (t) => {
        t.string("id", 64).primary();
        t.string("name", 191);
        t.string("status", 32).index();
        t.text("state_json");
        t.timestamp("updated_at");
      });
      const old = {
        id: "wf-1",
        name: "order",
        status: "waiting_signal",
        stepResults: { charge: "ch" },
        waitingSignal: "paid",
        waitingSignalKey: "__signal:paid:0",
        updatedAt: "2026-12-13T10:00:00.000Z",
      };
      await db.table("tarva_workflows").insert({
        id: old.id,
        name: old.name,
        status: old.status,
        state_json: JSON.stringify(old),
        updated_at: old.updatedAt,
      });
      const store = new DatabaseWorkflowStore(db);
      await store.ensureTable();
      await store.ensureTable();
      const engine = new WorkflowEngine(store);
      engine.register("order", async (ctx) => (await ctx.step("charge", () => "again")) + (await ctx.awaitSignal("paid")));
      assert.equal((await engine.signal("wf-1", "paid", "!")).output, "ch!");

      const state = (await store.load("wf-1"))!;
      assert.equal(await store.save(state), false);
      assert.equal(await store.save({ ...state, version: 1 }), false);
      assert.equal(await store.save({ ...state, version: state.version! + 1, runner: "x", leaseUntil: 5 }), true);
      assert.equal((await store.findAbandoned(4)).length, 0);
      assert.equal((await store.findAbandoned(5)).length, 1);
    } finally {
      await db.close();
    }
  });
});
