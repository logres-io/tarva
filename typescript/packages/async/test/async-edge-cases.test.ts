import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { Application, Env, MutableClock } from "@tarvajs/core";
import {
  CronExpression,
  DatabaseCacheStore,
  DatabaseQueueDriver,
  EventBus,
  FailoverMailer,
  LocalDisk,
  MemoryCacheStore,
  MemoryDisk,
  MemoryQueueDriver,
  NotificationManager,
  ProcessRunner,
  QueueManager,
  S3Disk,
  SmtpMailer,
  type JobHandler,
  type Mailer,
  type StorageDisk,
} from "@tarvajs/async";
import { DB, DB_KEY, DatabaseManager } from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";

function startMockSmtpServer(opts?: { rejectRcptWith?: string }) {
  const receivedData: string[] = [];
  const receivedCommands: string[] = [];

  const server = net.createServer((socket) => {
    socket.write("220 mock.tarva.local ESMTP\r\n");
    let buf = "";
    let inData = false;
    let dataAccum = "";

    socket.on("data", (chunk) => {
      buf += chunk.toString("utf8");
      if (inData) {
        dataAccum += buf;
        buf = "";
        const endMarker = dataAccum.indexOf("\r\n.\r\n");
        if (endMarker >= 0) {
          receivedData.push(dataAccum.slice(0, endMarker));
          inData = false;
          buf = dataAccum.slice(endMarker + 5);
          dataAccum = "";
          socket.write("250 2.0.0 OK queued\r\n");
        }
        return;
      }

      let nl: number;
      while ((nl = buf.indexOf("\r\n")) >= 0) {
        const line = buf.slice(0, nl);
        buf = buf.slice(nl + 2);
        receivedCommands.push(line);

        if (line.startsWith("EHLO")) {
          socket.write("250-mock.tarva.local\r\n250 OK\r\n");
        } else if (line.startsWith("MAIL FROM:")) {
          socket.write("250 OK\r\n");
        } else if (line.startsWith("RCPT TO:")) {
          if (opts?.rejectRcptWith) {
            socket.write(`${opts.rejectRcptWith}\r\n`);
          } else {
            socket.write("250 OK\r\n");
          }
        } else if (line === "DATA") {
          inData = true;
          dataAccum = buf;
          buf = "";
          socket.write("354 End data with <CR><LF>.<CR><LF>\r\n");
          break;
        } else if (line === "QUIT") {
          socket.write("221 Bye\r\n");
          socket.end();
        } else {
          socket.write("250 OK\r\n");
        }
      }
    });
  });

  return new Promise<{
    port: number;
    receivedData: string[];
    receivedCommands: string[];
    close: () => Promise<void>;
  }>((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const addr = server.address() as net.AddressInfo;
      resolve({
        port: addr.port,
        receivedData,
        receivedCommands,
        close: () => new Promise<void>((res) => server.close(() => res())),
      });
    });
  });
}

describe("@tarvajs/async — Edge Cases (Cache, Queues, Events, Cron, Storage, Process, S3, SMTP)", () => {
  describe("MemoryCacheStore", () => {
    it("expires cached entries after TTL using MutableClock", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();
      const cache = new MemoryCacheStore();

      await app.call(async () => {
        await cache.put("session:flag", "on", 30);
        assert.equal(await cache.get("session:flag"), "on");

        clock.travel(29_000);
        assert.equal(await cache.has("session:flag"), true);

        clock.travel(1_000);
        assert.equal(await cache.get("session:flag"), undefined);
        assert.equal(await cache.has("session:flag"), false);
      });
    });

    it("preserves fixed-window TTL across repeated increment() calls", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();
      const cache = new MemoryCacheStore();

      await app.call(async () => {
        assert.equal(await cache.increment("rate:ip1", 1, 60), 1);
        clock.travel(40_000);
        assert.equal(await cache.increment("rate:ip1", 1, 60), 2);
        // 21s later = 61s from first increment -> window must expire (not reset at t=40s!)
        clock.travel(21_000);
        assert.equal(await cache.get("rate:ip1"), undefined);
        assert.equal(await cache.increment("rate:ip1", 1, 60), 1);
      });
    });

    it("caches computed value with remember() and recomputes only after expiry", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();
      const cache = new MemoryCacheStore();
      let calls = 0;

      await app.call(async () => {
        const v1 = await cache.remember("expensive", 10, () => ++calls);
        const v2 = await cache.remember("expensive", 10, () => ++calls);
        assert.equal(v1, 1);
        assert.equal(v2, 1);
        assert.equal(calls, 1);

        clock.travel(11_000);
        const v3 = await cache.remember("expensive", 10, () => ++calls);
        assert.equal(v3, 2);
      });
    });

    it("supports forget() and flush()", async () => {
      const cache = new MemoryCacheStore();
      await cache.put("a", 1);
      await cache.put("b", 2);
      assert.equal(await cache.forget("a"), true);
      assert.equal(await cache.forget("a"), false);
      assert.equal(await cache.get("a"), undefined);
      assert.equal(await cache.get("b"), 2);

      await cache.flush();
      assert.equal(await cache.get("b"), undefined);
    });

    it("reclaims an expired lock while rejecting release by the stale owner", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();
      const cache = new MemoryCacheStore();

      await app.call(async () => {
        const lock1 = await cache.acquireLock("job:sync", 30, "owner-1");
        assert.ok(lock1);
        assert.equal(await cache.acquireLock("job:sync", 30, "owner-2"), undefined);

        clock.travel(31_000);
        const lock2 = await cache.acquireLock("job:sync", 30, "owner-2");
        assert.ok(lock2);
        assert.equal(await lock1!.release(), false);
        assert.equal(await lock2!.release(), true);
      });
    });
  });

  describe("DatabaseCacheStore", () => {
    it("supports remember(), forget(), and flush() on SQLite", async () => {
      const db = await openSqlite(":memory:");
      try {
        const cache = new DatabaseCacheStore(db);
        await cache.ensureTables();
        let computed = 0;

        assert.equal(await cache.remember("k", 60, () => `v${++computed}`), "v1");
        assert.equal(await cache.remember("k", 60, () => `v${++computed}`), "v1");
        assert.equal(await cache.forget("k"), true);
        assert.equal(await cache.forget("k"), false);

        await cache.put("k2", "stay", 60);
        await cache.flush();
        assert.equal(await cache.get("k2"), undefined);
      } finally {
        await db.close();
      }
    });

    it("allows a new owner to take over an expired database lock", async () => {
      const db = await openSqlite(":memory:");
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      try {
        const cache = new DatabaseCacheStore(db);
        await cache.ensureTables();
        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withClock(clock)
          .build();

        await app.call(async () => {
          const lock1 = await cache.acquireLock("db:lock", 20, "worker-a");
          assert.ok(lock1);
          assert.equal(await cache.acquireLock("db:lock", 20, "worker-b"), undefined);

          clock.travel(25_000);
          const lock2 = await cache.acquireLock("db:lock", 20, "worker-b");
          assert.ok(lock2);
          assert.equal(await lock1!.release(), false);
          assert.equal(await lock2!.release(), true);
        });
      } finally {
        await db.close();
      }
    });
  });

  describe("Queues (MemoryQueueDriver & DatabaseQueueDriver)", () => {
    it("records a failure when an unregistered job is popped", async () => {
      const driver = new MemoryQueueDriver();
      const qm = new QueueManager(driver);
      await driver.push({
        id: "job-missing-1",
        queue: "default",
        jobName: "GhostJob",
        payload: { x: 1 },
        context: { visible: {}, hidden: {} },
        attempts: 0,
        maxAttempts: 3,
        backoffSeconds: 0,
        availableAt: 0,
      });

      assert.equal(await qm.workOnce("default"), true);
      const failed = await driver.failedJobs();
      assert.equal(failed.length, 1);
      assert.match(failed[0]!.error, /No handler registered for job "GhostJob"/);
    });

    it("halts remaining chain steps when an earlier step fails", async () => {
      const driver = new MemoryQueueDriver();
      const qm = new QueueManager(driver);
      const ran: string[] = [];

      const step1: JobHandler<unknown> = {
        name: "Step1",
        maxAttempts: 1,
        handle: () => {
          ran.push("step1");
        },
      };
      const step2: JobHandler<unknown> = {
        name: "Step2",
        maxAttempts: 1,
        handle: () => {
          ran.push("step2");
          throw new Error("step2-boom");
        },
      };
      const step3: JobHandler<unknown> = {
        name: "Step3",
        maxAttempts: 1,
        handle: () => {
          ran.push("step3");
        },
      };

      await qm.dispatchChain([
        { handler: step1, payload: {} },
        { handler: step2, payload: {} },
        { handler: step3, payload: {} },
      ]);
      await qm.drain("default");

      assert.deepEqual(ran, ["step1", "step2"]);
      const failed = await driver.failedJobs();
      assert.equal(failed.length, 1);
      assert.equal(failed[0]!.jobName, "Step2");
    });

    it("discards an AfterCommit job when the enclosing DB transaction rolls back", async () => {
      const db = await openSqlite(":memory:");
      try {
        const driver = new MemoryQueueDriver();
        const qm = new QueueManager(driver);
        const job: JobHandler<{ id: number }> = {
          name: "NotifyOrder",
          afterCommit: true,
          handle: () => {},
        };

        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withServices(DB_KEY, () => new DatabaseManager(db))
          .build();

        await app.call(async () => {
          await assert.rejects(
            () =>
              DB.transaction(async () => {
                await qm.dispatch(job, { id: 1 });
                throw new Error("rollback-tx");
              }),
            /rollback-tx/,
          );
          assert.equal(await driver.size(), 0);

          await DB.transaction(async () => {
            await qm.dispatch(job, { id: 2 });
          });
          assert.equal(await driver.size(), 1);
        });
      } finally {
        await db.close();
      }
    });

    it("reclaims a leased job after worker crash on both MemoryQueueDriver and DatabaseQueueDriver", async () => {
      const db = await openSqlite(":memory:");
      try {
        const dbDriver = new DatabaseQueueDriver(db);
        await dbDriver.ensureTables();
        const drivers = [new MemoryQueueDriver(), dbDriver];

        for (const driver of drivers) {
          await driver.push({
            id: "lease-job-1",
            queue: "default",
            jobName: "SlowJob",
            payload: {},
            context: { visible: {}, hidden: {} },
            attempts: 0,
            maxAttempts: 3,
            backoffSeconds: 0,
            availableAt: 1000,
          });

          const first = await driver.pop("default", 1000, 30_000);
          assert.equal(first?.attempts, 1);
          // Still leased at t=20_000
          assert.equal(await driver.pop("default", 20_000, 30_000), undefined);
          // Reclaimed after lease expiry at t=31_000
          const reclaimed = await driver.pop("default", 31_000, 30_000);
          assert.equal(reclaimed?.id, "lease-job-1");
          assert.equal(reclaimed?.attempts, 2);
        }
      } finally {
        await db.close();
      }
    });

    it("supports retryFailed() and flushFailed() on both MemoryQueueDriver and DatabaseQueueDriver", async () => {
      const db = await openSqlite(":memory:");
      try {
        const dbDriver = new DatabaseQueueDriver(db);
        await dbDriver.ensureTables();

        for (const driver of [new MemoryQueueDriver(), dbDriver]) {
          await driver.recordFailure({
            id: "fail-1",
            queue: "emails",
            jobName: "SendReceipt",
            payload: { orderId: 10 },
            error: "SMTP timeout",
            failedAt: "2026-06-01T12:00:00Z",
          });
          await driver.recordFailure({
            id: "fail-2",
            queue: "emails",
            jobName: "SendReceipt",
            payload: { orderId: 11 },
            error: "SMTP timeout",
            failedAt: "2026-06-01T12:01:00Z",
          });

          assert.equal(await driver.retryFailed("does-not-exist"), false);
          assert.equal(await driver.retryFailed("fail-1"), true);
          assert.equal(await driver.size("emails"), 1);
          assert.equal((await driver.failedJobs()).length, 1);

          const flushed = await driver.flushFailed();
          assert.equal(flushed, 1);
          assert.equal((await driver.failedJobs()).length, 0);
        }
      } finally {
        await db.close();
      }
    });
  });

  describe("EventBus", () => {
    it("discards afterCommit listener on transaction rollback and fires it after commit", async () => {
      const db = await openSqlite(":memory:");
      try {
        const events = new EventBus();
        const received: number[] = [];
        events.listen<number>("order.placed", (id) => {
          received.push(id);
        }, { afterCommit: true });

        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withServices(DB_KEY, () => new DatabaseManager(db))
          .build();

        await app.call(async () => {
          await assert.rejects(
            () =>
              DB.transaction(async () => {
                await events.dispatch("order.placed", 101);
                assert.deepEqual(received, []);
                throw new Error("tx-failed");
              }),
            /tx-failed/,
          );
          assert.deepEqual(received, []);

          await DB.transaction(async () => {
            await events.dispatch("order.placed", 202);
            assert.deepEqual(received, []); // still deferred inside tx
          });
          assert.deepEqual(received, [202]);
        });
      } finally {
        await db.close();
      }
    });
  });

  describe("CronExpression", () => {
    it("rejects invalid cron expression field counts and non-matching malformed tokens", () => {
      assert.throws(() => new CronExpression("* * *"), /Invalid 5-field cron expression/);
      assert.throws(() => new CronExpression("* * * * * *"), /Invalid 5-field cron expression/);
      assert.equal(new CronExpression("*/0 * * * *").isDue(new Date("2026-06-01T12:00:00Z")), false);
      assert.equal(new CronExpression("abc * * * *").isDue(new Date("2026-06-01T12:00:00Z")), false);
    });

    it("matches lists (1,15) and ranges (1-5)", () => {
      const expr = new CronExpression("1,15 9-17 * * 1-5");
      // 2026-06-01 is Monday (dow=1)
      assert.equal(expr.isDue(new Date("2026-06-01T09:01:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-01T17:15:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-01T18:15:00Z")), false);
      assert.equal(expr.isDue(new Date("2026-06-01T09:02:00Z")), false);
      // 2026-06-06 is Saturday (dow=6)
      assert.equal(expr.isDue(new Date("2026-06-06T09:01:00Z")), false);
    });

    it("matches step-from-offset expressions like 5/15", () => {
      const expr = new CronExpression("5/15 * * * *");
      assert.equal(expr.isDue(new Date("2026-06-01T12:00:00Z")), false);
      assert.equal(expr.isDue(new Date("2026-06-01T12:05:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-01T12:20:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-01T12:35:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-01T12:50:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-01T12:15:00Z")), false);
    });

    it("matches specific day-of-month and day-of-week constraints", () => {
      // 2026-06-15 is Monday (dom=15, month=6, dow=1)
      const expr = new CronExpression("0 0 15 6 1");
      assert.equal(expr.isDue(new Date("2026-06-15T00:00:00Z")), true);
      assert.equal(expr.isDue(new Date("2026-06-16T00:00:00Z")), false);
      assert.equal(expr.isDue(new Date("2026-07-15T00:00:00Z")), false);
    });
  });

  describe("StorageDisk (MemoryDisk & LocalDisk)", () => {
    it("MemoryDisk rejects path traversal and NUL bytes across all operations", async () => {
      const disk = new MemoryDisk();
      for (const bad of ["../escape.txt", "nested/../../escape.txt", "bad\0path.txt"]) {
        await assert.rejects(() => disk.put(bad, "x"), /Invalid disk path/);
        await assert.rejects(() => disk.get(bad), /Invalid disk path/);
        await assert.rejects(() => disk.exists(bad), /Invalid disk path/);
        await assert.rejects(() => disk.delete(bad), /Invalid disk path/);
      }
    });

    it("LocalDisk rejects path traversal and NUL bytes across put, get, exists, and delete", async () => {
      const tmp = await mkdtemp(path.join(os.tmpdir(), "tarva-disk-sec-"));
      try {
        const disk = new LocalDisk(tmp);
        for (const bad of ["../escape.txt", "nested/../../escape.txt", "bad\0path.txt"]) {
          await assert.rejects(() => disk.put(bad, "x"), /Invalid disk path|Path traversal/);
          await assert.rejects(() => disk.get(bad), /Invalid disk path|Path traversal/);
          await assert.rejects(() => disk.exists(bad), /Invalid disk path|Path traversal/);
          await assert.rejects(() => disk.delete(bad), /Invalid disk path|Path traversal/);
        }
      } finally {
        await rm(tmp, { recursive: true, force: true });
      }
    });

    it("returns undefined for missing files on both MemoryDisk and LocalDisk", async () => {
      const tmp = await mkdtemp(path.join(os.tmpdir(), "tarva-disk-miss-"));
      try {
        const disks: StorageDisk[] = [new MemoryDisk(), new LocalDisk(tmp)];
        for (const disk of disks) {
          assert.equal(await disk.get("does/not/exist.txt"), undefined);
          assert.equal(await disk.getText("does/not/exist.txt"), undefined);
          assert.equal(await disk.exists("does/not/exist.txt"), false);
        }
      } finally {
        await rm(tmp, { recursive: true, force: true });
      }
    });

    it("supports copy, move, files, directories, and deleteDirectory identically on MemoryDisk and LocalDisk", async () => {
      const tmp = await mkdtemp(path.join(os.tmpdir(), "tarva-disk-ops-"));
      try {
        const disks: StorageDisk[] = [new MemoryDisk(), new LocalDisk(tmp)];
        for (const disk of disks) {
          await disk.put("a/one.txt", "hello");
          await disk.copy("a/one.txt", "a/sub/two.txt");
          await disk.move("a/one.txt", "b/moved.txt");

          assert.equal(await disk.exists("a/one.txt"), false);
          assert.equal(await disk.getText("a/sub/two.txt"), "hello");
          assert.equal(await disk.getText("b/moved.txt"), "hello");
          assert.deepEqual(await disk.files(), ["a/sub/two.txt", "b/moved.txt"]);
          assert.deepEqual(await disk.directories(), ["a", "a/sub", "b"]);

          assert.equal(await disk.deleteDirectory("a"), true);
          assert.deepEqual(await disk.files(), ["b/moved.txt"]);
          assert.equal(await disk.deleteDirectory("missing-dir"), false);
        }
      } finally {
        await rm(tmp, { recursive: true, force: true });
      }
    });
  });

  describe("ProcessRunner", () => {
    it("executes a real command and captures stdout and zero exit code", async () => {
      const runner = new ProcessRunner();
      const res = await runner.run("echo", ["hello-tarva"]);
      assert.equal(res.exitCode, 0);
      assert.equal(res.stdout.trim(), "hello-tarva");
      assert.equal(res.stderr, "");
    });

    it("captures stderr and non-zero exit code from failing commands", async () => {
      const runner = new ProcessRunner();
      const res = await runner.run("sh", ["-c", "echo out-line; echo err-line >&2; exit 7"]);
      assert.equal(res.exitCode, 7);
      assert.equal(res.stdout.trim(), "out-line");
      assert.equal(res.stderr.trim(), "err-line");
    });
  });

  describe("S3Disk", () => {
    const creds = { accessKeyId: "AKIA_TEST", secretAccessKey: "SECRET_TEST" };

    it("follows multi-page ListObjectsV2 pagination and decodes XML entities", async () => {
      const seenUrls: string[] = [];
      const fetchImpl: typeof fetch = async (input) => {
        const url = String(input);
        seenUrls.push(url);
        if (!url.includes("continuation-token=tok-page-2")) {
          return new Response(
            `<?xml version="1.0" encoding="UTF-8"?>
            <ListBucketResult>
              <IsTruncated>true</IsTruncated>
              <NextContinuationToken>tok-page-2</NextContinuationToken>
              <Contents><Key>reports/q1&amp;q2.csv</Key></Contents>
              <Contents><Key>reports/&lt;draft&gt;.txt</Key></Contents>
            </ListBucketResult>`,
            { status: 200 },
          );
        }
        return new Response(
          `<?xml version="1.0" encoding="UTF-8"?>
          <ListBucketResult>
            <IsTruncated>false</IsTruncated>
            <Contents><Key>reports/bob&apos;s &quot;final&quot;.pdf</Key></Contents>
          </ListBucketResult>`,
          { status: 200 },
        );
      };

      const s3 = new S3Disk({
        bucket: "tarva-bucket",
        region: "us-east-1",
        credentials: creds,
        endpoint: "https://r2.example.test",
        fetchImpl,
      });

      const keys = await s3.files("reports");
      assert.equal(seenUrls.length, 2);
      assert.deepEqual(keys, [
        "reports/q1&q2.csv",
        "reports/<draft>.txt",
        'reports/bob\'s "final".pdf',
      ]);
    });

    it("handles HTTP 404 responses cleanly for get, exists, metadata, and delete", async () => {
      const fetchImpl: typeof fetch = async () => new Response("Not Found", { status: 404 });
      const s3 = new S3Disk({
        bucket: "tarva-bucket",
        region: "us-east-1",
        credentials: creds,
        fetchImpl,
      });

      assert.equal(await s3.get("missing.bin"), undefined);
      assert.equal(await s3.exists("missing.bin"), false);
      assert.equal(await s3.metadata("missing.bin"), undefined);
      assert.equal(await s3.delete("missing.bin"), false);
    });
  });

  describe("SmtpMailer, FailoverMailer, and NotificationManager", () => {
    it("SmtpMailer dot-stuffs leading periods and sanitizes CRLF header injection over real TCP", async () => {
      const srv = await startMockSmtpServer();
      try {
        const mailer = new SmtpMailer({
          host: "127.0.0.1",
          port: srv.port,
          defaultFrom: "sender@tarva.local",
        });

        const injected = "evil@tarva.local\r\nBcc: attacker@evil.test";
        await assert.rejects(mailer.send({ from: injected, to: ["user@tarva.local"], subject: "s" }), /Invalid email/);
        await mailer.send({
          from: "Evil\r\nBcc: attacker@evil.test <evil@tarva.local>",
          to: ["user@tarva.local"],
          subject: "Hello\r\nX-Injected: pwned",
          text: "Line 1\n.DotLine\n..\nDone",
        });

        assert.equal(srv.receivedData.length, 1);
        const raw = srv.receivedData[0]!;
        assert.ok(raw.includes("Subject: Hello X-Injected: pwned\r\n"));
        assert.ok(!raw.includes("\r\nX-Injected:"));
        assert.ok(!raw.includes("\r\nBcc: attacker@evil.test"));
        assert.ok(raw.includes("\r\n..DotLine\r\n...\r\nDone"));
      } finally {
        await srv.close();
      }
    });

    it("SmtpMailer rejects when SMTP server responds with 5xx error", async () => {
      const srv = await startMockSmtpServer({ rejectRcptWith: "550 5.1.1 User unknown" });
      try {
        const mailer = new SmtpMailer({ host: "127.0.0.1", port: srv.port });
        await assert.rejects(
          () =>
            mailer.send({
              to: ["ghost@tarva.local"],
              subject: "Test",
              text: "Hello",
            }),
          /SMTP error \(550\)/,
        );
      } finally {
        await srv.close();
      }
    });

    it("FailoverMailer throws the last error when all mailers fail and rejects empty mailer lists", async () => {
      assert.throws(() => new FailoverMailer([]), /at least one mailer/);

      const m1: Mailer = {
        send: async () => {
          throw new Error("primary down");
        },
      };
      const m2: Mailer = {
        send: async () => {
          throw new Error("secondary down");
        },
      };
      const failover = new FailoverMailer([m1, m2]);

      await assert.rejects(
        () => failover.send({ to: ["a@b.test"], subject: "Hi", text: "Body" }),
        /secondary down/,
      );
    });

    it("NotificationManager throws when dispatching to an unregistered channel", async () => {
      const notifications = new NotificationManager();
      await assert.rejects(
        () =>
          notifications.send(
            { id: "u1", email: "u1@example.test" },
            {
              type: "invoice.overdue",
              via: () => ["carrier-pigeon"],
            },
          ),
        /Notification channel "carrier-pigeon" is not registered/,
      );
    });
  });
});
