import assert from "node:assert/strict";
import { spawn, type ChildProcess } from "node:child_process";
import { createHmac } from "node:crypto";
import { existsSync } from "node:fs";
import { mkdtemp, rm } from "node:fs/promises";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import {
  Application,
  Context,
  Env,
  MutableClock,
  TarvaResponse,
  ValidationException,
} from "@tarvajs/core";
import {
  ArrayMailer,
  Backoff,
  BroadcastManager,
  CacheManager,
  CacheRepository,
  CronExpression,
  DatabaseBatchRepository,
  DatabaseCacheStore,
  DatabaseFeatureStore,
  DatabaseQueueDriver,
  DatabaseRateLimitStore,
  DatabaseWorkflowStore,
  DiscardCacheStore,
  DiscardMailer,
  DiscardQueueDriver,
  EventBus,
  EventFake,
  FailoverCacheStore,
  FeatureManager,
  LocalDisk,
  Mailable,
  MemoryBatchRepository,
  MemoryCacheStore,
  MemoryDisk,
  MemoryNotificationChannel,
  MemoryQueueDriver,
  MemoryRateLimitStore,
  MemoryWorkflowStore,
  NotificationManager,
  OtlpHttpSpanExporter,
  PendingMail,
  ProcessFailedError,
  ProcessFake,
  ProcessRunner,
  ProcessTimeoutError,
  QueueManager,
  RedisCacheStore,
  RedisClient,
  RedisRateLimitStore,
  Scheduler,
  StorageFake,
  StorageManager,
  StrayProcessError,
  SyncQueueDriver,
  TooManyAttemptsException,
  Tracer,
  WorkflowEngine,
  concurrencyLimit,
  throttle,
  tracingMiddleware,
  type CacheStore,
  type JobHandler,
  type Notification,
} from "@tarvajs/async";
import { openSqlite } from "@tarvajs/runtime";
import { TestClient } from "@tarvajs/testing";

async function findFreePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.listen(0, "127.0.0.1", () => {
      const addr = srv.address();
      if (!addr || typeof addr === "string") {
        srv.close();
        reject(new Error("Could not allocate free port"));
        return;
      }
      const port = addr.port;
      srv.close(() => resolve(port));
    });
    srv.on("error", reject);
  });
}

async function startTempRedis(): Promise<{ port: number; stop(): Promise<void> } | null> {
  const candidates = [
    "/opt/homebrew/bin/redis-server",
    "/usr/local/bin/redis-server",
    "/usr/bin/redis-server",
  ];
  const bin = candidates.find((p) => existsSync(p));
  if (!bin) return null;

  const port = await findFreePort();
  const child: ChildProcess = spawn(bin, [
    "--port",
    String(port),
    "--bind",
    "127.0.0.1",
    "--save",
    "",
    "--appendonly",
    "no",
    "--loglevel",
    "warning",
  ]);

  const deadline = Date.now() + 4000;
  while (Date.now() < deadline) {
    const client = new RedisClient({ host: "127.0.0.1", port, connectTimeoutMs: 300 });
    try {
      if ((await client.ping()) === "PONG") {
        await client.close();
        return {
          port,
          async stop() {
            child.kill("SIGTERM");
            await new Promise<void>((resolve) => {
              child.once("exit", () => resolve());
              setTimeout(resolve, 1000).unref?.();
            });
          },
        };
      }
    } catch {
      await client.close().catch(() => {});
      await new Promise((r) => setTimeout(r, 40));
    }
  }
  child.kill("SIGKILL");
  return null;
}

describe("@tarvajs/async — Wave 4 Parity Suite", () => {
  // 1. Cache, Locks & Rate Limiting
  describe("1. CacheManager, CacheRepository, Failover/Discard Stores, Rate Limits & ConcurrencyLimit", () => {
    it("supports full CacheManager/CacheRepository API including flexible SWR and per-request memo()", async () => {
      const clock = new MutableClock(new Date("2026-12-16T10:00:00Z"));
      const app = Application.configure(Env.of({ APP_ENV: "testing" })).withClock(clock).build();
      const mem = new MemoryCacheStore();
      const manager = new CacheManager(mem, { prefix: "app:" });
      manager.register("secondary", new MemoryCacheStore());

      await app.call(async () => {
        // Basic get/put/has/pull/many/putMany/add/touch/inc/dec/remember/rememberForever/prune
        await manager.put("a", 1, 10);
        assert.equal(await manager.has("a"), true);
        assert.equal(await manager.get("a"), 1);
        assert.equal(await manager.get("missing", () => "fallback"), "fallback");

        // add() does not overwrite existing unexpired key
        assert.equal(await manager.add("a", 2, 10), false);
        assert.equal(await manager.get("a"), 1);
        assert.equal(await manager.add("b", 2, 10), true);
        assert.equal(await manager.get("b"), 2);

        // putMany & many
        await manager.putMany({ c: 3, d: 4 }, 10);
        assert.deepEqual(await manager.many(["a", "c", "missing"]), {
          a: 1,
          c: 3,
          missing: undefined,
        });

        // pull gets and forgets
        assert.equal(await manager.pull("c"), 3);
        assert.equal(await manager.has("c"), false);

        // touch extends TTL
        clock.travelSeconds(8);
        assert.equal(await manager.touch("a", 30), true);
        assert.equal(await manager.touch("nonexistent", 30), false);
        clock.travelSeconds(5);
        // b & d expired (at t+10s), a is still alive (extended to t+38s)
        assert.equal(await manager.get("a"), 1);
        assert.equal(await manager.get("b"), undefined);
        const pruned = await manager.prune();
        assert.ok(pruned >= 1);

        // increment & decrement
        assert.equal(await manager.increment("views", 5), 5);
        assert.equal(await manager.decrement("views", 2), 3);

        // remember & rememberForever
        let rCalls = 0;
        assert.equal(await manager.remember("rem", 10, () => ++rCalls), 1);
        assert.equal(await manager.remember("rem", 10, () => ++rCalls), 1);
        assert.equal(await manager.rememberForever("forever", () => "immortal"), "immortal");
        clock.travelSeconds(1000);
        assert.equal(await manager.get("forever"), "immortal");

        // flexible(key, [freshMs, staleMs], compute) — stale-while-revalidate!
        let flexCount = 0;
        const v1 = await manager.flexible("rates", [5_000, 20_000], async () => {
          flexCount++;
          return `rate-v${flexCount}`;
        });
        assert.equal(v1, "rate-v1");
        assert.equal(flexCount, 1);

        // Within fresh window (t + 3s): served from cache, no refresh
        clock.travel(3_000);
        assert.equal(
          await manager.flexible("rates", [5_000, 20_000], async () => {
            flexCount++;
            return `rate-v${flexCount}`;
          }),
          "rate-v1",
        );
        assert.equal(flexCount, 1);

        // Inside stale window (t + 7s): returns stale value immediately AND triggers background refresh
        clock.travel(4_000);
        const staleResp = await manager.flexible("rates", [5_000, 20_000], async () => {
          flexCount++;
          return `rate-v${flexCount}`;
        });
        assert.equal(staleResp, "rate-v1");

        // Yield microtasks/timer for background refresh to complete
        await new Promise((r) => setTimeout(r, 20));
        assert.equal(flexCount, 2);

        // Subsequent call now gets the freshly refreshed value!
        assert.equal(
          await manager.flexible("rates", [5_000, 20_000], async () => {
            flexCount++;
            return `rate-v${flexCount}`;
          }),
          "rate-v2",
        );
        assert.equal(flexCount, 2);

        // Past stale window (t + 25s): recomputes synchronously
        clock.travel(25_000);
        const recomputed = await manager.flexible("rates", [5_000, 20_000], async () => {
          flexCount++;
          return `rate-v${flexCount}`;
        });
        assert.equal(recomputed, "rate-v3");
        assert.equal(flexCount, 3);
      });

      // memo() caches per-SCOPE and invalidates on writes
      let underlyingReads = 0;
      const countingStore: CacheStore = {
        get: async <T>(k: string) => {
          underlyingReads++;
          return mem.get<T>(k);
        },
        put: (k, v, ttl) => mem.put(k, v, ttl),
        has: (k) => mem.has(k),
        forget: (k) => mem.forget(k),
        increment: (k, by, ttl) => mem.increment(k, by, ttl),
        remember: (k, ttl, fn) => mem.remember(k, ttl, fn),
        acquireLock: (k, ttl, owner) => mem.acquireLock(k, ttl, owner),
        flush: () => mem.flush(),
      };
      const repo = new CacheRepository(countingStore);
      await repo.put("profile", { name: "Ada" });

      await app.call(async () => {
        const memoized = repo.memo();
        assert.deepEqual(await memoized.get("profile"), { name: "Ada" });
        assert.deepEqual(await memoized.get("profile"), { name: "Ada" });
        assert.equal(underlyingReads, 1);

        // Writing invalidates memo
        await memoized.put("profile", { name: "Grace" });
        assert.deepEqual(await memoized.get("profile"), { name: "Grace" });
        assert.equal(underlyingReads, 2);
      });

      // Fresh scope does not inherit previous request's memo
      await app.call(async () => {
        const memoized = repo.memo();
        assert.deepEqual(await memoized.get("profile"), { name: "Grace" });
        assert.equal(underlyingReads, 3);
      });
    });

    it("FailoverCacheStore falls back for cache ops but NEVER for locks, and DiscardCacheStore drops writes", async () => {
      const brokenPrimary: CacheStore = {
        async get() {
          throw new Error("primary offline");
        },
        async put() {
          throw new Error("primary offline");
        },
        async has() {
          throw new Error("primary offline");
        },
        async forget() {
          throw new Error("primary offline");
        },
        async increment() {
          throw new Error("primary offline");
        },
        async remember() {
          throw new Error("primary offline");
        },
        async acquireLock() {
          throw new Error("primary lock offline");
        },
        async acquireSemaphore() {
          throw new Error("primary semaphore offline");
        },
        async flush() {
          throw new Error("primary offline");
        },
      };
      const fallback = new MemoryCacheStore();
      const failover = new FailoverCacheStore([brokenPrimary, fallback]);

      await failover.put("k", "saved-in-fallback", 60);
      assert.equal(await failover.get("k"), "saved-in-fallback");
      assert.equal(await failover.has("k"), true);
      assert.equal(await failover.increment("n", 3), 3);
      assert.equal(await failover.decrement("n", 1), 2);
      assert.equal(await failover.forget("k"), true);

      // Locks & semaphores MUST NOT fail over
      await assert.rejects(() => failover.acquireLock("lock:1", 10), /primary lock offline/);
      await assert.rejects(() => failover.acquireSemaphore("sem:1", 2, 10), /primary semaphore offline/);

      // DiscardCacheStore
      const discard = new DiscardCacheStore();
      await discard.put("x", 123, 60);
      assert.equal(await discard.get("x"), undefined);
      assert.equal(await discard.has("x"), false);
      assert.equal(await discard.add("x", 123), true);
      assert.equal(await discard.touch("x", 60), false);
      assert.equal(await discard.remember("x", 60, () => "computed"), "computed");
      const lock = await discard.acquireLock("l", 10);
      assert.ok(lock);
      assert.equal(await lock!.release(), true);
      assert.equal(await discard.prune(), 0);
    });

    it("supports MemoryRateLimitStore, DatabaseRateLimitStore, RedisRateLimitStore, TooManyAttemptsException, and concurrencyLimit", async () => {
      const clock = new MutableClock(new Date("2026-12-16T11:00:00Z"));
      const db = await openSqlite(":memory:");
      const redisSrv = await startTempRedis();
      try {
        const dbRate = new DatabaseRateLimitStore(db);
        await dbRate.ensureTable();
        const memRate = new MemoryRateLimitStore();

        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withClock(clock)
          .withRouting((r) => {
            r.get("/api/db-limited", () => TarvaResponse.json({ ok: true })).middleware(
              throttle({ store: dbRate, maxAttempts: 2, decaySeconds: 30 }),
            );
            r.get("/api/mem-limited", () => TarvaResponse.json({ ok: true })).middleware(
              throttle({ store: memRate, maxAttempts: 1, decaySeconds: 10 }),
            );
          })
          .build();

        const client = TestClient.of(app);
        (await client.getJson("/api/db-limited")).assertOk().assertHeader("X-RateLimit-Remaining", "1");
        (await client.getJson("/api/db-limited")).assertOk().assertHeader("X-RateLimit-Remaining", "0");
        (await client.getJson("/api/db-limited"))
          .assertStatus(429)
          .assertHeader("X-RateLimit-Limit", "2")
          .assertHeader("X-RateLimit-Remaining", "0");

        // Advance past window -> resets cleanly
        clock.travelSeconds(31);
        (await client.getJson("/api/db-limited")).assertOk().assertHeader("X-RateLimit-Remaining", "1");

        // MemoryRateLimitStore + TooManyAttemptsException.on()
        (await client.getJson("/api/mem-limited")).assertOk();
        (await client.getJson("/api/mem-limited")).assertStatus(429);
        const tooMany = new TooManyAttemptsException(5, 42);
        const valErr = tooMany.on("email", "Retry in :seconds seconds.");
        assert.ok(valErr instanceof ValidationException);
        assert.deepEqual(valErr.errors["email"], ["Retry in 42 seconds."]);

        // Live RedisRateLimitStore + RedisCacheStore add/touch/decrement
        if (redisSrv) {
          const redis = new RedisClient({ host: "127.0.0.1", port: redisSrv.port });
          try {
            const redisRate = new RedisRateLimitStore(redis, "rltest:");
            const q1 = await redisRate.attempt("user:1", 2, 30);
            assert.equal(q1.remaining, 1);
            const q2 = await redisRate.attempt("user:1", 2, 30);
            assert.equal(q2.remaining, 0);
            await assert.rejects(() => redisRate.attempt("user:1", 2, 30), TooManyAttemptsException);
            assert.equal(await redisRate.remaining("user:1", 2, 30), 0);
            await redisRate.clear("user:1");
            assert.equal(await redisRate.remaining("user:1", 2, 30), 2);

            const redisCache = new RedisCacheStore(redis, "ctest:");
            assert.equal(await redisCache.add("once", "v1", 30), true);
            assert.equal(await redisCache.add("once", "v2", 30), false);
            assert.equal(await redisCache.touch("once", 60), true);
            assert.equal(await redisCache.increment("cnt", 5), 5);
            assert.equal(await redisCache.decrement("cnt", 2), 3);
          } finally {
            await redis.close();
          }
        }

        // concurrencyLimit middleware: cap at 2 simultaneous in-flight requests
        let releaseGate!: () => void;
        const gate = new Promise<void>((resolve) => {
          releaseGate = resolve;
        });
        const semStore = new DatabaseCacheStore(db);
        await semStore.ensureTables();

        const concApp = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withClock(clock)
          .withRouting((r) => {
            r.get("/heavy", async () => {
              await gate;
              return TarvaResponse.json({ done: true });
            }).middleware(concurrencyLimit({ maxConcurrent: 2, cache: semStore, bucket: "heavy" }));
          })
          .build();

        const concClient = TestClient.of(concApp);
        const r1 = concClient.getJson("/heavy");
        const r2 = concClient.getJson("/heavy");
        // Wait briefly so r1 & r2 acquire their permits
        await new Promise((r) => setTimeout(r, 25));
        const r3 = await concClient.getJson("/heavy");
        r3.assertStatus(429).assertHeader("X-Concurrency-Limit", "2");

        releaseGate();
        const [res1, res2] = await Promise.all([r1, r2]);
        res1.assertOk().assertHeader("X-Concurrency-Limit", "2");
        res2.assertOk().assertHeader("X-Concurrency-Limit", "2");

        // After permits are released, a subsequent request succeeds!
        (await concClient.getJson("/heavy")).assertOk().assertHeader("X-Concurrency-Limit", "2");
      } finally {
        await db.close();
        if (redisSrv) await redisSrv.stop();
      }
    });
  });

  // 2. Queues & Jobs
  describe("2. SyncQueueDriver, DiscardQueueDriver, Backoff, retryUntil, TooManyAttempts auto-release & Job Batches", () => {
    it("supports SyncQueueDriver and DiscardQueueDriver", async () => {
      const seen: string[] = [];
      const syncQueue = new QueueManager(new SyncQueueDriver());
      const job: JobHandler<{ msg: string }> = {
        name: "SyncJob",
        async handle(p) {
          seen.push(p.msg);
        },
      };
      await syncQueue.dispatch(job, { msg: "instant" });
      assert.deepEqual(seen, ["instant"]);

      const discardQueue = new QueueManager(new DiscardQueueDriver());
      await discardQueue.dispatch(job, { msg: "dropped" });
      assert.equal(await discardQueue.drain(), 0);
      assert.deepEqual(seen, ["instant"]);
    });

    it("supports Backoff helpers, retryUntil deadlines, and TooManyAttemptsException auto-release", async () => {
      assert.equal(Backoff.fixed(500)(1), 500);
      assert.equal(Backoff.fixed(500)(5), 500);
      const steps = Backoff.steps(100, 500, 2000);
      assert.equal(steps(1), 100);
      assert.equal(steps(2), 500);
      assert.equal(steps(3), 2000);
      assert.equal(steps(9), 2000);
      const exp = Backoff.exponential(1000, 5000);
      assert.equal(exp(1), 1000);
      assert.equal(exp(2), 2000);
      assert.equal(exp(3), 4000);
      assert.equal(exp(4), 5000);

      const clock = new MutableClock(new Date("2026-12-16T12:00:00Z"));
      const app = Application.configure(Env.of({ APP_ENV: "testing" })).withClock(clock).build();
      const driver = new MemoryQueueDriver();
      const queue = new QueueManager(driver);

      // Exponential backoff + retryUntil
      let attempts = 0;
      const flakyJob: JobHandler<null> = {
        name: "ExpFlaky",
        backoff: Backoff.exponential(10_000, 30_000),
        retryUntil: (dispatchedAt) => dispatchedAt + 25_000,
        async handle() {
          attempts++;
          throw new Error("transient");
        },
      };

      await app.call(async () => {
        await queue.dispatch(flakyJob, null);
        // Attempt 1 at t=0 -> released for t+10s
        assert.equal(await queue.workOnce(), true);
        assert.equal(attempts, 1);
        assert.equal(await queue.workOnce(), false);

        // Attempt 2 at t=10s -> next backoff is 20s (t+30s > retryUntil t+25s) -> fails immediately!
        clock.travelSeconds(10);
        assert.equal(await queue.workOnce(), true);
        assert.equal(attempts, 2);
        assert.equal((await driver.failedJobs()).length, 1);
      });

      // TooManyAttemptsException auto-release using retryAfterSeconds
      let rateHits = 0;
      const rateLimitedJob: JobHandler<null> = {
        name: "RateLimitedJob",
        maxAttempts: 3,
        backoffSeconds: 999,
        async handle() {
          rateHits++;
          if (rateHits === 1) {
            throw new TooManyAttemptsException(1, 15);
          }
        },
      };

      await app.call(async () => {
        await queue.dispatch(rateLimitedJob, null);
        // First run throws TooManyAttemptsException(retryAfter=15s) -> auto-released at t+15s (not 999s!)
        assert.equal(await queue.workOnce(), true);
        assert.equal(rateHits, 1);
        clock.travelSeconds(14);
        assert.equal(await queue.workOnce(), false);
        clock.travelSeconds(1);
        assert.equal(await queue.workOnce(), true);
        assert.equal(rateHits, 2);
        assert.equal(await driver.size(), 0);
      });
    });

    it("supports Job Batches with MemoryBatchRepository and DatabaseBatchRepository", async () => {
      const db = await openSqlite(":memory:");
      try {
        const dbDriver = new DatabaseQueueDriver(db);
        await dbDriver.ensureTables();
        const dbBatchRepo = new DatabaseBatchRepository(db);
        await dbBatchRepo.ensureTable();

        const queue = new QueueManager(dbDriver, 90_000, dbBatchRepo);
        const processed: number[] = [];
        const events: string[] = [];

        const itemJob: JobHandler<{ n: number; fail?: boolean }> = {
          name: "BatchItem",
          maxAttempts: 1,
          async handle(p) {
            if (p.fail) throw new Error(`boom-${p.n}`);
            processed.push(p.n);
          },
        };

        // 1) Successful batch with then + finallyDo + progress
        const batch = await queue
          .batch([
            { handler: itemJob, payload: { n: 1 } },
            { handler: itemJob, payload: { n: 2 } },
            { handler: itemJob, payload: { n: 3 } },
          ])
          .name("import-users")
          .then((b) => {
            events.push(`then:${b.name}:${b.progress()}`);
          })
          .finallyDo((b) => {
            events.push(`finally:${b.finished()}`);
          })
          .dispatch();

        assert.equal(batch.totalJobs, 3);
        assert.equal(batch.progress(), 0);

        await queue.workOnce();
        const mid = await queue.findBatch(batch.id);
        assert.ok(mid);
        assert.equal(mid!.pendingJobs, 2);
        assert.equal(mid!.progress(), 33);

        await queue.drain();
        const done = await queue.findBatch(batch.id);
        assert.equal(done!.progress(), 100);
        assert.equal(done!.finished(), true);
        assert.deepEqual(processed, [1, 2, 3]);
        assert.deepEqual(events, ["then:import-users:100", "finally:true"]);

        // 2) Failing batch without allowFailures cancels remaining jobs & fires onFailure + finallyDo
        const memQueue = new QueueManager(new MemoryQueueDriver(), 90_000, new MemoryBatchRepository());
        const ran2: number[] = [];
        const failEvents: string[] = [];
        const itemJob2: JobHandler<{ n: number; fail?: boolean }> = {
          name: "BatchItem2",
          maxAttempts: 1,
          async handle(p) {
            if (p.fail) throw new Error(`bad-${p.n}`);
            ran2.push(p.n);
          },
        };

        const b2 = await memQueue
          .batch([
            { handler: itemJob2, payload: { n: 10, fail: true } },
            { handler: itemJob2, payload: { n: 20 } },
          ])
          .then(() => {
            failEvents.push("then");
          })
          .onFailure((_b, err) => {
            failEvents.push(`fail:${err.message}`);
          })
          .finallyDo((b) => {
            failEvents.push(`finally:cancelled=${b.cancelled()}`);
          })
          .dispatch();

        await memQueue.drain();
        const b2Done = await memQueue.findBatch(b2.id);
        assert.equal(b2Done!.cancelled(), true);
        assert.equal(b2Done!.failedJobs, 1);
        assert.deepEqual(ran2, []); // second job skipped because batch was cancelled!
        assert.deepEqual(failEvents, ["fail:bad-10", "finally:cancelled=true"]);

        // 3) Manual cancelBatch()
        const b3 = await memQueue
          .batch([{ handler: itemJob2, payload: { n: 99 } }])
          .dispatch();
        await memQueue.cancelBatch(b3.id);
        await memQueue.drain();
        assert.deepEqual(ran2, []);
      } finally {
        await db.close();
      }
    });
  });

  // 3. Durable Workflows
  describe("3. Durable Workflows — sleep/timers, awaitSignal/signal, and per-step retries", () => {
    it("supports durable ctx.sleep() + resumeDueTimers(), ctx.awaitSignal() + signal(), and step retries", async () => {
      const clock = new MutableClock(new Date("2026-12-16T13:00:00Z"));
      const app = Application.configure(Env.of({ APP_ENV: "testing" })).withClock(clock).build();
      const db = await openSqlite(":memory:");
      try {
        const store = new DatabaseWorkflowStore(db);
        await store.ensureTable();
        const engine = new WorkflowEngine(store);

        let step1Calls = 0;
        let flakyAttempts = 0;

        const approvalFlow = async (
          ctx: {
            step: WorkflowEngine extends never ? never : Parameters<Parameters<WorkflowEngine["run"]>[2]>[0]["step"];
            sleep: Parameters<Parameters<WorkflowEngine["run"]>[2]>[0]["sleep"];
            awaitSignal: Parameters<Parameters<WorkflowEngine["run"]>[2]>[0]["awaitSignal"];
          },
          input: { orderId: number },
        ) => {
          const reserved = await ctx.step("reserve", () => {
            step1Calls++;
            return `res-${input.orderId}`;
          });

          // Durable sleep for 60 seconds
          await ctx.sleep(60_000);

          // Step with per-step retries + backoff
          const charged = await ctx.step(
            "charge",
            () => {
              flakyAttempts++;
              if (flakyAttempts < 3) throw new Error("gateway blip");
              return `chg-${reserved}`;
            },
            { tries: 3, backoffMs: 1 },
          );

          // Durable signal wait
          const approval = await ctx.awaitSignal<{ approvedBy: string }>("manager.approved");
          return { charged, approvedBy: approval.approvedBy };
        };

        await app.call(async () => {
          const started = await engine.run("order.approval", { orderId: 77 }, approvalFlow, "wf-order-77");
          assert.equal(started.state.status, "waiting_timer");
          assert.equal(step1Calls, 1);

          // Too early: resumeDueTimers does nothing
          clock.travelSeconds(30);
          assert.equal((await engine.resumeDueTimers()).length, 0);

          // Timer due at t+60s -> resumes, runs step with 3 retries, pauses on awaitSignal
          clock.travelSeconds(30);
          const resumed = await engine.resumeDueTimers();
          assert.equal(resumed.length, 1);
          assert.equal(resumed[0]!.state.status, "waiting_signal");
          assert.equal(resumed[0]!.state.waitingSignal, "manager.approved");
          assert.equal(step1Calls, 1); // replayed from persisted stepResults!
          assert.equal(flakyAttempts, 3);

          // Deliver signal -> resumes and completes workflow!
          const completed = await engine.signal("wf-order-77", "manager.approved", {
            approvedBy: "ada",
          });
          assert.equal(completed.state.status, "completed");
          assert.deepEqual(completed.output, {
            charged: "chg-res-77",
            approvedBy: "ada",
          });
          assert.equal(step1Calls, 1);
          assert.equal(flakyAttempts, 3);
        });

        // Also verify MemoryWorkflowStore supports resumeDueTimers
        const memEngine = new WorkflowEngine(new MemoryWorkflowStore());
        await app.call(async () => {
          const r = await memEngine.run(
            "quick.sleep",
            { x: 5 },
            async (ctx, inp) => {
              await ctx.sleep(5_000);
              return inp.x * 2;
            },
            "wf-mem-1",
          );
          assert.equal(r.state.status, "waiting_timer");
          clock.travel(5_000);
          const done = await memEngine.resumeDueTimers();
          assert.equal(done.length, 1);
          assert.equal(done[0]!.output, 10);
        });
      } finally {
        await db.close();
      }
    });
  });

  // 4. Scheduler
  describe("4. Scheduler — timezones, onOneServer, environments, filters, fluent cadences, job/exec & hooks", () => {
    it("supports timezones, fluent cadences, days of week, between/unlessBetween, when/skip, environments, onOneServer, job/exec, and hooks", async () => {
      // CronExpression timezone check: 2026-12-16T14:30:00Z is 09:30 in America/New_York (EST, UTC-5)
      const nyTime = new Date("2026-12-16T14:30:00Z"); // Wednesday
      assert.equal(new CronExpression("30 9 * * 3").isDue(nyTime, "America/New_York"), true);
      assert.equal(new CronExpression("30 9 * * 3").isDue(nyTime, "UTC"), false);

      const lockStore = new MemoryCacheStore();
      const queue = new QueueManager(new MemoryQueueDriver());
      const dispatchedJobs: string[] = [];
      const reportJob: JobHandler<{ tag: string }> = {
        name: "DailyReport",
        async handle(p) {
          dispatchedJobs.push(p.tag);
        },
      };

      const log: string[] = [];
      const schedA = new Scheduler(lockStore, { queue, environment: "production" });
      const schedB = new Scheduler(lockStore, { queue, environment: "production" });

      // Fluent cadences & day-of-week helpers
      const t1 = schedA
        .task("ny-standup", () => {
          log.push("ny-standup");
        })
        .dailyAt(9, 30)
        .wednesdays()
        .timezone("America/New_York")
        .between("09:00", "17:00")
        .unlessBetween("12:00", "13:00")
        .environments("production", "staging")
        .when(() => true)
        .skip(() => false)
        .before(() => {
          log.push("before:ny-standup");
        })
        .onSuccess(() => {
          log.push("success:ny-standup");
        })
        .after(() => {
          log.push("after:ny-standup");
        });

      assert.equal(t1.expression, "30 9 * * 3");

      // Skipped by environment
      schedA
        .task("dev-only", () => {
          log.push("dev-only");
        })
        .everyMinute()
        .environments("local");

      // Skipped by unlessBetween
      schedA
        .task("blackout", () => {
          log.push("blackout");
        })
        .everyMinute()
        .timezone("America/New_York")
        .unlessBetween("09:00", "10:00");

      // Failing task fires onFailure + after
      schedA
        .task("failing-task", () => {
          throw new Error("disk full");
        })
        .everyTenMinutes()
        .onFailure((err) => {
          log.push(`fail:${err instanceof Error ? err.message : String(err)}`);
        })
        .after(() => {
          log.push("after:failing-task");
        });

      // onOneServer shared across two scheduler instances
      let oneServerRuns = 0;
      schedA
        .task("cluster-rollup", () => {
          oneServerRuns++;
        })
        .everyFifteenMinutes()
        .onOneServer(lockStore);
      schedB
        .task("cluster-rollup", () => {
          oneServerRuns++;
        })
        .everyFifteenMinutes()
        .onOneServer(lockStore);

      // job() and exec() task types
      schedA.job(reportJob, { tag: "wed-report" }).everyThirtyMinutes();
      schedA.exec("echo", ["hello-sched"]).everyMinute();

      // Verify remaining cadence helpers compile & set expected cron expressions
      assert.equal(schedA.task("c1", () => {}).daily().weekdays().expression, "0 0 * * 1-5");
      assert.equal(schedA.task("c2", () => {}).weekly().weekends().expression, "0 0 * * 0,6");
      assert.equal(schedA.task("c3", () => {}).weeklyOn(5, 18, 15).expression, "15 18 * * 5");
      assert.equal(schedA.task("c4", () => {}).monthly(15, 6, 0).expression, "0 6 15 * *");
      assert.equal(schedA.task("c5", () => {}).mondays().expression, "* * * * 1");
      assert.equal(schedA.task("c6", () => {}).tuesdays().expression, "* * * * 2");
      assert.equal(schedA.task("c7", () => {}).thursdays().expression, "* * * * 4");
      assert.equal(schedA.task("c8", () => {}).fridays().expression, "* * * * 5");
      assert.equal(schedA.task("c9", () => {}).saturdays().expression, "* * * * 6");
      assert.equal(schedA.task("c10", () => {}).sundays().expression, "* * * * 0");

      const ranA = await schedA.runDue(nyTime);
      const ranB = await schedB.runDue(nyTime);

      assert.ok(ranA.includes("ny-standup"));
      assert.ok(ranA.includes("cluster-rollup"));
      assert.ok(ranA.includes("job:DailyReport"));
      assert.ok(ranA.includes("exec:echo hello-sched"));
      assert.ok(!ranA.includes("dev-only"));
      assert.ok(!ranA.includes("blackout"));
      assert.ok(!ranA.includes("failing-task"));
      assert.deepEqual(ranB, []); // onOneServer prevented duplicate run on schedB
      assert.equal(oneServerRuns, 1);

      assert.deepEqual(log, [
        "before:ny-standup",
        "ny-standup",
        "success:ny-standup",
        "after:ny-standup",
        "fail:disk full",
        "after:failing-task",
      ]);

      await queue.drain();
      assert.deepEqual(dispatchedJobs, ["wed-report"]);
    });
  });

  // 5. Events, Broadcasting & Feature Flags
  describe("5. EventBus wildcards, EventFake only/except, BroadcastManager authHandler & DatabaseFeatureStore", () => {
    it("supports EventBus wildcard listeners and EventFake only/except partial faking", async () => {
      const bus = new EventBus();
      const seen: string[] = [];
      bus.listen("order.created", (p: { id: number }) => {
        seen.push(`exact:${p.id}`);
      });
      bus.listen("order.*", (p: { id: number }, name) => {
        seen.push(`prefix:${name}:${p.id}`);
      });
      bus.listen("*", (_p, name) => {
        seen.push(`all:${name}`);
      });

      await bus.dispatch("order.created", { id: 1 });
      await bus.dispatch("user.signed_in", { id: 2 });
      assert.deepEqual(seen, [
        "exact:1",
        "prefix:order.created:1",
        "all:order.created",
        "all:user.signed_in",
      ]);

      // EventFake.only() fakes matching events and runs real listeners for others
      const realRan: string[] = [];
      const onlyFake = EventFake.only("order.*");
      onlyFake.listen("audit.logged", () => {
        realRan.push("audit");
      });
      onlyFake.listen("order.shipped", () => {
        realRan.push("should-not-run");
      });
      await onlyFake.dispatch("order.shipped", { id: 9 });
      await onlyFake.dispatch("audit.logged", { ok: true });
      onlyFake.assertDispatched("order.shipped");
      onlyFake.assertNotDispatched("audit.logged");
      assert.deepEqual(realRan, ["audit"]);

      // EventFake.except() fakes everything except excluded patterns
      const realRan2: string[] = [];
      const exceptFake = EventFake.except("audit.*");
      exceptFake.listen("audit.logged", () => {
        realRan2.push("audit");
      });
      await exceptFake.dispatch("audit.logged", {});
      await exceptFake.dispatch("billing.paid", { total: 50 });
      exceptFake.assertDispatched("billing.paid");
      exceptFake.assertNotDispatched("audit.logged");
      assert.deepEqual(realRan2, ["audit"]);
    });

    it("authorizes private & presence channels via BroadcastManager.authHandler() with HMAC-SHA256", async () => {
      const bm = new BroadcastManager("app-key", "super-secret");
      bm.channel("orders.{id}", (req, params) => {
        return req.header("x-user-id") === params["id"];
      });
      bm.channel("chat.{room}", (req, params) => {
        const uid = req.header("x-user-id");
        if (!uid) return false;
        return { id: uid, name: `User-${uid}`, room: params["room"] };
      });

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.post("/broadcasting/auth", bm.authHandler());
        })
        .build();

      const client = TestClient.of(app);

      // Private channel authorized (JSON body)
      const privOk = await client
        .withHeader("x-user-id", "42")
        .postJson("/broadcasting/auth", {
          socket_id: "123.456",
          channel_name: "private-orders.42",
        });
      privOk.assertOk();
      const expectedPrivSig = createHmac("sha256", "super-secret")
        .update("123.456:private-orders.42")
        .digest("hex");
      privOk.assertJsonPath("auth", `app-key:${expectedPrivSig}`);

      // Private channel denied (403)
      (
        await client.withHeader("x-user-id", "99").postJson("/broadcasting/auth", {
          socket_id: "123.456",
          channel_name: "private-orders.42",
        })
      ).assertStatus(403);

      // Presence channel authorized (form-urlencoded body like PusherJS!)
      const presOk = await client
        .withHeader("x-user-id", "7")
        .withHeader("content-type", "application/x-www-form-urlencoded")
        .post("/broadcasting/auth", "socket_id=888.999&channel_name=presence-chat.lobby");
      presOk.assertOk();
      const presBody = presOk.json<{ auth: string; channel_data: string }>();
      assert.ok(presBody.channel_data);
      const parsedData = JSON.parse(presBody.channel_data);
      assert.equal(parsedData.user_id, "7");
      assert.equal(parsedData.user_info.room, "lobby");
      const expectedPresSig = createHmac("sha256", "super-secret")
        .update(`888.999:presence-chat.lobby:${presBody.channel_data}`)
        .digest("hex");
      assert.equal(presBody.auth, `app-key:${expectedPresSig}`);

      // Missing fields -> 400
      (await client.postJson("/broadcasting/auth", { socket_id: "123.456" })).assertStatus(400);
    });

    it("persists flags in DatabaseFeatureStore and supports forScope() ScopedFeatureInteraction", async () => {
      const db = await openSqlite(":memory:");
      try {
        const store = new DatabaseFeatureStore(db);
        await store.ensureTable();

        const features = new FeatureManager(store);
        let resolverCalls = 0;
        features.define<{ id: number; beta: boolean }>("new-ui", (u) => {
          resolverCalls++;
          return Boolean(u?.beta);
        });
        features.define("theme", () => "midnight");

        const alice = { id: 1, beta: true };
        const bob = { id: 2, beta: false };

        const aliceFlags = features.forScope(alice);
        const bobFlags = features.forScope(bob);

        assert.equal(await aliceFlags.active("new-ui"), true);
        assert.equal(await bobFlags.inactive("new-ui"), true);
        assert.equal(resolverCalls, 2);

        // Sticky persistence: a second FeatureManager instance over the same DB reads stored decisions
        const features2 = new FeatureManager(store);
        assert.equal(await features2.forScope(alice).active("new-ui"), true);
        assert.equal(await features2.forScope(bob).active("new-ui"), false);
        assert.equal(resolverCalls, 2);

        // Activate / deactivate / value / all / someAreActive / allAreActive / when / forget
        await bobFlags.activate("new-ui");
        assert.equal(await bobFlags.active("new-ui"), true);
        assert.equal(await aliceFlags.value("theme"), "midnight");
        assert.deepEqual(await aliceFlags.all(["new-ui", "theme"]), {
          "new-ui": true,
          theme: true,
        });
        assert.equal(await aliceFlags.allAreActive(["new-ui", "theme"]), true);
        assert.equal(await aliceFlags.someAreActive(["missing", "theme"]), true);
        assert.equal(
          await aliceFlags.when("theme", (v) => `using:${String(v)}`),
          "using:midnight",
        );

        await bobFlags.forget("new-ui");
        assert.equal(await bobFlags.active("new-ui"), false);
      } finally {
        await db.close();
      }
    });
  });

  // 6. Mail & Notifications
  describe("6. Mailable, PendingMail, ArrayMailer, DiscardMailer & MemoryNotificationChannel", () => {
    it("builds and sends/queues emails via Mailable, PendingMail, ArrayMailer, DiscardMailer, and MemoryNotificationChannel", async () => {
      const arrayMailer = new ArrayMailer();
      const discardMailer = new DiscardMailer();

      class WelcomeMailable extends Mailable {
        private readonly recipientName: string;
        constructor(name: string) {
          super();
          this.recipientName = name;
        }
        override build(): void {
          this.subject(`Welcome, ${this.recipientName}!`)
            .text(`Hi ${this.recipientName}`)
            .html(`<h1>Hi ${this.recipientName}</h1>`)
            .attach("guide.txt", "Getting started", "text/plain");
        }
      }

      await new PendingMail(arrayMailer, { defaultFrom: "hello@tarva.dev" })
        .to("ada@tarva.dev")
        .cc("ops@tarva.dev")
        .bcc("audit@tarva.dev")
        .replyTo("support@tarva.dev")
        .send(new WelcomeMailable("Ada"));

      assert.equal(arrayMailer.count(), 1);
      const sent = arrayMailer.all()[0]!;
      assert.equal(sent.from, "hello@tarva.dev");
      assert.deepEqual(sent.to, ["ada@tarva.dev"]);
      assert.deepEqual(sent.cc, ["ops@tarva.dev"]);
      assert.deepEqual(sent.bcc, ["audit@tarva.dev"]);
      assert.equal(sent.replyTo, "support@tarva.dev");
      assert.equal(sent.subject, "Welcome, Ada!");
      assert.equal(sent.attachments?.length, 1);

      // Queued delivery round-tripping binary attachment via DatabaseQueueDriver
      const db = await openSqlite(":memory:");
      try {
        const dbQueue = new DatabaseQueueDriver(db);
        await dbQueue.ensureTables();
        const qm = new QueueManager(dbQueue);
        const binaryData = new Uint8Array([0xde, 0xad, 0xbe, 0xef]);

        await new PendingMail(arrayMailer, { queue: qm })
          .to("grace@tarva.dev")
          .subject("Invoice")
          .text("Attached")
          .attach("invoice.bin", binaryData, "application/octet-stream")
          .queue();

        assert.equal(arrayMailer.count(), 1);
        await qm.drain();
        assert.equal(arrayMailer.count(), 2);
        const queuedMsg = arrayMailer.all()[1]!;
        assert.equal(queuedMsg.subject, "Invoice");
        assert.deepEqual(queuedMsg.attachments?.[0]?.content, binaryData);
      } finally {
        await db.close();
      }

      // DiscardMailer succeeds silently
      await discardMailer.send({ to: ["nobody@tarva.dev"], subject: "Drop", text: "bye" });

      // MemoryNotificationChannel
      const memChannel = new MemoryNotificationChannel();
      const notifManager = new NotificationManager().register(memChannel);
      const invoiceNotif: Notification = {
        type: "invoice.paid",
        via: () => ["memory"],
        toDatabase: () => ({ amount: 4900 }),
      };
      await notifManager.send({ id: "u-1" }, invoiceNotif);
      assert.equal(memChannel.forNotifiable("u-1").length, 1);
      assert.equal(memChannel.unreadFor("u-1").length, 1);
      const rec = memChannel.forNotifiable("u-1")[0]!;
      assert.deepEqual(rec.data, { amount: 4900 });
      assert.equal(memChannel.markAsRead(rec.id), true);
      assert.equal(memChannel.unreadFor("u-1").length, 0);
    });
  });

  // 7. File Storage
  describe("7. StorageManager, streaming, visibility & LocalDisk HMAC temporaryUrl", () => {
    it("supports StorageManager multi-disk registry, putStream/readStream, visibility, and LocalDisk temporaryUrl", async () => {
      const clock = new MutableClock(new Date("2026-12-16T14:00:00Z"));
      const app = Application.configure(Env.of({ APP_ENV: "testing" })).withClock(clock).build();
      const tmpDir = await mkdtemp(path.join(os.tmpdir(), "tarva-storage-w4-"));
      try {
        const local = new LocalDisk(tmpDir, {
          baseUrl: "https://files.tarva.dev/storage",
          signingSecret: "disk-secret-key",
        });
        const mem = new MemoryDisk();
        const manager = new StorageManager(mem, "memory").register("local", local);

        // Multi-disk registry & fake()
        await manager.put("a.txt", "in-memory");
        assert.equal(await manager.disk("memory").getText("a.txt"), "in-memory");
        await manager.disk("local").put("b.txt", "on-disk");
        assert.equal(await manager.disk("local").getText("b.txt"), "on-disk");

        // Streaming (putStream & readStream) on both MemoryDisk and LocalDisk
        const makeStream = () =>
          new ReadableStream<Uint8Array>({
            start(controller) {
              controller.enqueue(new TextEncoder().encode("chunk-1:"));
              controller.enqueue(new TextEncoder().encode("chunk-2"));
              controller.close();
            },
          });

        const readAll = async (s: ReadableStream<Uint8Array>): Promise<string> => {
          const reader = s.getReader();
          const parts: Uint8Array[] = [];
          while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            if (value) parts.push(value);
          }
          return new TextDecoder().decode(Buffer.concat(parts));
        };

        await mem.putStream("streams/mem.txt", makeStream());
        const memRead = await mem.readStream("streams/mem.txt");
        assert.ok(memRead);
        assert.equal(await readAll(memRead!), "chunk-1:chunk-2");

        await local.putStream("streams/local.txt", makeStream());
        const localRead = await local.readStream("streams/local.txt");
        assert.ok(localRead);
        assert.equal(await readAll(localRead!), "chunk-1:chunk-2");
        assert.equal(await local.readStream("streams/missing.txt"), undefined);

        // Visibility on MemoryDisk & LocalDisk
        await mem.setVisibility("streams/mem.txt", "public");
        assert.equal(await mem.visibility("streams/mem.txt"), "public");
        await mem.setVisibility("streams/mem.txt", "private");
        assert.equal(await mem.visibility("streams/mem.txt"), "private");

        await local.setVisibility("streams/local.txt", "public");
        assert.equal(await local.visibility("streams/local.txt"), "public");
        await local.setVisibility("streams/local.txt", "private");
        assert.equal(await local.visibility("streams/local.txt"), "private");

        // LocalDisk HMAC-signed temporaryUrl + verifyTemporaryUrl
        await app.call(async () => {
          const signed = local.temporaryUrl("streams/local.txt", 120);
          assert.ok(signed.startsWith("https://files.tarva.dev/storage/streams/local.txt?"));
          const verified = local.verifyTemporaryUrl(signed);
          assert.equal(verified.valid, true);
          assert.equal(verified.path, "streams/local.txt");
          assert.equal(verified.expired, false);

          // Tampered URL fails verification
          assert.equal(local.verifyTemporaryUrl(signed + "0").valid, false);

          // Expired URL fails verification
          clock.travelSeconds(125);
          const expired = local.verifyTemporaryUrl(signed);
          assert.equal(expired.valid, false);
          assert.equal(expired.expired, true);
        });

        // StorageManager.fake() & StorageFake.create()
        const faked = manager.fake("local");
        assert.ok(faked instanceof StorageFake);
        await manager.disk("local").put("fake.txt", "hi");
        await faked.assertExists("fake.txt", "hi");
      } finally {
        await rm(tmpDir, { recursive: true, force: true });
      }
    });
  });

  // 8. Processes
  describe("8. ProcessRunner fluent builder / RunningProcess & ProcessFake upgrades", () => {
    it("supports ProcessRunner dir, env, unsetEnv, input, onOutput, ensureSuccessful, quietly, timeout, and start()/RunningProcess", async () => {
      const tmpDir = await mkdtemp(path.join(os.tmpdir(), "tarva-proc-w4-"));
      try {
        // dir + env + unsetEnv + input + onOutput
        const chunks: string[] = [];
        const res = await new ProcessRunner()
          .dir(tmpDir)
          .env({ TARVA_TEST_VAR: "hello-env", TARVA_TO_UNSET: "gone" })
          .unsetEnv("TARVA_TO_UNSET")
          .input("stdin-payload")
          .onOutput((type, chunk) => {
            chunks.push(`${type}:${chunk.trim()}`);
          })
          .ensureSuccessful()
          .run("sh", ["-c", 'read line; echo "$TARVA_TEST_VAR|$TARVA_TO_UNSET|$line|$(pwd)"']);

        assert.equal(res.exitCode, 0);
        assert.equal(res.successful, true);
        assert.ok(res.stdout.includes("hello-env||stdin-payload|"));
        assert.ok(res.stdout.includes(path.basename(tmpDir)));
        assert.ok(chunks.some((c) => c.startsWith("stdout:")));

        // quietly suppresses captured stdout/stderr
        const quietRes = await new ProcessRunner().quietly().run("echo", ["secret-output"]);
        assert.equal(quietRes.exitCode, 0);
        assert.equal(quietRes.stdout, "");

        // ensureSuccessful throws ProcessFailedError
        await assert.rejects(
          () => new ProcessRunner().ensureSuccessful().run("sh", ["-c", "echo bad >&2; exit 3"]),
          ProcessFailedError,
        );

        // timeout kills slow command and throws ProcessTimeoutError
        await assert.rejects(
          () => new ProcessRunner().timeout(100).run("sh", ["-c", "sleep 5"]),
          (err: unknown) => err instanceof ProcessTimeoutError && !err.idle,
        );

        // idleTimeout kills silent command and throws idle ProcessTimeoutError
        await assert.rejects(
          () => new ProcessRunner().idleTimeout(100).run("sh", ["-c", "echo hi; sleep 5"]),
          (err: unknown) => err instanceof ProcessTimeoutError && err.idle,
        );

        // Async start() returning RunningProcess (pid, isAlive, waitUntil, stop, waitForResult)
        const running = new ProcessRunner().start("sh", [
          "-c",
          'echo "READY"; sleep 10',
        ]);
        assert.ok(typeof running.pid === "number" && running.pid > 0);
        assert.equal(running.isAlive, true);
        const sawReady = await running.waitUntil((out) => out.includes("READY"), 2000);
        assert.equal(sawReady, true);
        const stopped = await running.stop(500);
        assert.equal(running.isAlive, false);
        assert.ok(stopped.stdout.includes("READY"));
      } finally {
        await rm(tmpDir, { recursive: true, force: true });
      }
    });

    it("supports ProcessFake sequence, timedOut, preventStrayProcesses, and assertions", async () => {
      const fake = new ProcessFake()
        .sequence("git pull*", [
          { exitCode: 1, stderr: "transient network error" },
          { exitCode: 0, stdout: "Already up to date.\n" },
        ])
        .timedOut("slow-cmd*", { stdout: "partial", idle: false })
        .preventStrayProcesses();

      fake.assertNothingRan();

      const r1 = await fake.run("git", ["pull", "origin", "main"]);
      assert.equal(r1.exitCode, 1);
      const r2 = await fake.run("git", ["pull", "origin", "main"]);
      assert.equal(r2.exitCode, 0);
      assert.equal(r2.stdout, "Already up to date.\n");

      await assert.rejects(
        () => fake.run("slow-cmd", ["--all"]),
        (err: unknown) => err instanceof ProcessTimeoutError && err.result.stdout === "partial",
      );

      await assert.rejects(() => fake.run("rm", ["-rf", "/"]), StrayProcessError);

      fake.assertRan("git pull origin main");
      fake.assertRanTimes("git pull*", 2);
      fake.assertRanTimes("slow-cmd --all", 1);
    });
  });

  // 9. Observability
  describe("9. tracingMiddleware & OtlpHttpSpanExporter", () => {
    it("propagates W3C traceparent via tracingMiddleware and exports OTLP/HTTP v1 JSON spans", async () => {
      const exportedRequests: Array<{
        url: string;
        headers: Record<string, string>;
        body: Record<string, unknown>;
      }> = [];

      const exporter = new OtlpHttpSpanExporter({
        serviceName: "tarva-billing",
        endpoint: "http://collector.local:4318",
        headers: { authorization: "Bearer otel-token" },
        fetchImpl: async (input, init) => {
          exportedRequests.push({
            url: String(input),
            headers: (init?.headers ?? {}) as Record<string, string>,
            body: JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>,
          });
          return new Response("{}", { status: 200 });
        },
      });

      const tracer = new Tracer(exporter);
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => m.append(tracingMiddleware(tracer)))
        .withRouting((r) => {
          r.get("/invoices/{id}", (req) =>
            TarvaResponse.json({
              id: req.param("id"),
              traceId: Context.get("trace_id"),
              spanId: Context.get("span_id"),
            }),
          );
          r.get("/boom", () => TarvaResponse.json({ error: "fail" }, 500));
        })
        .build();

      const client = TestClient.of(app);
      const res = await client
        .withHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
        .getJson("/invoices/42");
      res.assertOk().assertJsonPath("traceId", "4bf92f3577b34da6a3ce929d0e0e4736");
      const outHeader = res.header("traceparent");
      assert.ok(outHeader && /^00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01$/.test(outHeader));

      (await client.getJson("/boom")).assertStatus(500);

      assert.equal(tracer.spans.length, 2);
      assert.equal(tracer.spans[0]!.kind, "SERVER");
      assert.equal(tracer.spans[0]!.attributes["http.status_code"], 200);
      assert.equal(tracer.spans[1]!.status, "error");
      assert.equal(tracer.spans[1]!.attributes["http.status_code"], 500);

      await tracer.flush();
      assert.equal(exportedRequests.length, 1);
      const sent = exportedRequests[0]!;
      assert.equal(sent.url, "http://collector.local:4318/v1/traces");
      assert.equal(sent.headers["authorization"], "Bearer otel-token");

      const resourceSpans = sent.body["resourceSpans"] as Array<Record<string, unknown>>;
      assert.equal(resourceSpans.length, 1);
      const resource = resourceSpans[0]!["resource"] as {
        attributes: Array<{ key: string; value: Record<string, unknown> }>;
      };
      assert.deepEqual(resource.attributes, [
        { key: "service.name", value: { stringValue: "tarva-billing" } },
      ]);
      const scopeSpans = resourceSpans[0]!["scopeSpans"] as Array<{
        spans: Array<Record<string, unknown>>;
      }>;
      const otlpSpans = scopeSpans[0]!.spans;
      assert.equal(otlpSpans.length, 2);
      assert.equal(otlpSpans[0]!["kind"], 2); // SERVER
      assert.equal(otlpSpans[0]!["parentSpanId"], "00f067aa0ba902b7");
      assert.equal((otlpSpans[0]!["status"] as { code: number }).code, 1);
      assert.equal((otlpSpans[1]!["status"] as { code: number }).code, 2);

      // Non-2xx exporter failure returns false without throwing
      const failingExporter = new OtlpHttpSpanExporter({
        serviceName: "svc",
        endpoint: "http://collector.local:4318/v1/traces",
        fetchImpl: async () => new Response("unavailable", { status: 503 }),
      });
      assert.equal(await failingExporter.export(tracer.spans), false);
    });
  });
});
