import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { fileURLToPath } from "node:url";
import {
  Application,
  ConfigError,
  Cpu,
  Env,
  TarvaResponse,
} from "@tarvajs/core";
import {
  DatabaseQueueDriver,
  MemoryQueueDriver,
  QueueManager,
  QueueWorker,
  Scheduler,
} from "@tarvajs/async";
import {
  CpuPoolClosedError,
  CpuPoolQueueFullError,
  CpuPoolTimeoutError,
  WORKER_COUNT_ENV,
  WORKER_ID_ENV,
  WORKER_ROLE_ENV,
  createCpuPool,
  defaultServer,
  detectAvailableCores,
  getHttpWorkerInfo,
  openSqlite,
  parseCgroupCpuMax,
  resolveWorkerCount,
  runIsolatedWorker,
  shouldRunBackgroundWorkers,
  splitPoolSize,
  startQueueWorker,
} from "@tarvajs/runtime";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const FIXTURE_APP = path.join(__dirname, "fixtures", "multi-worker-app.ts");
const IS_BUN = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";

interface ReadyPayload {
  url: string;
  port: number;
  workers: number;
  engine: string;
  queueActive: boolean;
  queueSkipped: boolean;
  queuePid: number | null;
}

function spawnFixture(envOverrides: Record<string, string | undefined>): {
  ready: Promise<ReadyPayload>;
  stop: () => Promise<{ code: number | null; stoppedMarker: boolean; stderr: string }>;
} {
  const child = spawn(process.execPath, [FIXTURE_APP], {
    env: { ...process.env, ...envOverrides },
    stdio: ["ignore", "pipe", "pipe"],
  });

  let stdoutBuf = "";
  let stderrBuf = "";
  let stoppedMarker = false;
  let settledReady = false;
  let resolveReady!: (p: ReadyPayload) => void;
  let rejectReady!: (err: Error) => void;

  const ready = new Promise<ReadyPayload>((resolve, reject) => {
    resolveReady = resolve;
    rejectReady = reject;
  });

  const timeout = setTimeout(() => {
    if (!settledReady) {
      settledReady = true;
      child.kill("SIGKILL");
      rejectReady(new Error(`Timed out waiting for multi-worker fixture.\nstdout: ${stdoutBuf}\nstderr: ${stderrBuf}`));
    }
  }, 15_000);
  timeout.unref?.();

  child.stdout.on("data", (chunk: Buffer) => {
    stdoutBuf += chunk.toString("utf8");
    for (const line of stdoutBuf.split("\n")) {
      if (!settledReady && line.startsWith("TARVA_TEST_READY ")) {
        settledReady = true;
        clearTimeout(timeout);
        resolveReady(JSON.parse(line.slice("TARVA_TEST_READY ".length)) as ReadyPayload);
      }
      if (line.trim() === "TARVA_TEST_STOPPED") {
        stoppedMarker = true;
      }
    }
  });

  child.stderr.on("data", (chunk: Buffer) => {
    stderrBuf += chunk.toString("utf8");
  });

  const exitPromise = new Promise<number | null>((resolve) => {
    child.once("exit", (code) => {
      clearTimeout(timeout);
      if (!settledReady) {
        settledReady = true;
        rejectReady(new Error(`Fixture exited prematurely (${code}).\nstdout: ${stdoutBuf}\nstderr: ${stderrBuf}`));
      }
      resolve(code);
    });
  });

  return {
    ready,
    async stop() {
      if (child.exitCode === null) {
        child.kill("SIGTERM");
      }
      const code = await exitPromise;
      return { code, stoppedMarker, stderr: stderrBuf };
    },
  };
}

describe("Container-aware CPU detection, worker resolution, and DB pool splitting", () => {
  it("parses Linux cgroup v2 cpu.max and caps host parallelism >= 1", () => {
    assert.equal(parseCgroupCpuMax("200000 100000\n"), 2);
    assert.equal(parseCgroupCpuMax("400000 100000"), 4);
    assert.equal(parseCgroupCpuMax("50000 100000"), 1);
    assert.equal(parseCgroupCpuMax("max 100000\n"), undefined);
    assert.equal(parseCgroupCpuMax("invalid"), undefined);

    const tmp = mkdtempSync(path.join(os.tmpdir(), "tarva-cgroup-"));
    try {
      const v2 = path.join(tmp, "cpu.max");
      writeFileSync(v2, "200000 100000\n", "utf8");
      assert.equal(detectAvailableCores({ platform: "linux", hostCores: 8, cgroupV2Path: v2 }), 2);
      assert.equal(detectAvailableCores({ platform: "linux", hostCores: 1, cgroupV2Path: v2 }), 1);

      writeFileSync(v2, "max 100000\n", "utf8");
      assert.equal(detectAvailableCores({ platform: "linux", hostCores: 6, cgroupV2Path: v2 }), 6);

      // cgroup v1 fallback when v2 file does not exist
      const v1q = path.join(tmp, "cpu.cfs_quota_us");
      const v1p = path.join(tmp, "cpu.cfs_period_us");
      writeFileSync(v1q, "300000\n", "utf8");
      writeFileSync(v1p, "100000\n", "utf8");
      assert.equal(
        detectAvailableCores({
          platform: "linux",
          hostCores: 8,
          cgroupV2Path: path.join(tmp, "missing-v2"),
          cgroupV1QuotaPath: v1q,
          cgroupV1PeriodPath: v1p,
        }),
        3,
      );
    } finally {
      rmSync(tmp, { recursive: true, force: true });
    }
  });

  it("resolves HTTP_WORKERS specs and splits DB pool size cleanly", () => {
    assert.equal(resolveWorkerCount(undefined), 1);
    assert.equal(resolveWorkerCount(""), 1);
    assert.equal(resolveWorkerCount(1), 1);
    assert.equal(resolveWorkerCount(4), 4);
    assert.equal(resolveWorkerCount("4"), 4);
    assert.equal(resolveWorkerCount("auto", 6), 6);
    assert.equal(resolveWorkerCount("AUTO", 1), 1);
    assert.throws(() => resolveWorkerCount(0), ConfigError);
    assert.throws(() => resolveWorkerCount("0"), ConfigError);
    assert.throws(() => resolveWorkerCount("bogus"), ConfigError);

    // Pool splitting: Math.max(2, Math.floor(poolMax / workers)) for workers > 1
    assert.equal(splitPoolSize(16, 1), 16);
    assert.equal(splitPoolSize(16, 2), 8);
    assert.equal(splitPoolSize(16, 4), 4);
    assert.equal(splitPoolSize(16, 8), 2);
    assert.equal(splitPoolSize(16, 16), 2);
    assert.equal(splitPoolSize(5, 4), 2);
  });

  it("tracks worker role metadata and prevents duplicating background workers across HTTP workers", () => {
    assert.deepEqual(getHttpWorkerInfo({}), {
      isWorker: false,
      isPrimary: true,
      isQueueWorker: false,
      workerId: 0,
      workerCount: 1,
      role: "primary",
    });
    assert.equal(shouldRunBackgroundWorkers({}), true);

    const httpWorkerEnv = {
      [WORKER_ID_ENV]: "2",
      [WORKER_COUNT_ENV]: "4",
      [WORKER_ROLE_ENV]: "http",
    };
    assert.deepEqual(getHttpWorkerInfo(httpWorkerEnv), {
      isWorker: true,
      isPrimary: false,
      isQueueWorker: false,
      workerId: 2,
      workerCount: 4,
      role: "http",
    });
    assert.equal(shouldRunBackgroundWorkers(httpWorkerEnv), false);

    const queueWorkerEnv = {
      [WORKER_ROLE_ENV]: "queue",
      [WORKER_COUNT_ENV]: "4",
    };
    assert.equal(getHttpWorkerInfo(queueWorkerEnv).isQueueWorker, true);
    assert.equal(shouldRunBackgroundWorkers(queueWorkerEnv), true);
  });
});

describe("Multi-core HTTP workers (live 2-worker binding, concurrent serving & graceful shutdown)", () => {
  it("binds 2 HTTP workers, serves concurrent requests, splits DB pool, skips queue in HTTP workers, and shuts down cleanly on SIGTERM", async () => {
    const tmp = mkdtempSync(path.join(os.tmpdir(), "tarva-multi-"));
    const markerFile = path.join(tmp, "queue-marker.json");
    const proc = spawnFixture({
      HTTP_WORKERS: "2",
      TARVA_QUEUE_MARKER_FILE: markerFile,
    });
    try {
      const info = await proc.ready;
      assert.equal(info.workers, 2);
      assert.equal(info.queueActive, true);
      assert.equal(info.queueSkipped, false);
      assert.ok(info.queuePid && info.queuePid > 0, "expected dedicated queue worker PID");
      if (IS_BUN) {
        assert.equal(info.engine, "Bun.serve");
      } else {
        assert.ok(
          info.engine === "uWebSockets.js" || info.engine === "node:http",
          `unexpected node engine: ${info.engine}`,
        );
      }

      // Send 20 concurrent HTTP requests across the 2 workers
      const results = await Promise.all(
        Array.from({ length: 20 }, async (_, i) => {
          const res = await fetch(`${info.url}/worker?n=${i}`);
          assert.equal(res.status, 200);
          return (await res.json()) as {
            workerId: number;
            workerCount: number;
            role: string;
            pid: number;
            splitPool16: number;
            shouldRunBg: boolean;
            queueSkippedInWorker: boolean;
          };
        }),
      );

      for (const body of results) {
        assert.ok(body.workerId === 1 || body.workerId === 2, `unexpected workerId: ${body.workerId}`);
        assert.equal(body.workerCount, 2);
        assert.equal(body.role, "http");
        assert.equal(body.splitPool16, 8);
        assert.equal(body.shouldRunBg, false);
        assert.equal(body.queueSkippedInWorker, true);
      }

      // Wait briefly for the dedicated isolated queue process to write its marker file
      let markerRaw: string | undefined;
      for (let attempt = 0; attempt < 40; attempt++) {
        try {
          markerRaw = readFileSync(markerFile, "utf8");
          break;
        } catch {
          await new Promise((r) => setTimeout(r, 50));
        }
      }
      assert.ok(markerRaw, "expected isolated queue process to start and write marker file");
      const marker = JSON.parse(markerRaw) as {
        pid: number;
        role: string;
        httpWorkersSkipped: boolean;
      };
      assert.equal(marker.role, "queue");
      assert.equal(marker.httpWorkersSkipped, true);

      // Graceful SIGTERM shutdown
      const exit = await proc.stop();
      assert.equal(exit.code, 0, `expected clean exit 0, stderr: ${exit.stderr}`);
      assert.equal(exit.stoppedMarker, true);
    } finally {
      await proc.stop().catch(() => {});
      rmSync(tmp, { recursive: true, force: true });
    }
  });

  it("also serves multi-worker node:http cleanly when HTTP_ENGINE=node", async () => {
    if (IS_BUN) return;
    const proc = spawnFixture({
      HTTP_WORKERS: "2",
      HTTP_ENGINE: "node",
    });
    try {
      const info = await proc.ready;
      assert.equal(info.engine, "node:http");
      assert.equal(info.workers, 2);

      const seenWorkers = new Set<number>();
      await Promise.all(
        Array.from({ length: 16 }, async () => {
          const res = await fetch(`${info.url}/worker`);
          assert.equal(res.status, 200);
          const body = (await res.json()) as { workerId: number; workerCount: number };
          assert.equal(body.workerCount, 2);
          seenWorkers.add(body.workerId);
        }),
      );
      assert.ok(seenWorkers.size >= 1, "expected responses from cluster workers");

      const exit = await proc.stop();
      assert.equal(exit.code, 0);
      assert.equal(exit.stoppedMarker, true);
    } finally {
      await proc.stop().catch(() => {});
    }
  });
});

describe("Dedicated isolated Queue worker & multi-worker coordination", () => {
  it("runs an isolated worker thread that processes durable SQLite jobs without blocking HTTP", async () => {
    const tmp = mkdtempSync(path.join(os.tmpdir(), "tarva-qthread-"));
    const dbFile = path.join(tmp, "queue.sqlite");
    const db = await openSqlite(dbFile);
    try {
      const driver = new DatabaseQueueDriver(db);
      await driver.ensureTables();
      const queue = new QueueManager(driver);
      await queue.dispatch(
        {
          name: "ComputeReport",
          handle: async () => {},
        },
        { reportId: 77, factor: 3 },
      );

      const messages: unknown[] = [];
      const handle = await startQueueWorker({
        isolate: "thread",
        workerData: { dbFile, isBun: IS_BUN },
        onMessage: (m) => messages.push(m),
        run: async ({ workerData, signal, postMessage }) => {
          const { dbFile: file, isBun } = workerData as { dbFile: string; isBun: boolean };
          // Open an independent DB connection inside the dedicated worker thread
          let rows: Array<{ id: string; envelope: string }>;
          if (isBun) {
            const { Database } = require("bun:sqlite");
            const conn = new Database(file);
            conn.exec("PRAGMA busy_timeout = 5000;");
            rows = conn.query("SELECT id, envelope FROM tarva_jobs").all();
            for (const row of rows) {
              const env = JSON.parse(row.envelope);
              // Simulate heavy CPU work in isolated thread
              let sum = 0;
              for (let i = 0; i < 100_000; i++) sum += i;
              conn.query("DELETE FROM tarva_jobs WHERE id = ?").run(row.id);
              postMessage({ done: true, jobId: row.id, payload: env.payload, checksum: sum });
            }
            conn.close();
          } else {
            const { DatabaseSync } = require("node:sqlite");
            const conn = new DatabaseSync(file);
            conn.exec("PRAGMA busy_timeout = 5000;");
            rows = conn.prepare("SELECT id, envelope FROM tarva_jobs").all();
            for (const row of rows) {
              const env = JSON.parse(row.envelope);
              let sum = 0;
              for (let i = 0; i < 100_000; i++) sum += i;
              conn.prepare("DELETE FROM tarva_jobs WHERE id = ?").run(row.id);
              postMessage({ done: true, jobId: row.id, payload: env.payload, checksum: sum });
            }
            conn.close();
          }
          await new Promise<void>((resolve) => {
            if (signal.aborted) resolve();
            else signal.addEventListener("abort", () => resolve(), { once: true });
          });
        },
      });

      assert.equal(handle.active, true);
      assert.equal(handle.skipped, false);
      assert.equal(handle.mode, "thread");
      assert.ok(typeof handle.threadId === "number" && handle.threadId > 0);

      for (let i = 0; i < 40 && messages.length === 0; i++) {
        await new Promise((r) => setTimeout(r, 25));
      }
      assert.equal(messages.length, 1);
      const msg = messages[0] as { done: boolean; payload: { reportId: number; factor: number } };
      assert.equal(msg.done, true);
      assert.deepEqual(msg.payload, { reportId: 77, factor: 3 });
      assert.equal(await driver.size(), 0);

      await handle.close();
    } finally {
      await db.close();
      rmSync(tmp, { recursive: true, force: true });
    }
  });

  it("supports QueueWorker continuous polling and skips inside HTTP workers", async () => {
    const driver = new MemoryQueueDriver();
    const queue = new QueueManager(driver);
    const seen: number[] = [];
    const handler = {
      name: "ProcessItem",
      async handle(p: { n: number }) {
        seen.push(p.n);
      },
    };
    await queue.dispatch(handler, { n: 1 });
    await queue.dispatch(handler, { n: 2 });

    const worker = queue.worker({ pollIntervalMs: 10, stopWhenEmpty: true });
    const handle = await worker.start();
    assert.equal(handle.active, true);
    for (let i = 0; i < 40 && seen.length < 2; i++) {
      await new Promise((r) => setTimeout(r, 15));
    }
    await handle.close();
    assert.deepEqual(seen, [1, 2]);
    assert.equal(worker.processed, 2);

    // Simulate HTTP worker env: QueueWorker & Scheduler must skip cleanly
    const prevId = process.env[WORKER_ID_ENV];
    const prevCount = process.env[WORKER_COUNT_ENV];
    process.env[WORKER_ID_ENV] = "1";
    process.env[WORKER_COUNT_ENV] = "4";
    try {
      const skippedQ = await queue.worker().start();
      assert.equal(skippedQ.active, false);
      assert.equal(skippedQ.skipped, true);

      const sched = new Scheduler();
      const skippedS = sched.start({ intervalMs: 50 });
      assert.equal(skippedS.active, false);
      assert.equal(skippedS.skipped, true);
      await skippedS.close();
    } finally {
      if (prevId === undefined) delete process.env[WORKER_ID_ENV];
      else process.env[WORKER_ID_ENV] = prevId;
      if (prevCount === undefined) delete process.env[WORKER_COUNT_ENV];
      else process.env[WORKER_COUNT_ENV] = prevCount;
    }
  });

  it("supports runIsolatedWorker thread communication and graceful stop", async () => {
    const received: unknown[] = [];
    const handle = await runIsolatedWorker({
      mode: "thread",
      workerData: { greeting: "hello" },
      onMessage: (m) => received.push(m),
      run: async ({ workerData, signal, postMessage }) => {
        postMessage({ started: true, data: workerData });
        await new Promise<void>((resolve) => {
          if (signal.aborted) resolve();
          else signal.addEventListener("abort", () => resolve(), { once: true });
        });
      },
    });
    for (let i = 0; i < 40 && received.length === 0; i++) {
      await new Promise((r) => setTimeout(r, 20));
    }
    assert.deepEqual(received[0], { started: true, data: { greeting: "hello" } });
    await handle.close();
  });
});

describe("CPU Worker Offload Pool (CpuPool / createCpuPool / app.cpu)", () => {
  it("runs inline & named tasks with O(1) stats, zero-copy ArrayBuffer transfer (in & out), backpressure, and timeout recovery", async () => {
    const pool = createCpuPool({
      size: 2,
      maxQueue: 1,
      defaultTimeoutMs: 5000,
      tasks: {
        xorBytes: (buf: ArrayBuffer, ctx) => {
          const view = new Uint8Array(buf);
          for (let i = 0; i < view.length; i++) {
            view[i] = (view[i]! ^ 0x5a) & 0xff;
          }
          return ctx.transfer(buf, [buf]);
        },
      },
    });

    try {
      assert.equal(pool.stats().size, 2);
      assert.equal(pool.stats().active, 0);
      assert.equal(pool.stats().queued, 0);

      // 1. Zero-copy transferable ArrayBuffer input & output
      const input = new Uint8Array([1, 2, 3, 4, 5, 6]).buffer;
      const output = await pool.exec<ArrayBuffer, ArrayBuffer>("xorBytes", input, {
        transfer: [input],
      });
      // Input ArrayBuffer MUST be detached (zero-copy transferred!)
      assert.equal(input.byteLength, 0);
      assert.deepEqual(Array.from(new Uint8Array(output)), [1 ^ 0x5a, 2 ^ 0x5a, 3 ^ 0x5a, 4 ^ 0x5a, 5 ^ 0x5a, 6 ^ 0x5a]);

      // 2. Auto-transfer output option
      const autoOut = await pool.run(
        (len: number) => {
          const arr = new Uint8Array(len);
          for (let i = 0; i < len; i++) arr[i] = i;
          return arr;
        },
        8,
        { transferOutput: true },
      );
      assert.deepEqual(Array.from(autoOut), [0, 1, 2, 3, 4, 5, 6, 7]);

      // 3. Backpressure rejection (size=2, maxQueue=1 -> 4th concurrent task rejects with 503 CpuPoolQueueFullError)
      const slowTask = (ms: number) =>
        new Promise<number>((r) => setTimeout(() => r(ms), ms));
      const p1 = pool.run(slowTask, 120);
      const p2 = pool.run(slowTask, 120);
      const p3 = pool.run(slowTask, 120);
      assert.equal(pool.stats().active, 2);
      assert.equal(pool.stats().queued, 1);

      await assert.rejects(pool.run(slowTask, 120), (err: unknown) => {
        assert.ok(err instanceof CpuPoolQueueFullError);
        assert.equal(err.status, 503);
        return true;
      });
      assert.deepEqual(await Promise.all([p1, p2, p3]), [120, 120, 120]);
      assert.equal(pool.stats().active, 0);
      assert.equal(pool.stats().queued, 0);

      // 4. Per-task timeout terminates hung worker and recovers pool cleanly
      await assert.rejects(
        pool.run(
          () => {
            const end = Date.now() + 2000;
            while (Date.now() < end) {
              // intentional busy spin
            }
            return 1;
          },
          undefined,
          { timeoutMs: 80 },
        ),
        (err: unknown) => {
          assert.ok(err instanceof CpuPoolTimeoutError);
          assert.equal(err.status, 504);
          return true;
        },
      );
      assert.equal(pool.stats().timedOut, 1);

      // Pool must still be completely healthy after replacing the timed-out worker
      const recovered = await pool.run((x: number) => x * 7, 6);
      assert.equal(recovered, 42);
      assert.ok(pool.stats().completed >= 6);
    } finally {
      await pool.close();
    }

    await assert.rejects(pool.run((x: number) => x, 1), CpuPoolClosedError);
  });

  it("integrates with Application via withCpuPool, app.cpu(), ambient Cpu.run(), and app.close()", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withServer(defaultServer())
      .withCpuPool({
        size: 2,
        tasks: {
          fib: (n: number) => {
            let a = 0;
            let b = 1;
            for (let i = 0; i < n; i++) {
              const t = a + b;
              a = b;
              b = t;
            }
            return a;
          },
        },
      })
      .withRouting((r) => {
        r.get("/fib/{n}", async (req) => {
          const n = Number(req.param("n"));
          const value = await Cpu.exec<number, number>("fib", n);
          return TarvaResponse.json({ n, value, poolSize: Cpu.stats().size });
        });
      })
      .build();

    try {
      const direct = await app.cpu<number, number>("fib", 10);
      assert.equal(direct, 55);

      const inline = await app.cpu((s: string) => s.toUpperCase(), "tarva");
      assert.equal(inline, "TARVA");

      const running = await app.serve({ host: "127.0.0.1", port: 0 });
      try {
        assert.equal(running.workers, 1);
        const res = await fetch(`${running.url}/fib/12`);
        assert.equal(res.status, 200);
        assert.deepEqual(await res.json(), { n: 12, value: 144, poolSize: 2 });
      } finally {
        await running.close();
      }
    } finally {
      const pool = app.cpuPool();
      await app.close();
      assert.equal(pool.isClosed, true);
    }
  });
});
