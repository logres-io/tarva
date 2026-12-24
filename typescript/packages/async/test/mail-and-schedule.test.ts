import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import net from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, it } from "node:test";
import tls from "node:tls";
import {
  LogMailer,
  MemoryCacheStore,
  MemoryQueueDriver,
  PendingMail,
  QueueManager,
  ResendMailer,
  Scheduler,
  SesMailer,
  SmtpMailer,
  registerQueuedMail,
  type MailMessage,
} from "@tarvajs/async";

interface FakeSmtp {
  readonly port: number;
  readonly commands: string[];
  data: string;
  close(): Promise<void>;
}

/** An SMTP server that answers each command with `reply`, or 250. */
async function smtpServer(
  reply: (command: string, socket: net.Socket) => string | undefined = () => undefined,
  cert?: { key: Buffer; cert: Buffer },
): Promise<FakeSmtp> {
  const sockets = new Set<net.Socket>();
  const state = { commands: [] as string[], data: "" };
  const serve = (socket: net.Socket) => {
    let buffer = "";
    let inData = false;
    socket.on("error", () => {});
    socket.on("data", (chunk) => {
      buffer += chunk.toString();
      for (let end = buffer.indexOf("\r\n"); end >= 0; end = buffer.indexOf("\r\n")) {
        const line = buffer.slice(0, end);
        buffer = buffer.slice(end + 2);
        if (inData) {
          if (line === ".") {
            inData = false;
            socket.write("250 stored\r\n");
          } else state.data += `${line.replace(/^\.\./, ".")}\r\n`;
          continue;
        }
        state.commands.push(line);
        const answer = reply(line, socket);
        if (answer === "") continue;
        if (line === "STARTTLS" && cert) {
          socket.removeAllListeners("data");
          socket.write("220 go\r\n");
          serve(new tls.TLSSocket(socket, { isServer: true, ...cert }));
          return;
        }
        inData = line === "DATA" && !answer;
        socket.write(`${answer ?? (inData ? "354 go" : line.startsWith("AUTH") ? "235 ok" : "250 ok")}\r\n`);
      }
    });
  };
  const server = net.createServer((socket) => {
    sockets.add(socket);
    socket.write("220 ready\r\n");
    serve(socket);
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  return Object.assign(state, {
    port: (server.address() as net.AddressInfo).port,
    close: () => {
      for (const socket of sockets) socket.destroy();
      return new Promise<void>((resolve) => server.close(() => resolve()));
    },
  });
}

const invoice: MailMessage = {
  from: "Müller & Co <billing@example.com>",
  to: ['"Lovelace, Ada" <ada@example.com>'],
  bcc: ["archive@example.com"],
  subject: "Ihre Rechnung für März: 42 € – vielen Dank für Ihren Einkauf bei uns",
  text: "Grüße",
  html: "<p>Hello</p>",
  attachments: [
    { filename: "Rechnung März.pdf", content: new Uint8Array([0, 255, 13, 10, 46]), contentType: "application/pdf" },
    { filename: "note.txt", content: "plain" },
  ],
};

const decodeWords = (header: string) =>
  header
    .replace(/\?=\r\n =\?/g, "?==?")
    .replace(/=\?UTF-8\?B\?([^?]*)\?=/g, (_, text: string) => Buffer.from(text, "base64").toString());

describe("mail", () => {
  it("sends names, other alphabets and attachments over SMTP", async () => {
    const server = await smtpServer();
    try {
      await new SmtpMailer({ host: "127.0.0.1", port: server.port }).send(invoice);
      assert.ok(server.commands.includes("MAIL FROM:<billing@example.com>"));
      assert.ok(server.commands.includes("RCPT TO:<ada@example.com>"));
      assert.ok(server.commands.includes("RCPT TO:<archive@example.com>"));
      const { data } = server;
      assert.match(data, /^[\x00-\x7f]*$/, "only ASCII is sent");
      assert.ok(data.split("\r\n").every((line) => line.length <= 100), "no long lines");
      assert.ok(!data.includes("archive@example.com"));
      const headers = decodeWords(data.slice(0, data.indexOf("\r\n\r\n")));
      assert.ok(headers.includes("From: Müller & Co <billing@example.com>"));
      assert.ok(headers.includes('To: "Lovelace, Ada" <ada@example.com>'));
      assert.ok(headers.includes(`Subject: ${invoice.subject}`));
      assert.match(headers, /Message-ID: <[^>]+@example\.com>/);
      assert.match(headers, /Content-Type: multipart\/mixed/);
      assert.ok(data.includes("filename*=UTF-8''Rechnung%20M%C3%A4rz.pdf"));
      assert.ok(data.includes(Buffer.from([0, 255, 13, 10, 46]).toString("base64")));
      assert.ok(data.includes(Buffer.from("Grüße").toString("base64")));
    } finally {
      await server.close();
    }
  });

  it("sends attachments through Resend and SES", async () => {
    const bodies: Record<string, any>[] = [];
    const fetchImpl = (async (_url: string, init: RequestInit) => {
      bodies.push(JSON.parse(String(init.body)));
      return Response.json({});
    }) as unknown as typeof fetch;
    await new ResendMailer({ apiKey: "k", defaultFrom: "a@b.c", fetchImpl }).send(invoice);
    assert.deepEqual(bodies[0]!["attachments"][1], {
      filename: "note.txt",
      content: Buffer.from("plain").toString("base64"),
      content_type: "application/octet-stream",
    });
    const ses = new SesMailer({
      region: "eu-west-1",
      credentials: { accessKeyId: "a", secretAccessKey: "b" },
      defaultFrom: "a@b.c",
      fetchImpl,
    });
    await ses.send(invoice);
    const raw = Buffer.from(bodies[1]!["Content"].Raw.Data, "base64").toString();
    assert.ok(raw.includes('filename="note.txt"'));
    await ses.send({ to: ["a@b.c"], subject: "s", text: "t" });
    assert.equal(bodies[2]!["Content"].Simple.Body.Text.Data, "t");
  });

  it("fails when the server hangs up or stays silent, and not after it took the message", async () => {
    const message = { to: ["a@b.c"], subject: "s", text: "t" };
    const hangsUp = await smtpServer((command, socket) => {
      if (!command.startsWith("RCPT")) return undefined;
      socket.destroy();
      return "";
    });
    const silent = await smtpServer((command) => (command.startsWith("RCPT") ? "" : undefined));
    const rude = await smtpServer((command, socket) => {
      if (command !== "QUIT") return undefined;
      socket.destroy();
      return "";
    });
    try {
      const mailer = (server: FakeSmtp) => new SmtpMailer({ host: "127.0.0.1", port: server.port, timeoutMs: 100 });
      await assert.rejects(mailer(hangsUp).send(message), /closed the connection|ECONNRESET/);
      await assert.rejects(mailer(silent).send(message), /did not answer for 100 ms/);
      await mailer(rude).send(message);
      assert.match(rude.data, /Subject: s/);
    } finally {
      await Promise.all([hangsUp, silent, rude].map((server) => server.close()));
    }
  });

  it("does not log in when the certificate after STARTTLS is not trusted", async (t) => {
    const dir = mkdtempSync(join(tmpdir(), "tarva-smtp-"));
    try {
      const [key, crt] = [join(dir, "key.pem"), join(dir, "cert.pem")];
      try {
        const args = "req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost".split(" ");
        execFileSync("openssl", [...args, "-keyout", key, "-out", crt], { stdio: "ignore" });
      } catch {
        t.skip?.("openssl is not installed");
        return;
      }
      const server = await smtpServer(undefined, { key: readFileSync(key), cert: readFileSync(crt) });
      try {
        const mailer = new SmtpMailer({ host: "localhost", port: server.port, starttls: true, username: "u", password: "p" });
        await assert.rejects(mailer.send({ to: ["a@b.c"], subject: "s", text: "t" }), /certificate|self.signed/i);
        assert.deepEqual(server.commands, ["EHLO localhost", "STARTTLS"]);
      } finally {
        await server.close();
      }
    } finally {
      rmSync(dir, { recursive: true });
    }
  });

  it("lets a separate worker send queued mail", async () => {
    const driver = new MemoryQueueDriver();
    await new PendingMail(new LogMailer(), { queue: new QueueManager(driver) })
      .to("a@b.c")
      .subject("hello")
      .text("t")
      .queue();
    const mailer = new LogMailer();
    const worker = new QueueManager(driver);
    registerQueuedMail(worker, mailer);
    await worker.drain();
    assert.equal(mailer.logged[0]!.subject, "hello");
  });
});

describe("scheduler", () => {
  it("runs the other tasks when some fail, and then reports the errors", async () => {
    const ran: string[] = [];
    const scheduler = new Scheduler();
    const fail = (name: string) => () => {
      throw new Error(name);
    };
    scheduler.task("one", fail("one")).everyMinute();
    scheduler.task("two", () => void ran.push("two")).everyMinute();
    await assert.rejects(scheduler.runDue(), /^Error: one$/);
    assert.deepEqual(ran, ["two"]);
    scheduler.task("three", fail("three")).everyMinute();
    await assert.rejects(scheduler.runDue(), (error: AggregateError) => error.errors.length === 2);
  });

  it("keeps a task from overlapping with and without a cache", async () => {
    for (const cache of [undefined, new MemoryCacheStore()]) {
      let runs = 0;
      const scheduler = new Scheduler(cache);
      scheduler
        .task("slow", async () => {
          runs++;
          await new Promise((resolve) => setTimeout(resolve, 20));
        })
        .everyMinute()
        .withoutOverlapping();
      await Promise.all([scheduler.runDue(), scheduler.runDue()]);
      assert.equal(runs, 1);
      await scheduler.runDue();
      assert.equal(runs, 2);
    }
  });

  it("has the frequencies of the Java scheduler", () => {
    const task = () => new Scheduler().task("t", () => {});
    const due = (t: ReturnType<typeof task>, at: string) => t.isDue(new Date(`2026-${at}:00Z`));
    assert.ok(due(task().everyTwoMinutes(), "01-01T00:04") && !due(task().everyTwoMinutes(), "01-01T00:05"));
    assert.equal(task().everyThreeMinutes().expression, "*/3 * * * *");
    assert.equal(task().everyFourMinutes().expression, "*/4 * * * *");
    assert.ok(due(task().hourlyAt(17), "01-01T05:17") && !due(task().hourlyAt(17), "01-01T05:00"));
    assert.ok(due(task().everyTwoHours(), "01-01T04:00") && !due(task().everyTwoHours(), "01-01T05:00"));
    assert.equal(task().everyThreeHours().expression, "0 */3 * * *");
    assert.equal(task().everyFourHours().expression, "0 */4 * * *");
    assert.equal(task().everySixHours().expression, "0 */6 * * *");
    assert.equal(task().dailyAt("08:30").expression, "30 8 * * *");
    assert.ok(due(task().twiceDaily(1, 13), "01-01T13:00") && !due(task().twiceDaily(1, 13), "01-01T12:00"));
    assert.ok(due(task().monthlyOn(15, 9), "03-15T09:00") && !due(task().monthlyOn(15, 9), "03-14T09:00"));
    assert.ok(due(task().quarterly(), "04-01T00:00") && !due(task().quarterly(), "05-01T00:00"));
    assert.ok(due(task().yearly(), "01-01T00:00") && !due(task().yearly(), "04-01T00:00"));
  });

  it("ticks at the start of each minute, also while a task is still running", async () => {
    const realNow = Date.now;
    const start = realNow();
    // Time runs 2000 times as fast: a minute takes 30 ms.
    Date.now = () => Date.UTC(2026, 0, 1, 10, 0, 30) + (realNow() - start) * 2000;
    const realTimeout = globalThis.setTimeout;
    globalThis.setTimeout = ((fn: () => void, ms: number) => realTimeout(fn, ms / 2000)) as typeof setTimeout;
    const minutes: string[] = [];
    let finish!: () => void;
    try {
      const ac = new AbortController();
      const done = new Scheduler().everyMinute((minute) => {
        minutes.push(minute.toISOString());
        if (minutes.length === 3) ac.abort();
        return minutes.length === 1 ? new Promise((resolve) => (finish = resolve)) : Promise.resolve();
      }, ac.signal);
      await new Promise((resolve) => ac.signal.addEventListener("abort", resolve));
      finish();
      await done;
    } finally {
      Date.now = realNow;
      globalThis.setTimeout = realTimeout;
    }
    assert.equal(minutes[0], "2026-01-01T10:01:00.000Z");
    assert.ok(minutes.every((minute) => minute.endsWith(":00.000Z")));
    assert.equal(new Set(minutes).size, 3);
  });
});
