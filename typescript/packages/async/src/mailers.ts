import { randomUUID } from "node:crypto";
import net from "node:net";
import tls from "node:tls";
import { Current, SystemClock, type Clock } from "@tarva/core";
import { Schema, type Database } from "@tarva/database";
import { signAwsRequest, type AwsCredentials } from "./aws-sigv4.js";
import type { MailMessage, Mailer } from "./storage-mail.js";

export interface SmtpMailerOptions {
  readonly host: string;
  readonly port?: number;
  readonly secure?: boolean;
  readonly starttls?: boolean;
  readonly username?: string;
  readonly password?: string;
  readonly defaultFrom?: string;
  readonly ehloDomain?: string;
  readonly clock?: Clock;
}

function sanitizeHeader(v: string): string {
  return v.replace(/[\r\n]+/g, " ").trim();
}

function formatRfc5322(msg: MailMessage, defaultFrom: string, now: Date): string {
  const from = sanitizeHeader(msg.from ?? defaultFrom);
  const to = msg.to.map(sanitizeHeader).join(", ");
  const headers: string[] = [
    `From: ${from}`,
    `To: ${to}`,
    `Subject: ${sanitizeHeader(msg.subject)}`,
    `Date: ${now.toUTCString()}`,
    `Message-ID: <${randomUUID()}@tarva.local>`,
    "MIME-Version: 1.0",
  ];
  if (msg.cc && msg.cc.length > 0) {
    headers.push(`Cc: ${msg.cc.map(sanitizeHeader).join(", ")}`);
  }

  let body: string;
  if (msg.html && msg.text) {
    const boundary = `tarva_${randomUUID().replace(/-/g, "")}`;
    headers.push(`Content-Type: multipart/alternative; boundary="${boundary}"`);
    body =
      `--${boundary}\r\n` +
      `Content-Type: text/plain; charset="utf-8"\r\n\r\n` +
      `${msg.text}\r\n` +
      `--${boundary}\r\n` +
      `Content-Type: text/html; charset="utf-8"\r\n\r\n` +
      `${msg.html}\r\n` +
      `--${boundary}--`;
  } else if (msg.html) {
    headers.push('Content-Type: text/html; charset="utf-8"');
    body = msg.html;
  } else {
    headers.push('Content-Type: text/plain; charset="utf-8"');
    body = msg.text ?? "";
  }

  // RFC 5321 dot-stuffing
  const stuffed = body.replace(/\r?\n/g, "\r\n").replace(/^\./gm, "..");
  return `${headers.join("\r\n")}\r\n\r\n${stuffed}\r\n.`;
}

/**
 * Zero-dependency pure-TypeScript SMTP client (`EHLO`, `STARTTLS`, `AUTH PLAIN`, `DATA`).
 */
export class SmtpMailer implements Mailer {
  private readonly clock?: Clock;

  constructor(private readonly opts: SmtpMailerOptions, clock?: Clock) {
    this.clock = clock ?? opts.clock;
  }

  async send(message: MailMessage): Promise<void> {
    const port = this.opts.port ?? (this.opts.secure ? 465 : 587);
    const defaultFrom = this.opts.defaultFrom ?? "noreply@tarva.local";
    const from = message.from ?? defaultFrom;
    const ehlo = this.opts.ehloDomain ?? "localhost";

    let sock: net.Socket | tls.TLSSocket = await new Promise((resolve, reject) => {
      const s = this.opts.secure
        ? tls.connect({ host: this.opts.host, port, servername: this.opts.host })
        : net.createConnection({ host: this.opts.host, port });
      s.once("error", reject);
      s.once(this.opts.secure ? "secureConnect" : "connect", () => {
        s.off("error", reject);
        resolve(s);
      });
    });

    let buffer = "";
    const readResponse = (): Promise<{ code: number; lines: string[] }> =>
      new Promise((resolve, reject) => {
        const tryRead = () => {
          const lines = buffer.split("\r\n");
          for (let i = 0; i < lines.length - 1; i++) {
            const line = lines[i]!;
            if (/^\d{3} /.test(line)) {
              const collected = lines.slice(0, i + 1);
              buffer = lines.slice(i + 1).join("\r\n");
              cleanup();
              resolve({ code: Number.parseInt(line.slice(0, 3), 10), lines: collected });
              return true;
            }
          }
          return false;
        };
        const onData = (chunk: Buffer) => {
          buffer += chunk.toString("utf8");
          tryRead();
        };
        const onError = (err: Error) => {
          cleanup();
          reject(err);
        };
        const cleanup = () => {
          sock.off("data", onData);
          sock.off("error", onError);
        };
        if (tryRead()) return;
        sock.on("data", onData);
        sock.once("error", onError);
      });

    const expect = async (cmd: string | null, expectedCodes: number[]): Promise<void> => {
      if (cmd !== null) {
        sock.write(`${cmd}\r\n`);
      }
      const res = await readResponse();
      if (!expectedCodes.includes(res.code)) {
        throw new Error(`SMTP error (${res.code}): ${res.lines.join(" | ")}`);
      }
    };

    try {
      await expect(null, [220]);
      await expect(`EHLO ${ehlo}`, [250]);

      if (!this.opts.secure && this.opts.starttls) {
        await expect("STARTTLS", [220]);
        sock = await new Promise<tls.TLSSocket>((resolve, reject) => {
          const upgraded = tls.connect({ socket: sock, servername: this.opts.host });
          upgraded.once("error", reject);
          upgraded.once("secureConnect", () => {
            upgraded.off("error", reject);
            resolve(upgraded);
          });
        });
        buffer = "";
        await expect(`EHLO ${ehlo}`, [250]);
      }

      if (this.opts.username && this.opts.password) {
        const token = Buffer.from(`\0${this.opts.username}\0${this.opts.password}`, "utf8").toString(
          "base64",
        );
        await expect(`AUTH PLAIN ${token}`, [235]);
      }

      await expect(`MAIL FROM:<${sanitizeHeader(from)}>`, [250]);
      for (const rcpt of [...message.to, ...(message.cc ?? [])]) {
        await expect(`RCPT TO:<${sanitizeHeader(rcpt)}>`, [250, 251]);
      }
      const activeClock =
        this.clock ?? (Current.hasApp() ? Current.app().clock : SystemClock);
      await expect("DATA", [354]);
      await expect(formatRfc5322(message, defaultFrom, activeClock.now()), [250]);
      await expect("QUIT", [221, 250]);
    } finally {
      sock.destroy();
    }
  }
}

export interface ResendMailerOptions {
  readonly apiKey: string;
  readonly defaultFrom: string;
  readonly endpoint?: string;
  readonly fetchImpl?: typeof fetch;
}

/** Resend HTTP API mailer (`POST https://api.resend.com/emails`). */
export class ResendMailer implements Mailer {
  private readonly fetchFn: typeof fetch;

  constructor(private readonly opts: ResendMailerOptions) {
    this.fetchFn = opts.fetchImpl ?? globalThis.fetch.bind(globalThis);
  }

  async send(message: MailMessage): Promise<void> {
    const url = this.opts.endpoint ?? "https://api.resend.com/emails";
    const res = await this.fetchFn(url, {
      method: "POST",
      headers: {
        authorization: `Bearer ${this.opts.apiKey}`,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        from: message.from ?? this.opts.defaultFrom,
        to: message.to,
        cc: message.cc,
        subject: message.subject,
        html: message.html,
        text: message.text,
      }),
    });
    if (!res.ok) {
      throw new Error(`Resend API error (${res.status}): ${await res.text()}`);
    }
  }
}

export interface SesMailerOptions {
  readonly region: string;
  readonly credentials: AwsCredentials;
  readonly defaultFrom: string;
  readonly endpoint?: string;
  readonly fetchImpl?: typeof fetch;
}

/** Amazon SES v2 mailer signed with pure-TypeScript AWS SigV4. */
export class SesMailer implements Mailer {
  private readonly fetchFn: typeof fetch;

  constructor(private readonly opts: SesMailerOptions) {
    this.fetchFn = opts.fetchImpl ?? globalThis.fetch.bind(globalThis);
  }

  async send(message: MailMessage): Promise<void> {
    const url =
      this.opts.endpoint ??
      `https://email.${this.opts.region}.amazonaws.com/v2/email/outbound-emails`;
    const body = JSON.stringify({
      FromEmailAddress: message.from ?? this.opts.defaultFrom,
      Destination: {
        ToAddresses: message.to,
        CcAddresses: message.cc,
      },
      Content: {
        Simple: {
          Subject: { Data: message.subject, Charset: "UTF-8" },
          Body: {
            ...(message.text ? { Text: { Data: message.text, Charset: "UTF-8" } } : {}),
            ...(message.html ? { Html: { Data: message.html, Charset: "UTF-8" } } : {}),
          },
        },
      },
    });

    const headers = signAwsRequest({
      method: "POST",
      url,
      service: "ses",
      region: this.opts.region,
      credentials: this.opts.credentials,
      headers: { "content-type": "application/json" },
      body,
      now: Current.hasApp() ? Current.app().clock.now() : new Date(),
    });

    const res = await this.fetchFn(url, { method: "POST", headers, body });
    if (!res.ok) {
      throw new Error(`SES API error (${res.status}): ${await res.text()}`);
    }
  }
}

export class LogMailer implements Mailer {
  readonly logged: MailMessage[] = [];

  async send(message: MailMessage): Promise<void> {
    this.logged.push(structuredClone(message));
    if (Current.hasApp()) {
      Current.app().logger.info("Mail sent (log driver)", {
        to: message.to.join(","),
        subject: message.subject,
      });
    }
  }
}

export class FailoverMailer implements Mailer {
  constructor(private readonly mailers: readonly Mailer[]) {
    if (mailers.length === 0) throw new Error("FailoverMailer requires at least one mailer.");
  }

  async send(message: MailMessage): Promise<void> {
    let lastError: unknown;
    for (const mailer of this.mailers) {
      try {
        await mailer.send(message);
        return;
      } catch (err) {
        lastError = err;
      }
    }
    throw lastError;
  }
}

// ---- Notifications (Mail, Slack, SMS, Database, Fake) ----

export interface SmsMessage {
  readonly to: string;
  readonly body: string;
  readonly from?: string;
}

export interface SlackMessage {
  readonly text: string;
  readonly channel?: string;
  readonly blocks?: readonly Record<string, unknown>[];
}

export interface Notifiable {
  readonly id: string | number;
  readonly email?: string;
  readonly phone?: string;
  readonly slackWebhookUrl?: string;
}

export interface Notification {
  readonly type: string;
  via(notifiable: Notifiable): readonly string[];
  toMail?(notifiable: Notifiable): MailMessage;
  toSlack?(notifiable: Notifiable): SlackMessage;
  toSms?(notifiable: Notifiable): SmsMessage;
  toDatabase?(notifiable: Notifiable): Record<string, unknown>;
}

export interface NotificationChannel {
  readonly name: string;
  send(notifiable: Notifiable, notification: Notification): Promise<void>;
}

export class MailNotificationChannel implements NotificationChannel {
  readonly name = "mail";
  constructor(private readonly mailer: Mailer) {}
  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    if (!notification.toMail) return;
    await this.mailer.send(notification.toMail(notifiable));
  }
}

export class SlackNotificationChannel implements NotificationChannel {
  readonly name = "slack";
  private readonly fetchFn: typeof fetch;
  constructor(
    private readonly defaultWebhookUrl?: string,
    fetchImpl?: typeof fetch,
  ) {
    this.fetchFn = fetchImpl ?? globalThis.fetch.bind(globalThis);
  }

  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    if (!notification.toSlack) return;
    const webhookUrl = notifiable.slackWebhookUrl ?? this.defaultWebhookUrl;
    if (!webhookUrl) throw new Error("SlackNotificationChannel requires a webhook URL.");
    const res = await this.fetchFn(webhookUrl, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(notification.toSlack(notifiable)),
    });
    if (!res.ok) {
      throw new Error(`Slack webhook failed (${res.status}): ${await res.text()}`);
    }
  }
}

export class SmsNotificationChannel implements NotificationChannel {
  readonly name = "sms";
  readonly sent: SmsMessage[] = [];

  constructor(
    private readonly sender?: (msg: SmsMessage) => Promise<void>,
  ) {}

  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    if (!notification.toSms) return;
    const msg = notification.toSms(notifiable);
    this.sent.push(msg);
    if (this.sender) {
      await this.sender(msg);
    }
  }
}

export class DatabaseNotificationChannel implements NotificationChannel {
  readonly name = "database";
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_notifications",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 64).primary();
      t.string("notifiable_id", 128).index();
      t.string("type", 191);
      t.text("data");
      t.timestamp("read_at").nullable();
      t.timestamp("created_at");
    });
  }

  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    if (!notification.toDatabase) return;
    const now = Current.hasApp() ? Current.app().clock.now().toISOString() : new Date().toISOString();
    await this.db.table(this.tableName).insert({
      id: randomUUID(),
      notifiable_id: String(notifiable.id),
      type: notification.type,
      data: JSON.stringify(notification.toDatabase(notifiable)),
      read_at: null,
      created_at: now,
    });
  }
}

export class NotificationManager {
  private readonly channels = new Map<string, NotificationChannel>();

  register(channel: NotificationChannel): this {
    this.channels.set(channel.name, channel);
    return this;
  }

  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    for (const channelName of notification.via(notifiable)) {
      const channel = this.channels.get(channelName);
      if (!channel) {
        throw new Error(`Notification channel "${channelName}" is not registered.`);
      }
      await channel.send(notifiable, notification);
    }
  }
}

export class NotificationFake {
  readonly sent: Array<{ readonly notifiable: Notifiable; readonly notification: Notification }> = [];

  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    this.sent.push({ notifiable, notification });
  }

  assertSentTo(notifiableId: string | number, type: string): void {
    const ok = this.sent.some(
      (s) => String(s.notifiable.id) === String(notifiableId) && s.notification.type === type,
    );
    if (!ok) {
      throw new Error(`Expected notification "${type}" to be sent to ${String(notifiableId)}.`);
    }
  }
}
