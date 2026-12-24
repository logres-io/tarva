import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { Application, Context, Env, MutableClock, TarvaResponse } from "@tarvajs/core";
import {
  BroadcastManager,
  CronExpression,
  DatabaseCacheStore,
  DatabaseQueueDriver,
  DatabaseWorkflowStore,
  EventBus,
  FeatureManager,
  LocalDisk,
  MailFake,
  MemoryCacheStore,
  MemoryDisk,
  OpenApiGenerator,
  ProcessFake,
  QueueFake,
  QueueManager,
  Scheduler,
  Tracer,
  WayfinderGenerator,
  WorkflowEngine,
  throttle,
} from "@tarvajs/async";
import { DB, DB_KEY, DatabaseManager, Schema } from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/async — Cache, Queues, Scheduler, Workflows, Events, Storage, Mail, Tracing, Codegen", () => {
  it("supports DatabaseCacheStore TTL, atomic CacheLocks, and throttle HTTP 429 middleware", async () => {
    const db = await openSqlite(":memory:");
    const clock = new MutableClock(new Date("2026-12-14T10:00:00Z"));
    try {
      const cache = new DatabaseCacheStore(db);
      await cache.ensureTables();

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withRouting((r) => {
          r.get("/api/ping", () => TarvaResponse.json({ pong: true })).middleware(
            throttle({ cache, maxAttempts: 2, decaySeconds: 60 }),
          );
        })
        .build();

      await app.call(async () => {
        await cache.put("k1", { hello: "world" }, 30);
        assert.deepEqual(await cache.get("k1"), { hello: "world" });

        // Atomic lock prevents concurrent acquisition until released or expired
        const lock1 = await cache.acquireLock("billing:run", 60);
        assert.ok(lock1);
        assert.equal(await cache.acquireLock("billing:run", 60), undefined);
        assert.equal(await lock1!.release(), true);
        const lock2 = await cache.acquireLock("billing:run", 60);
        assert.ok(lock2);
        await lock2!.release();

        // Advance clock past TTL
        clock.travel(31_000);
        assert.equal(await cache.get("k1"), undefined);
      });

      const client = TestClient.of(app);
      (await client.getJson("/api/ping")).assertOk().assertHeader("X-RateLimit-Remaining", "1");
      (await client.getJson("/api/ping")).assertOk().assertHeader("X-RateLimit-Remaining", "0");
      (await client.getJson("/api/ping")).assertStatus(429).assertHeader("Retry-After", "60");

      // Regression: DatabaseCacheStore.increment() must preserve original TTL (fixed window)
      await app.call(async () => {
        assert.equal(await cache.increment("rl:fixed", 1, 60), 1);
        clock.travelSeconds(40);
        // Second hit mid-window must NOT push expiry out to t+100s
        assert.equal(await cache.increment("rl:fixed", 1, 60), 2);
        clock.travelSeconds(19);
        assert.equal(await cache.get("rl:fixed"), 2);
        // Crossing t+60s expires the original window
        clock.travelSeconds(1);
        assert.equal(await cache.get("rl:fixed"), undefined);
        // Next increment starts a fresh window at 1
        assert.equal(await cache.increment("rl:fixed", 1, 60), 1);
      });
    } finally {
      await db.close();
    }
  });

  it("runs DatabaseQueueDriver with Context propagation, AfterCommit, retry/backoff, failed retry, and chains", async () => {
    const db = await openSqlite(":memory:");
    const clock = new MutableClock(new Date("2026-12-14T12:00:00Z"));
    try {
      const driver = new DatabaseQueueDriver(db);
      await driver.ensureTables();
      await new Schema(db).create("orders", (t) => {
        t.id();
        t.string("code");
      });

      const queue = new QueueManager(driver);
      const traceSeen: string[] = [];
      let flakyCalls = 0;

      const NotifyJob = {
        name: "NotifyJob",
        afterCommit: true,
        async handle(payload: { code: string }) {
          traceSeen.push(`${payload.code}:${String(Context.get("tenant"))}`);
        },
      };

      const FlakyJob = {
        name: "FlakyJob",
        maxAttempts: 2,
        backoffSeconds: 10,
        async handle(payload: { failAlways?: boolean }) {
          flakyCalls++;
          if (payload.failAlways || flakyCalls === 1) {
            throw new Error("transient failure");
          }
        },
      };

      const StepLog: string[] = [];
      const Step1 = { name: "Step1", async handle(p: { n: number }) { StepLog.push(`s1:${p.n}`); } };
      const Step2 = { name: "Step2", async handle(p: { n: number }) { StepLog.push(`s2:${p.n}`); } };

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withServices(DB_KEY, () => new DatabaseManager(db))
        .build();

      await app.call(async () => {
        Context.add("tenant", "acme");

        // Dispatched inside transaction with afterCommit -> NOT visible before commit
        await DB.transaction(async () => {
          await DB.table("orders").insert({ code: "ORD-1" });
          await queue.dispatch(NotifyJob, { code: "ORD-1" });
          assert.equal(await driver.size("default"), 0);
        });
        assert.equal(await driver.size("default"), 1);

        await queue.drain("default");
        assert.deepEqual(traceSeen, ["ORD-1:acme"]);

        // Flaky job retries with backoff, then succeeds on 2nd attempt
        await queue.dispatch(FlakyJob, {});
        assert.equal(await queue.workOnce("default"), true);
        assert.equal(flakyCalls, 1);
        // Backoff hasn't elapsed yet
        assert.equal(await queue.workOnce("default"), false);
        clock.travel(10_000);
        assert.equal(await queue.workOnce("default"), true);
        assert.equal(flakyCalls, 2);

        // Permanently failing job lands in failed_jobs and can be retried & flushed
        await queue.dispatch(FlakyJob, { failAlways: true });
        await queue.workOnce("default");
        clock.travel(10_000);
        await queue.workOnce("default");
        const failed = await driver.failedJobs();
        assert.equal(failed.length, 1);
        assert.equal(failed[0]!.jobName, "FlakyJob");
        assert.equal(await driver.retryFailed(failed[0]!.id), true);
        assert.equal((await driver.failedJobs()).length, 0);

        // Job chain runs sequentially
        await queue.drain("default"); // clear retried job
        await queue.dispatchChain([
          { handler: Step1 as never, payload: { n: 1 } },
          { handler: Step2 as never, payload: { n: 2 } },
        ]);
        await queue.drain("default");
        assert.deepEqual(StepLog, ["s1:1", "s2:2"]);

        // Crash recovery & lease fencing: pop() reserves without deleting; stale worker cannot ack/release/fail
        await driver.flushFailed();
        await driver.push({
          id: "crash-1",
          queue: "resilient",
          jobName: "NotifyJob",
          payload: { code: "CRASH" },
          context: { visible: {}, hidden: {} },
          attempts: 0,
          maxAttempts: 3,
          backoffSeconds: 0,
          availableAt: clock.now().getTime(),
        });
        const w1 = await driver.pop("resilient", clock.now().getTime(), 30_000);
        assert.ok(w1);
        assert.equal(w1!.attempts, 1);
        assert.equal(await driver.size("resilient"), 1);
        assert.equal(await driver.pop("resilient", clock.now().getTime(), 30_000), undefined);

        // Lease expires -> Worker 2 reclaims
        clock.travel(30_000);
        const w2 = await driver.pop("resilient", clock.now().getTime(), 30_000);
        assert.ok(w2);
        assert.equal(w2!.attempts, 2);

        // Stale Worker 1 finishing late cannot delete, release, or fail Worker 2's live job
        await driver.ack(w1!);
        await driver.release(w1!, clock.now().getTime());
        await driver.fail(w1!, {
          id: w1!.id,
          queue: w1!.queue,
          jobName: w1!.jobName,
          payload: w1!.payload,
          error: "stale failure",
          failedAt: clock.now().toISOString(),
        });
        assert.equal(await driver.size("resilient"), 1);
        assert.equal((await driver.failedJobs()).length, 0);
        assert.equal(await driver.pop("resilient", clock.now().getTime(), 30_000), undefined);

        // Worker 2 completes normally
        await driver.ack(w2!);
        assert.equal(await driver.size("resilient"), 0);

        // QueueFake assertions
        const fake = new QueueFake();
        fake.dispatch(NotifyJob, { code: "FAKE-1" });
        fake.assertPushed("NotifyJob", (p) => (p as { code: string }).code === "FAKE-1");
      });
    } finally {
      await db.close();
    }
  });

  it("matches cron expressions, prevents overlapping scheduled tasks, and memoizes durable workflows", async () => {
    const cron = new CronExpression("*/15 9-17 * * 1-5");
    assert.equal(cron.isDue(new Date("2026-12-14T09:30:00Z")), true); // Monday 09:30
    assert.equal(cron.isDue(new Date("2026-12-14T09:31:00Z")), false);
    assert.equal(cron.isDue(new Date("2026-12-13T09:30:00Z")), false); // Sunday

    const cache = new MemoryCacheStore();
    const scheduler = new Scheduler(cache);
    let runs = 0;
    scheduler.task("sync-ledger", () => { runs++; }).everyFiveMinutes().withoutOverlapping(60);

    // Pre-hold lock to simulate an in-flight run
    const held = await cache.acquireLock("schedule:sync-ledger", 60);
    assert.deepEqual(await scheduler.runDue(new Date("2026-12-14T10:05:00Z")), []);
    assert.equal(runs, 0);
    await held!.release();

    assert.deepEqual(await scheduler.runDue(new Date("2026-12-14T10:05:00Z")), ["sync-ledger"]);
    assert.equal(runs, 1);

    // Durable WorkflowEngine on SQLite
    const db = await openSqlite(":memory:");
    try {
      const store = new DatabaseWorkflowStore(db);
      await store.ensureTable();
      const engine = new WorkflowEngine(store);

      let chargeCalls = 0;
      let shipCalls = 0;
      let shouldFailShip = true;

      const orderWorkflow = async (
        ctx: Parameters<Parameters<WorkflowEngine["run"]>[2]>[0],
        input: { orderId: string },
      ) => {
        const receipt = await ctx.step("charge-card", () => {
          chargeCalls++;
          return { receiptId: `rcpt_${input.orderId}` };
        });
        const tracking = await ctx.step("create-shipment", () => {
          shipCalls++;
          if (shouldFailShip) throw new Error("carrier timeout");
          return { tracking: `trk_${receipt.receiptId}` };
        });
        return tracking;
      };

      await assert.rejects(engine.run("order-fulfillment", { orderId: "42" }, orderWorkflow, "wf-42"), /carrier timeout/);
      assert.equal(chargeCalls, 1);
      assert.equal(shipCalls, 1);

      // Replay resumes at step 2 without re-charging the card!
      shouldFailShip = false;
      const result = await engine.run("order-fulfillment", { orderId: "42" }, orderWorkflow, "wf-42");
      assert.equal(chargeCalls, 1); // NOT re-executed!
      assert.equal(shipCalls, 2);
      assert.deepEqual(result.output, { tracking: "trk_rcpt_42" });
    } finally {
      await db.close();
    }
  });

  it("supports Events, Feature flags, Broadcast, Storage, MailFake, ProcessFake, Tracer, Wayfinder, and OpenAPI 3.1", async () => {
    const events = new EventBus();
    const seen: string[] = [];
    events.listen<{ id: string }>("user.created", (p) => { seen.push(p.id); });
    await events.dispatch("user.created", { id: "u1" });
    assert.deepEqual(seen, ["u1"]);

    const features = new FeatureManager().define<{ plan: string }>("ai-copilot", (u) => u.plan === "pro");
    assert.equal(await features.active("ai-copilot", { plan: "free" }), false);
    assert.equal(await features.active("ai-copilot", { plan: "pro" }), true);
    features.activate("ai-copilot", "user-1");
    assert.equal(await features.active("ai-copilot", { plan: "free" }, "user-1"), true);

    const broadcast = new BroadcastManager("app-key", "app-secret");
    await broadcast.publish("private-orders.1", "OrderUpdated", { status: "shipped" });
    broadcast.assertBroadcasted("private-orders.1", "OrderUpdated");
    const auth = broadcast.authenticateChannel("123.456", "private-orders.1");
    assert.ok(auth.auth.startsWith("app-key:"));

    // MemoryDisk & LocalDisk (with path traversal rejection)
    const memDisk = new MemoryDisk();
    await memDisk.put("reports/q4.txt", "revenue=100");
    assert.equal(await memDisk.getText("reports/q4.txt"), "revenue=100");

    const tmpDir = await mkdtemp(path.join(os.tmpdir(), "tarva-disk-"));
    try {
      const local = new LocalDisk(tmpDir);
      await local.put("a/b.txt", "hello");
      assert.equal(await local.getText("a/b.txt"), "hello");
      await assert.rejects(local.put("../escape.txt", "nope"), /Invalid disk path/);
    } finally {
      await rm(tmpDir, { recursive: true, force: true });
    }

    // MailFake & ProcessFake
    const mail = new MailFake();
    await mail.send({ to: ["ada@tarva.dev"], subject: "Welcome", text: "Hi Ada" });
    mail.assertSent((m) => m.subject === "Welcome");

    const proc = new ProcessFake().stub("git status", { stdout: "clean\n", exitCode: 0 });
    const pr = await proc.run("git", ["status"]);
    assert.equal(pr.stdout, "clean\n");

    // Tracer + Wayfinder + OpenAPI 3.1
    const tracer = new Tracer();
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(tracer.middleware()))
      .withRouting((r) => {
        r.get("/api/users/{id}", (req) =>
          TarvaResponse.json({ id: req.param("id"), trace: Context.get("trace_id") }),
        ).name("users.show");
        r.post("/api/users", () => TarvaResponse.json({ created: true }, 201)).name("users.store");
      })
      .build();

    const client = TestClient.of(app);
    const traceRes = await client
      .withHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
      .getJson("/api/users/42");
    traceRes.assertOk().assertJsonPath("trace", "4bf92f3577b34da6a3ce929d0e0e4736");
    assert.ok(traceRes.header("traceparent")?.startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-"));
    assert.equal(tracer.spans.length, 1);
    assert.equal(tracer.spans[0]!.parentSpanId, "00f067aa0ba902b7");

    const wayfinder = WayfinderGenerator.generate(app.routes());
    assert.ok(wayfinder.includes("usersShow: (params: { id: string | number })"));
    assert.ok(wayfinder.includes("usersStore: () =>"));

    const openapi = OpenApiGenerator.generate(app.routes(), { title: "Tarva API", version: "1.0.0" });
    assert.equal(openapi.openapi, "3.1.0");
    assert.ok(openapi.paths["/api/users/{id}"]?.["get"]);
    assert.ok(openapi.paths["/api/users"]?.["post"]);
  });
});
