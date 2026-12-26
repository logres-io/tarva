import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { openSqlite } from "@tarvajs/runtime";
import {
  DatabaseQueueDriver,
  MemoryQueueDriver,
  MemoryWorkflowStore,
  QueueManager,
  SqsQueueDriver,
  WorkflowEngine,
  type JobHandler,
  type QueueDriver,
  type QueuedJobEnvelope,
} from "@tarvajs/async";

const drivers: Record<string, () => Promise<QueueDriver>> = {
  memory: async () => new MemoryQueueDriver(),
  database: async () => {
    const driver = new DatabaseQueueDriver(await openSqlite(":memory:"));
    await driver.ensureTables();
    return driver;
  },
};

describe("queue reliability", () => {
  for (const [name, open] of Object.entries(drivers)) {
    it(`retries a failed job with its own tries and the rest of its chain (${name})`, async () => {
      const driver = await open();
      const queue = new QueueManager(driver);
      const runs: string[] = [];
      let broken = true;
      const first: JobHandler<string> = {
        name: "first",
        maxAttempts: 1,
        handle: (text) => {
          runs.push(text);
          if (broken) throw new Error("down");
        },
      };
      const second: JobHandler<string> = { name: "second", handle: (text) => void runs.push(text) };
      await queue.dispatchChain([
        { handler: first as JobHandler<unknown>, payload: "a" },
        { handler: second as JobHandler<unknown>, payload: "b" },
      ]);
      await queue.drain();
      const [failed] = await driver.failedJobs();
      assert.equal(failed!.payload, "a");

      assert.equal(await driver.retryFailed(failed!.id), true);
      assert.equal(await driver.retryFailed(failed!.id), false);
      await queue.drain();
      assert.deepEqual(runs, ["a", "a"], "one try again, not three");

      broken = false;
      await driver.retryFailed((await driver.failedJobs())[0]!.id);
      await queue.drain();
      assert.deepEqual(runs, ["a", "a", "a", "b"]);
    });
  }

  it("does not lose the rest of a chain when the next job cannot be queued", async () => {
    const memory = new MemoryQueueDriver();
    const queue = new QueueManager(memory);
    const runs: string[] = [];
    const step = (name: string): JobHandler<unknown> => ({ name, handle: () => void runs.push(name) });
    await queue.dispatchChain([
      { handler: step("one"), payload: 1 },
      { handler: step("two"), payload: 2 },
    ]);
    const push = memory.push.bind(memory);
    memory.push = async () => {
      throw new Error("connection lost");
    };
    await queue.workOnce();
    memory.push = push;
    await queue.drain();
    assert.deepEqual(runs, ["one", "one", "two"]);
  });

  it("does not count an error in a batch callback as a failure of the job", async (t) => {
    t.mock?.method(console, "error", () => {});
    const driver = new MemoryQueueDriver();
    const queue = new QueueManager(driver);
    const events: string[] = [];
    const batch = await queue
      .batch([{ handler: { name: "job", handle: () => void events.push("job") }, payload: 1 }])
      .then(() => {
        events.push("then");
        throw new Error("mistake");
      })
      .finallyDo(() => void events.push("finally"))
      .dispatch();
    await queue.drain();
    assert.deepEqual(events, ["job", "then", "finally"]);
    assert.equal((await queue.findBatch(batch.id))!.failedJobs, 0);
    assert.deepEqual(await driver.failedJobs(), []);
  });

  it("reports the progress of a batch after each job that succeeds", async (t) => {
    t.mock?.method(console, "error", () => {});
    const queue = new QueueManager(new MemoryQueueDriver());
    const events: string[] = [];
    const handler = {
      name: "part",
      maxAttempts: 1,
      handle: (n: number) => {
        if (n === 2) throw new Error("bad part");
      },
    };
    await queue
      .batch([1, 2, 3, 4].map((payload) => ({ handler, payload })))
      .allowFailures()
      .progress((batch) => void events.push(`${batch.progress()}%`))
      .progress(() => {
        throw new Error("mistake");
      })
      .finallyDo(() => void events.push("finally"))
      .dispatch();
    await queue.drain();
    assert.deepEqual(events, ["25%", "75%", "100%", "finally"]);
  });

  it("fails a job that stopped its workers as often as it may be tried", async () => {
    const driver = new MemoryQueueDriver();
    const queue = new QueueManager(driver, 0);
    let runs = 0;
    await queue.dispatch({ name: "crash", maxAttempts: 2, handle: () => void runs++ }, null);
    await driver.pop("default", Date.now(), 0);
    await driver.pop("default", Date.now(), 0);
    await queue.drain();
    assert.equal(runs, 0);
    assert.match((await driver.failedJobs())[0]!.error, /too many times \(2\)/);
  });

  it("resumes the other workflows when one that is due cannot go on", async () => {
    const store = new MemoryWorkflowStore();
    const engine = new WorkflowEngine(store);
    const done: number[] = [];
    let ready = false;
    for (const n of [1, 2, 3]) {
      await engine.run(`flow-${n}`, n, async (ctx) => {
        await ctx.sleep(1000);
        done.push(n);
      });
    }
    const save = store.save.bind(store);
    store.save = async (state) => {
      if (!ready && state.name === "flow-1") throw new Error("connection lost");
      return save(state);
    };
    const later = Date.now() + 60_000;
    await assert.rejects(engine.resumeDueTimers(later), /connection lost/);
    assert.deepEqual(done, [2, 3]);
    ready = true;
    await engine.resumeDueTimers(later);
    assert.deepEqual(done, [2, 3, 1]);
  });

  it("uses an SQS queue per name, waits for long delays and keeps failures elsewhere", async () => {
    const sent: { url: string; delay: number; body: string }[] = [];
    const fetchImpl = (async (_url: string, init: RequestInit) => {
      const action = new Headers(init.headers).get("x-amz-target")!.split(".")[1];
      const body = JSON.parse(String(init.body)) as Record<string, unknown>;
      const url = String(body["QueueUrl"]);
      if (action === "SendMessage") {
        sent.push({ url, delay: Number(body["DelaySeconds"] ?? 0), body: String(body["MessageBody"]) });
      }
      if (action !== "ReceiveMessage") return Response.json({});
      const at = sent.findIndex((message) => message.url === url && message.delay === 0);
      if (at < 0) return Response.json({});
      const [message] = sent.splice(at, 1);
      return Response.json({
        Messages: [{ Body: message!.body, ReceiptHandle: "r", Attributes: { ApproximateReceiveCount: "1" } }],
      });
    }) as unknown as typeof fetch;
    const failures = new MemoryQueueDriver();
    const driver = new SqsQueueDriver({
      queueUrl: "https://sqs.test/default",
      queueUrls: { emails: "https://sqs.test/emails" },
      region: "us-east-1",
      credentials: { accessKeyId: "a", secretAccessKey: "b" },
      failedJobs: failures,
      fetchImpl,
    });
    const now = Date.now();
    const job: QueuedJobEnvelope = {
      id: "1",
      queue: "emails",
      jobName: "send",
      payload: 1,
      context: { visible: {}, hidden: {} },
      attempts: 0,
      maxAttempts: 1,
      backoffSeconds: 0,
      availableAt: now + 20 * 60_000,
    };
    await driver.push(job);
    assert.equal(sent[0]!.delay, 900);
    sent[0]!.delay = 0; // 15 minutes later it arrives, five minutes early
    assert.equal(await driver.pop("default", now), undefined);
    assert.equal(await driver.pop("emails", now), undefined);
    assert.equal(sent.length, 1, "sent again");
    sent[0]!.delay = 0;
    const claimed = (await driver.pop("emails", now + 20 * 60_000))!;
    assert.equal(claimed.id, "1");

    await driver.fail(claimed, { id: "1", queue: "emails", jobName: "send", payload: 1, error: "no", failedAt: "", job: claimed });
    assert.equal((await failures.failedJobs()).length, 1);
    assert.equal(await driver.retryFailed("1"), true);
    assert.equal(sent[0]!.url, "https://sqs.test/emails");
    assert.deepEqual(await driver.failedJobs(), []);
  });
});
