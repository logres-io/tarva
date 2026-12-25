import assert from "node:assert/strict";
import { spawn, type ChildProcess } from "node:child_process";
import { existsSync } from "node:fs";
import net from "node:net";
import { describe, it } from "node:test";
import { fixedClock } from "@tarvajs/core";
import { openSqlite } from "@tarvajs/runtime";
import {
  BroadcastManager,
  DatabaseNotificationChannel,
  FailoverMailer,
  LogMailer,
  MailFake,
  MailNotificationChannel,
  NotificationFake,
  NotificationManager,
  RedisBroadcaster,
  RedisCacheStore,
  RedisClient,
  RedisQueueDriver,
  RedisSessionStore,
  ResendMailer,
  S3Disk,
  SesMailer,
  SlackNotificationChannel,
  SmsNotificationChannel,
  SmtpMailer,
  SqsQueueDriver,
  presignAwsUrl,
  signAwsRequest,
} from "@tarvajs/async";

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
  const candidates = ["/opt/homebrew/bin/redis-server", "/usr/local/bin/redis-server", "/usr/bin/redis-server"];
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

  const deadline = Date.now() + 5000;
  while (Date.now() < deadline) {
    try {
      const probe = new RedisClient({ host: "127.0.0.1", port });
      const pong = await probe.ping();
      await probe.close();
      if (pong === "PONG") {
        return {
          port,
          async stop() {
            child.kill("SIGTERM");
            await new Promise((r) => setTimeout(r, 80));
          },
        };
      }
    } catch {
      await new Promise((r) => setTimeout(r, 50));
    }
  }
  child.kill("SIGKILL");
  return null;
}

describe("@tarvajs/async — Redis, AWS SigV4, S3/R2, SMTP/Resend/SES, Notifications, SQS", () => {
  it("runs RedisClient, RedisCacheStore, semaphores, RedisQueueDriver, RedisSessionStore, and RedisBroadcaster against live Redis", async (t) => {
    const redisSrv = await startTempRedis();
    if (!redisSrv) {
      t.skip("redis-server not installed in this environment");
      return;
    }

    const client = new RedisClient(`redis://127.0.0.1:${redisSrv.port}/0`);
    try {
      assert.equal(await client.ping(), "PONG");

      // RedisCacheStore + atomic Lua lock + atomic ZSET semaphore
      const cache = new RedisCacheStore(client, "test:");
      await cache.put("greeting", { hi: "tarva" }, 30);
      assert.deepEqual(await cache.get("greeting"), { hi: "tarva" });
      assert.equal(await cache.increment("hits", 2, 30), 2);
      assert.equal(await cache.increment("hits", 3), 5);

      const lock1 = await cache.acquireLock("billing", 10);
      assert.ok(lock1);
      assert.equal(await cache.acquireLock("billing", 10), undefined);
      assert.equal(await lock1.release(), true);
      const lock2 = await cache.acquireLock("billing", 10);
      assert.ok(lock2);
      await lock2.release();

      const p1 = await cache.acquireSemaphore("api-pool", 2, 10);
      const p2 = await cache.acquireSemaphore("api-pool", 2, 10);
      const p3 = await cache.acquireSemaphore("api-pool", 2, 10);
      assert.ok(p1);
      assert.ok(p2);
      assert.equal(p3, undefined);
      await p1.release();
      const p4 = await cache.acquireSemaphore("api-pool", 2, 10);
      assert.ok(p4);
      await p2.release();
      await p4.release();

      // RedisQueueDriver (ready + delayed promotion + failed retry)
      const q = new RedisQueueDriver(client, "qtest:");
      const now = Date.now();
      await q.push({
        id: "j1",
        queue: "default",
        jobName: "SendInvoice",
        payload: { invoiceId: 42 },
        context: { visible: {}, hidden: {} },
        attempts: 0,
        maxAttempts: 3,
        backoffSeconds: 0,
        availableAt: now - 10,
      });
      await q.push({
        id: "j2",
        queue: "default",
        jobName: "LaterJob",
        payload: { n: 2 },
        context: { visible: {}, hidden: {} },
        attempts: 0,
        maxAttempts: 3,
        backoffSeconds: 0,
        availableAt: now + 5000,
      });
      assert.equal(await q.size("default"), 2);
      const popped1 = await q.pop("default", now, 30_000);
      assert.equal(popped1?.id, "j1");
      assert.equal(popped1?.attempts, 1);
      // Still reserved in Redis until ack (survives crash!)
      assert.equal(await q.size("default"), 2);
      assert.equal(await q.pop("default", now, 30_000), undefined);
      await q.ack(popped1!);
      assert.equal(await q.size("default"), 1);

      const popped2 = await q.pop("default", now + 6000, 30_000);
      assert.equal(popped2?.id, "j2");
      assert.equal(popped2?.attempts, 1);

      // Lease expires -> Worker 2 reclaims; stale Worker 1 ack/release/fail are ignored
      const reclaimed2 = await q.pop("default", now + 36_000, 30_000);
      assert.equal(reclaimed2?.id, "j2");
      assert.equal(reclaimed2?.attempts, 2);
      await q.ack(popped2!);
      await q.release(popped2!, now + 36_000);
      await q.fail(popped2!, {
        id: "stale-f",
        queue: "default",
        jobName: "LaterJob",
        payload: { n: 2 },
        error: "stale",
        failedAt: new Date().toISOString(),
      });
      assert.equal(await q.size("default"), 1);
      assert.equal((await q.failedJobs()).length, 0);
      await q.ack(reclaimed2!);
      assert.equal(await q.size("default"), 0);

      await q.recordFailure({
        id: "f1",
        queue: "default",
        jobName: "BrokenJob",
        payload: { x: 1 },
        error: "boom",
        failedAt: new Date().toISOString(),
      });
      assert.equal((await q.failedJobs()).length, 1);
      assert.equal(await q.retryFailed("f1"), true);
      assert.equal((await q.failedJobs()).length, 0);
      const retried = await q.pop("default", Date.now() + 1000, 30_000);
      assert.equal(retried?.jobName, "BrokenJob");
      await q.ack(retried!);

      // RedisSessionStore
      const sessions = new RedisSessionStore(client, "sess:");

      // Logging out other devices, also when the client has a key prefix of its own
      const withPrefix = new RedisClient({ host: "127.0.0.1", port: redisSrv.port, keyPrefix: "app:" });
      try {
        for (const store of [sessions, new RedisSessionStore(withPrefix, "sess:")]) {
          const of = (userId: string) => ({ values: {}, flash: {}, csrfToken: "t", userId });
          for (const id of ["phone", "laptop", "tablet"]) await store.write(id, of("u1"), 60);
          await store.write("other", of("u2"), 60);
          assert.equal(await store.destroyOthers("laptop", "u1"), 2);
          assert.equal(await store.read("phone"), undefined);
          assert.equal(await store.read("tablet"), undefined);
          assert.ok(await store.read("laptop"));
          assert.ok(await store.read("other"));
          assert.equal(await store.destroyOthers("laptop", "u1"), 0);

          // A renewed session lasts longer, and can still be found by its user
          await store.write("short", of("u3"), 0.4);
          assert.equal(await store.touch("short", 60), true);
          await new Promise((resolve) => setTimeout(resolve, 600));
          assert.ok(await store.read("short"));
          assert.equal(await store.destroyOthers("another", "u3"), 1);
          assert.equal(await store.touch("short", 60), false);
        }
      } finally {
        await withPrefix.close();
      }

      await sessions.write("sid-1", { values: { userId: 7 }, flash: {}, csrfToken: "tok" }, 60);
      assert.deepEqual((await sessions.read("sid-1"))?.values, { userId: 7 });

      // Regression: RedisCacheStore.flush() must only delete cache keys, preserving session & queue keys
      await cache.put("flush-a", 1, 60);
      await cache.put("flush-b", 2, 60);
      await q.push({
        id: "j-keep",
        queue: "default",
        jobName: "KeepMe",
        payload: { ok: true },
        context: { visible: {}, hidden: {} },
        attempts: 0,
        maxAttempts: 3,
        backoffSeconds: 0,
        availableAt: Date.now() - 10,
      });
      await cache.flush();
      assert.equal(await cache.get("flush-a"), undefined);
      assert.equal(await cache.get("flush-b"), undefined);
      assert.equal(await cache.get("greeting"), undefined);
      // Session and queue keys in the same Redis DB must survive cache.flush()
      assert.deepEqual((await sessions.read("sid-1"))?.values, { userId: 7 });
      assert.equal(await q.size("default"), 1);
      const keptJob = await q.pop("default", Date.now(), 30_000);
      assert.equal(keptJob?.id, "j-keep");
      await q.ack(keptJob!);

      await sessions.destroy("sid-1");
      assert.equal(await sessions.read("sid-1"), undefined);

      // Also verify flush() respects RedisClient keyPrefix without double-prefixing
      const prefixedClient = new RedisClient({ host: "127.0.0.1", port: redisSrv.port, keyPrefix: "app:" });
      try {
        const prefixedCache = new RedisCacheStore(prefixedClient, "cache:");
        const prefixedSessions = new RedisSessionStore(prefixedClient, "sess:");
        await prefixedCache.put("p1", "val1", 60);
        await prefixedSessions.write("psid", { values: { ok: true }, flash: {}, csrfToken: "ptok" }, 60);
        await prefixedCache.flush();
        assert.equal(await prefixedCache.get("p1"), undefined);
        assert.deepEqual((await prefixedSessions.read("psid"))?.values, { ok: true });
      } finally {
        await prefixedClient.close();
      }

      // RedisBroadcaster live Pub/Sub
      const received: unknown[] = [];
      const broadcaster = new RedisBroadcaster(client, "bc:", new BroadcastManager());
      const sub = await broadcaster.subscribe("orders", (ev) => received.push(ev));
      await broadcaster.publish("orders", "OrderShipped", { orderId: 99 });
      await new Promise((r) => setTimeout(r, 80));
      await sub.unsubscribe();
      assert.equal(received.length, 1);
      assert.deepEqual(received[0], {
        channel: "orders",
        event: "OrderShipped",
        data: { orderId: 99 },
      });
    } finally {
      await client.close();
      await redisSrv.stop();
    }
  });

  it("signs AWS SigV4 requests/presigned URLs and runs S3Disk CRUD + ListObjectsV2 pagination", async () => {
    const creds = { accessKeyId: "AKIAEXAMPLE", secretAccessKey: "secret-key-123" };
    const signed = signAwsRequest({
      method: "GET",
      url: "https://my-bucket.s3.us-east-1.amazonaws.com/docs/hello.txt",
      service: "s3",
      region: "us-east-1",
      credentials: creds,
      now: new Date("2026-12-14T12:00:00Z"),
    });
    assert.ok(signed["authorization"]?.startsWith("AWS4-HMAC-SHA256 Credential=AKIAEXAMPLE/20261214/us-east-1/s3/aws4_request"));

    const objects = new Map<string, { body: Uint8Array; contentType: string }>();
    const fakeFetch: typeof fetch = async (input, init) => {
      const url = new URL(String(input));
      const method = (init?.method ?? "GET").toUpperCase();
      const auth = (init?.headers as Record<string, string>)["authorization"] ?? "";
      assert.ok(auth.startsWith("AWS4-HMAC-SHA256 "));

      const key = url.pathname.replace(/^\/my-bucket\/?/, "");
      if (method === "GET" && url.searchParams.get("list-type") === "2") {
        const prefix = url.searchParams.get("prefix") ?? "";
        const matching = Array.from(objects.keys()).filter((k) => k.startsWith(prefix)).sort();
        const xml = `<ListBucketResult><IsTruncated>false</IsTruncated>${matching
          .map((k) => `<Contents><Key>${k}</Key></Contents>`)
          .join("")}</ListBucketResult>`;
        return new Response(xml, { status: 200, headers: { "content-type": "application/xml" } });
      }
      if (method === "PUT") {
        const copySource = (init?.headers as Record<string, string>)["x-amz-copy-source"];
        if (copySource) {
          const srcKey = copySource.replace(/^\/my-bucket\//, "");
          const src = objects.get(srcKey);
          if (!src) return new Response("Not Found", { status: 404 });
          objects.set(key, { body: new Uint8Array(src.body), contentType: src.contentType });
          return new Response("<CopyObjectResult/>", { status: 200 });
        }
        const buf =
          typeof init?.body === "string"
            ? new TextEncoder().encode(init.body)
            : new Uint8Array(init?.body as ArrayBufferLike);
        objects.set(key, {
          body: buf,
          contentType: (init?.headers as Record<string, string>)["content-type"] ?? "application/octet-stream",
        });
        return new Response("", { status: 200, headers: { etag: '"abc123"' } });
      }
      if (method === "HEAD") {
        const item = objects.get(key);
        if (!item) return new Response(null, { status: 404 });
        return new Response(null, {
          status: 200,
          headers: { "content-length": String(item.body.length), "content-type": item.contentType, etag: '"abc123"' },
        });
      }
      if (method === "GET") {
        const item = objects.get(key);
        if (!item) return new Response("Not Found", { status: 404 });
        return new Response(Buffer.from(item.body), { status: 200 });
      }
      if (method === "DELETE") {
        return new Response(null, { status: objects.delete(key) ? 204 : 404 });
      }
      return new Response("Unsupported", { status: 405 });
    };

    const disk = new S3Disk({
      bucket: "my-bucket",
      region: "auto",
      endpoint: "https://r2.example.invalid",
      credentials: creds,
      fetchImpl: fakeFetch,
    });

    await disk.put("reports/q4.txt", "Revenue up 42%", "text/plain");
    assert.equal(await disk.exists("reports/q4.txt"), true);
    assert.equal(await disk.getText("reports/q4.txt"), "Revenue up 42%");
    assert.equal((await disk.metadata("reports/q4.txt"))?.size, 14);

    await disk.move("reports/q4.txt", "archive/q4.txt");
    assert.equal(await disk.exists("reports/q4.txt"), false);
    assert.deepEqual(await disk.files("archive/"), ["archive/q4.txt"]);

    const getUrl = disk.temporaryUrl("archive/q4.txt", 300);
    const putUrl = disk.temporaryUploadUrl("uploads/new.png", 600);
    assert.ok(getUrl.includes("X-Amz-Signature="));
    assert.ok(putUrl.includes("X-Amz-Expires=600"));
    assert.ok(presignAwsUrl({ method: "GET", url: "https://example.com/a", service: "s3", region: "us-east-1", credentials: creds, expiresSeconds: 60 }).includes("X-Amz-Algorithm=AWS4-HMAC-SHA256"));
  });

  it("delivers mail via SmtpMailer (real TCP), ResendMailer, SesMailer, FailoverMailer, and Notifications", async () => {
    // Minimal real TCP SMTP test server
    const smtpLog: string[] = [];
    const smtpPort = await findFreePort();
    const smtpServer = net.createServer((sock) => {
      sock.write("220 tarva-test.local ESMTP\r\n");
      let inData = false;
      let buf = "";
      sock.on("data", (chunk) => {
        buf += chunk.toString("utf8");
        while (buf.includes("\r\n")) {
          const idx = buf.indexOf("\r\n");
          const line = buf.slice(0, idx);
          buf = buf.slice(idx + 2);
          if (inData) {
            if (line === ".") {
              inData = false;
              sock.write("250 OK queued\r\n");
            } else {
              smtpLog.push(`DATA:${line}`);
            }
          } else {
            smtpLog.push(line);
            if (line.startsWith("EHLO")) sock.write("250-tarva-test.local\r\n250 AUTH PLAIN\r\n");
            else if (line.startsWith("AUTH PLAIN")) sock.write("235 Authenticated\r\n");
            else if (line.startsWith("MAIL FROM") || line.startsWith("RCPT TO")) sock.write("250 OK\r\n");
            else if (line === "DATA") {
              inData = true;
              sock.write("354 Go ahead\r\n");
            } else if (line === "QUIT") {
              sock.write("221 Bye\r\n");
              sock.end();
            }
          }
        }
      });
    });
    await new Promise<void>((r) => smtpServer.listen(smtpPort, "127.0.0.1", r));

    try {
      const smtpClock = fixedClock("2026-12-16T10:30:00Z");
      const smtp = new SmtpMailer({
        host: "127.0.0.1",
        port: smtpPort,
        username: "demo",
        password: "secret",
        defaultFrom: "hello@tarva.logres.io",
        clock: smtpClock,
      });
      await smtp.send({
        to: ["andrew@logres.io"],
        subject: "Welcome to Tarva",
        text: "Hello plain",
        html: "<p>Hello HTML</p>",
      });
      assert.ok(smtpLog.some((l) => l.startsWith("AUTH PLAIN ")));
      assert.ok(smtpLog.some((l) => l.includes("Subject: Welcome to Tarva")));
      assert.ok(smtpLog.some((l) => l.includes("Date: Wed, 16 Dec 2026 10:30:00 +0000")));
      assert.ok(smtpLog.some((l) => l.includes("<p>Hello HTML</p>")));
    } finally {
      await new Promise<void>((r) => smtpServer.close(() => r()));
    }

    // Resend & SES & Failover
    let resendCalled = false;
    const resend = new ResendMailer({
      apiKey: "re_test_123",
      defaultFrom: "no-reply@tarva.logres.io",
      fetchImpl: async (_url, init) => {
        resendCalled = true;
        assert.equal((init?.headers as Record<string, string>)["authorization"], "Bearer re_test_123");
        return new Response(JSON.stringify({ id: "em_1" }), { status: 200 });
      },
    });
    await resend.send({ to: ["u@example.com"], subject: "Hi", text: "Body" });
    assert.equal(resendCalled, true);

    let sesCalled = false;
    const ses = new SesMailer({
      region: "eu-west-1",
      credentials: { accessKeyId: "AKIA", secretAccessKey: "SEC" },
      defaultFrom: "no-reply@tarva.logres.io",
      fetchImpl: async (_url, init) => {
        sesCalled = true;
        assert.ok((init?.headers as Record<string, string>)["authorization"]?.startsWith("AWS4-HMAC-SHA256 "));
        return new Response(JSON.stringify({ MessageId: "m1" }), { status: 200 });
      },
    });
    await ses.send({ to: ["u@example.com"], subject: "SES", html: "<b>Hi</b>" });
    assert.equal(sesCalled, true);

    const logMailer = new LogMailer();
    const failover = new FailoverMailer([
      {
        async send() {
          throw new Error("primary down");
        },
      },
      logMailer,
    ]);
    await failover.send({ to: ["u@example.com"], subject: "Fallback" });
    assert.equal(logMailer.logged.length, 1);

    // Notifications across Mail, Slack, SMS, Database
    const db = await openSqlite(":memory:");
    const mailFake = new MailFake();
    const smsChannel = new SmsNotificationChannel();
    const dbChannel = new DatabaseNotificationChannel(db);
    await dbChannel.ensureTable();
    let slackBody = "";
    const slackChannel = new SlackNotificationChannel("https://hooks.slack.invalid/123", async (_u, init) => {
      slackBody = String(init?.body ?? "");
      return new Response("ok", { status: 200 });
    });

    const notify = new NotificationManager()
      .register(new MailNotificationChannel(mailFake))
      .register(slackChannel)
      .register(smsChannel)
      .register(dbChannel);

    await notify.send(
      { id: 7, email: "a@b.com", phone: "+447000000001" },
      {
        type: "InvoicePaid",
        via: () => ["mail", "slack", "sms", "database"],
        toMail: (n) => ({ to: [n.email!], subject: "Paid", text: "Thanks!" }),
        toSlack: () => ({ text: "Invoice paid!" }),
        toSms: (n) => ({ to: n.phone!, body: "Paid!" }),
        toDatabase: () => ({ amount: 9900 }),
      },
    );

    mailFake.assertSent((m) => m.subject === "Paid");
    assert.ok(slackBody.includes("Invoice paid!"));
    assert.equal(smsChannel.sent.length, 1);
    const dbNotifs = await db.table("tarva_notifications").where("notifiable_id", "7").get();
    assert.equal(dbNotifs.length, 1);

    const fake = new NotificationFake();
    await fake.send({ id: 7 }, { type: "Welcome", via: () => [] });
    fake.assertSentTo(7, "Welcome");
    await db.close();
  });

  it("pushes, pops, and inspects queue size with SqsQueueDriver over AWS SigV4", async () => {
    const messages: Array<{ Body: string; ReceiptHandle: string }> = [];
    const visibilityChanges: number[] = [];
    const sqs = new SqsQueueDriver({
      queueUrl: "https://sqs.us-east-1.amazonaws.com/123456789012/tarva-jobs",
      region: "us-east-1",
      credentials: { accessKeyId: "AKIA", secretAccessKey: "SECRET" },
      fetchImpl: async (_url, init) => {
        const headers = init?.headers as Record<string, string>;
        assert.ok(headers["authorization"]?.startsWith("AWS4-HMAC-SHA256 "));
        const target = headers["x-amz-target"];
        const payload = JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>;
        if (target === "AmazonSQS.SendMessage") {
          messages.push({ Body: String(payload["MessageBody"]), ReceiptHandle: `rh-${messages.length + 1}` });
          return new Response(JSON.stringify({ MessageId: "msg-1" }), { status: 200 });
        }
        if (target === "AmazonSQS.ReceiveMessage") {
          assert.equal(payload["WaitTimeSeconds"], 20);
          const next = messages[0];
          return new Response(JSON.stringify({ Messages: next ? [next] : [] }), { status: 200 });
        }
        if (target === "AmazonSQS.DeleteMessage") {
          messages.shift();
          return new Response("{}", { status: 200 });
        }
        if (target === "AmazonSQS.ChangeMessageVisibility") {
          visibilityChanges.push(Number(payload["VisibilityTimeout"]));
          return new Response("{}", { status: 200 });
        }
        if (target === "AmazonSQS.GetQueueAttributes") {
          return new Response(
            JSON.stringify({ Attributes: { ApproximateNumberOfMessages: String(messages.length) } }),
            { status: 200 },
          );
        }
        return new Response("Unknown", { status: 400 });
      },
    });

    await sqs.push({
      id: "sqs-1",
      queue: "default",
      jobName: "ProcessOrder",
      payload: { orderId: 10 },
      context: { visible: {}, hidden: {} },
      attempts: 0,
      maxAttempts: 3,
      backoffSeconds: 0,
      availableAt: Date.now(),
    });
    assert.equal(await sqs.size(), 1);
    const popped = await sqs.pop("default", Date.now());
    assert.equal(popped?.jobName, "ProcessOrder");
    // At-least-once: message is NOT deleted on pop() until ack()
    assert.equal(await sqs.size(), 1);
    await sqs.ack(popped!);
    assert.equal(await sqs.size(), 0);
    // Test release via ChangeMessageVisibility
    await sqs.push({
      id: "sqs-2",
      queue: "default",
      jobName: "RetryOrder",
      payload: { orderId: 11 },
      context: { visible: {}, hidden: {} },
      attempts: 0,
      maxAttempts: 3,
      backoffSeconds: 15,
      availableAt: Date.now(),
    });
    const popped2 = await sqs.pop("default", Date.now());
    await sqs.release(popped2!, Date.now() + 15_000);
    assert.equal(visibilityChanges.length, 1);
    assert.ok(visibilityChanges[0]! >= 14 && visibilityChanges[0]! <= 16);
  });
});
