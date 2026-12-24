import { randomUUID } from "node:crypto";
import net from "node:net";
import tls from "node:tls";
import { Current, SystemClock, type Clock } from "@tarvajs/core";
import { Schema, toSqlTimestamp, type Database } from "@tarvajs/database";
import { signAwsRequest, type AwsCredentials } from "./aws-sigv4.js";
import { QUEUE_KEY, type JobHandler, type QueueManager } from "./queue.js";
import { attachmentBytes, attachmentType, buildMime, parseAddress } from "./mime.js";
import type { MailAttachment, MailMessage, Mailer } from "./storage-mail.js";

export interface SmtpMailerOptions {
  readonly host: string;
  readonly port?: number;
  readonly secure?: boolean;
  /** Encrypts the connection before logging in. On by default on port 587. */
  readonly starttls?: boolean;
  readonly username?: string;
  readonly password?: string;
  readonly defaultFrom?: string;
  readonly ehloDomain?: string;
  /** Gives up when the server is silent for this long (default 30 seconds). */
  readonly timeoutMs?: number;
  readonly clock?: Clock;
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

    const starttls = !this.opts.secure && (this.opts.starttls ?? port === 587);
    const timeoutMs = this.opts.timeoutMs ?? 30_000;

    let sock: net.Socket | tls.TLSSocket;
    let buffer = "";
    let failure: Error | undefined;
    let wake: () => void = () => {};
    const fail = (error: Error) => {
      failure ??= error;
      wake();
    };
    /** Listens until the end: an error that nobody listens for would stop the process. */
    const listen = (socket: net.Socket) => {
      socket.on("error", fail);
      socket.on("close", () => fail(new Error("The SMTP server closed the connection.")));
      socket.setTimeout(timeoutMs, () => {
        fail(new Error(`The SMTP server did not answer for ${timeoutMs} ms.`));
        socket.destroy();
      });
      socket.on("data", (chunk: Buffer) => {
        buffer += chunk.toString("utf8");
        wake();
      });
    };
    const connected = (socket: net.Socket, event: "connect" | "secureConnect") =>
      new Promise<void>((resolve, reject) => {
        wake = () => failure && reject(failure);
        socket.once(event, () => resolve());
      });
    const readResponse = async (): Promise<{ code: number; lines: string[] }> => {
      for (;;) {
        const lines = buffer.split("\r\n");
        const last = lines.slice(0, -1).findIndex((line) => /^\d{3}( |$)/.test(line));
        if (last >= 0) {
          buffer = lines.slice(last + 1).join("\r\n");
          return { code: Number.parseInt(lines[last]!.slice(0, 3), 10), lines: lines.slice(0, last + 1) };
        }
        if (failure) throw failure;
        await new Promise<void>((resolve) => (wake = resolve));
      }
    };

    const expect = async (cmd: string | null, expectedCodes: number[]): Promise<void> => {
      if (cmd !== null) {
        sock.write(`${cmd}\r\n`);
      }
      const res = await readResponse();
      if (!expectedCodes.includes(res.code)) {
        throw new Error(`SMTP error (${res.code}): ${res.lines.join(" | ")}`);
      }
    };

    sock = this.opts.secure
      ? tls.connect({ host: this.opts.host, port, servername: tlsName(this.opts.host) })
      : net.createConnection({ host: this.opts.host, port });
    try {
      listen(sock);
      await connected(sock, this.opts.secure ? "secureConnect" : "connect");
      await expect(null, [220]);
      await expect(`EHLO ${ehlo}`, [250]);

      if (starttls) {
        await expect("STARTTLS", [220]);
        sock.removeAllListeners("data");
        sock.removeAllListeners("timeout");
        buffer = ""; // anything sent before the encryption cannot be trusted
        sock = tls.connect({ socket: sock, servername: tlsName(this.opts.host) });
        listen(sock);
        await connected(sock, "secureConnect");
        await expect(`EHLO ${ehlo}`, [250]);
      }

      if (this.opts.username && this.opts.password) {
        const token = Buffer.from(`\0${this.opts.username}\0${this.opts.password}`, "utf8").toString(
          "base64",
        );
        await expect(`AUTH PLAIN ${token}`, [235]);
      }

      await expect(`MAIL FROM:<${envelopeAddress(from)}>`, [250]);
      for (const rcpt of [...message.to, ...(message.cc ?? []), ...(message.bcc ?? [])]) {
        await expect(`RCPT TO:<${envelopeAddress(rcpt)}>`, [250, 251]);
      }
      const activeClock =
        this.clock ?? (Current.hasApp() ? Current.app().clock : SystemClock);
      await expect("DATA", [354]);
      const mime = buildMime(message, defaultFrom, activeClock.now());
      // RFC 5321: a line that starts with a dot gets another one.
      await expect(`${mime.replace(/^\./gm, "..")}\r\n.`, [250]);
      // The server has the message, so a failure from here on must not make the caller send it again.
      sock.write("QUIT\r\n");
    } finally {
      if (failure) sock.destroy();
      else sock.end();
      sock.setTimeout(1000, () => sock.destroy());
    }
  }
}

/** TLS names are host names: an address has no server name to send. */
function tlsName(host: string): string | undefined {
  return net.isIP(host) ? undefined : host;
}

function envelopeAddress(address: string): string {
  const { email } = parseAddress(address);
  if (!email || /[\s<>]/.test(email)) throw new Error(`Invalid email address: "${email}"`);
  return email;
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
        bcc: message.bcc,
        reply_to: message.replyTo,
        subject: message.subject,
        html: message.html,
        text: message.text,
        attachments: message.attachments?.map((attachment) => ({
          filename: attachment.filename,
          content: attachmentBytes(attachment).toString("base64"),
          content_type: attachmentType(attachment),
        })),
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
    const now = Current.hasApp() ? Current.app().clock.now() : new Date();
    const body = JSON.stringify({
      FromEmailAddress: message.from ?? this.opts.defaultFrom,
      ...(message.replyTo ? { ReplyToAddresses: [message.replyTo] } : {}),
      Destination: {
        ToAddresses: message.to,
        CcAddresses: message.cc,
        BccAddresses: message.bcc,
      },
      Content:
        message.attachments && message.attachments.length > 0
          ? {
              Raw: {
                Data: Buffer.from(buildMime(message, this.opts.defaultFrom, now)).toString("base64"),
              },
            }
          : {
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
      now,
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

/**
 * In-memory array mailer capturing every sent `MailMessage` for inspection/testing.
 */
export class ArrayMailer implements Mailer {
  readonly messages: MailMessage[] = [];

  async send(message: MailMessage): Promise<void> {
    this.messages.push(structuredClone(message));
  }

  all(): readonly MailMessage[] {
    return [...this.messages];
  }

  count(): number {
    return this.messages.length;
  }

  clear(): void {
    this.messages.length = 0;
  }
}

/**
 * Null / discard mailer that silently drops all outgoing emails.
 */
export class DiscardMailer implements Mailer {
  async send(_message: MailMessage): Promise<void> {}
}

/**
 * Fluent reusable email builder (Laravel `Mailable` parity). Can be used directly or subclassed
 * by overriding `build()`.
 */
export class Mailable {
  protected _from?: string;
  protected readonly _to: string[] = [];
  protected readonly _cc: string[] = [];
  protected readonly _bcc: string[] = [];
  protected _replyTo?: string;
  protected _subject = "";
  protected _text?: string;
  protected _html?: string;
  protected readonly _attachments: MailAttachment[] = [];

  from(address: string): this {
    this._from = address;
    return this;
  }

  to(...addresses: string[]): this {
    this._to.push(...addresses);
    return this;
  }

  cc(...addresses: string[]): this {
    this._cc.push(...addresses);
    return this;
  }

  bcc(...addresses: string[]): this {
    this._bcc.push(...addresses);
    return this;
  }

  replyTo(address: string): this {
    this._replyTo = address;
    return this;
  }

  subject(subject: string): this {
    this._subject = subject;
    return this;
  }

  text(body: string): this {
    this._text = body;
    return this;
  }

  html(body: string): this {
    this._html = body;
    return this;
  }

  attach(attachment: MailAttachment): this;
  attach(filename: string, content: Uint8Array | string, contentType?: string): this;
  attach(
    attachmentOrFilename: MailAttachment | string,
    content?: Uint8Array | string,
    contentType?: string,
  ): this {
    if (typeof attachmentOrFilename === "string") {
      this._attachments.push({
        filename: attachmentOrFilename,
        content: content ?? "",
        contentType,
      });
    } else {
      this._attachments.push(attachmentOrFilename);
    }
    return this;
  }

  /** Optional hook overridden by subclasses to configure recipients, subject, and body. */
  build(): unknown {
    return undefined;
  }

  async toMessage(): Promise<MailMessage> {
    await this.build();
    return {
      ...(this._from !== undefined ? { from: this._from } : {}),
      to: [...this._to],
      ...(this._cc.length > 0 ? { cc: [...this._cc] } : {}),
      ...(this._bcc.length > 0 ? { bcc: [...this._bcc] } : {}),
      ...(this._replyTo !== undefined ? { replyTo: this._replyTo } : {}),
      subject: this._subject,
      ...(this._text !== undefined ? { text: this._text } : {}),
      ...(this._html !== undefined ? { html: this._html } : {}),
      ...(this._attachments.length > 0 ? { attachments: [...this._attachments] } : {}),
    };
  }
}

interface SerializedMailAttachment {
  readonly filename: string;
  readonly encoding: "utf8" | "base64";
  readonly content: string;
  readonly contentType?: string;
}

interface QueuedMailPayload {
  readonly from?: string;
  readonly to: readonly string[];
  readonly cc?: readonly string[];
  readonly bcc?: readonly string[];
  readonly replyTo?: string;
  readonly subject: string;
  readonly html?: string;
  readonly text?: string;
  readonly attachments?: readonly SerializedMailAttachment[];
}

function serializeMailForQueue(msg: MailMessage): QueuedMailPayload {
  return {
    from: msg.from,
    to: [...msg.to],
    cc: msg.cc ? [...msg.cc] : undefined,
    bcc: msg.bcc ? [...msg.bcc] : undefined,
    replyTo: msg.replyTo,
    subject: msg.subject,
    html: msg.html,
    text: msg.text,
    attachments: msg.attachments?.map((a) => ({
      filename: a.filename,
      encoding: typeof a.content === "string" ? "utf8" : "base64",
      content:
        typeof a.content === "string"
          ? a.content
          : Buffer.from(a.content).toString("base64"),
      contentType: a.contentType,
    })),
  };
}

function deserializeMailFromQueue(payload: QueuedMailPayload): MailMessage {
  return {
    ...(payload.from !== undefined ? { from: payload.from } : {}),
    to: [...payload.to],
    ...(payload.cc !== undefined ? { cc: [...payload.cc] } : {}),
    ...(payload.bcc !== undefined ? { bcc: [...payload.bcc] } : {}),
    ...(payload.replyTo !== undefined ? { replyTo: payload.replyTo } : {}),
    subject: payload.subject,
    ...(payload.html !== undefined ? { html: payload.html } : {}),
    ...(payload.text !== undefined ? { text: payload.text } : {}),
    ...(payload.attachments !== undefined
      ? {
          attachments: payload.attachments.map((a) => ({
            filename: a.filename,
            content:
              a.encoding === "base64"
                ? new Uint8Array(Buffer.from(a.content, "base64"))
                : a.content,
            contentType: a.contentType,
          })),
        }
      : {}),
  };
}

function queuedMailHandler(mailer: Mailer): JobHandler<QueuedMailPayload> {
  return {
    name: "tarva.mail.send",
    handle: (payload) => mailer.send(deserializeMailFromQueue(payload)),
  };
}

/**
 * Lets the workers of `queue` send mail that was queued with `PendingMail.queue()`. Call it where a
 * separate worker process starts: only the process that queues mail knows its mailer by itself.
 */
export function registerQueuedMail(queue: QueueManager, mailer: Mailer): void {
  queue.register(queuedMailHandler(mailer));
}

export interface PendingMailOptions {
  readonly queue?: QueueManager;
  readonly defaultFrom?: string;
}

export interface QueueMailOptions {
  readonly queue?: string;
  readonly delaySeconds?: number;
  readonly queueManager?: QueueManager;
}

/**
 * Fluent outbound mail builder bound to a `Mailer` (and optional `QueueManager`), supporting
 * direct `send()` and queued `queue()` delivery.
 */
export class PendingMail {
  private _from?: string;
  private readonly _to: string[] = [];
  private readonly _cc: string[] = [];
  private readonly _bcc: string[] = [];
  private _replyTo?: string;
  private _subject?: string;
  private _text?: string;
  private _html?: string;
  private readonly _attachments: MailAttachment[] = [];

  constructor(
    private readonly mailer: Mailer,
    private readonly options: PendingMailOptions = {},
  ) {
    this._from = options.defaultFrom;
  }

  from(address: string): this {
    this._from = address;
    return this;
  }

  to(...addresses: string[]): this {
    this._to.push(...addresses);
    return this;
  }

  cc(...addresses: string[]): this {
    this._cc.push(...addresses);
    return this;
  }

  bcc(...addresses: string[]): this {
    this._bcc.push(...addresses);
    return this;
  }

  replyTo(address: string): this {
    this._replyTo = address;
    return this;
  }

  subject(subject: string): this {
    this._subject = subject;
    return this;
  }

  text(body: string): this {
    this._text = body;
    return this;
  }

  html(body: string): this {
    this._html = body;
    return this;
  }

  attach(attachment: MailAttachment): this;
  attach(filename: string, content: Uint8Array | string, contentType?: string): this;
  attach(
    attachmentOrFilename: MailAttachment | string,
    content?: Uint8Array | string,
    contentType?: string,
  ): this {
    if (typeof attachmentOrFilename === "string") {
      this._attachments.push({
        filename: attachmentOrFilename,
        content: content ?? "",
        contentType,
      });
    } else {
      this._attachments.push(attachmentOrFilename);
    }
    return this;
  }

  async buildMessage(mailable?: Mailable): Promise<MailMessage> {
    const base = mailable ? await mailable.toMessage() : undefined;
    const from = base?.from ?? this._from;
    const to = [...this._to, ...(base?.to ?? [])];
    const cc = [...this._cc, ...(base?.cc ?? [])];
    const bcc = [...this._bcc, ...(base?.bcc ?? [])];
    const replyTo = base?.replyTo ?? this._replyTo;
    const subject = this._subject ?? base?.subject ?? "";
    const text = this._text ?? base?.text;
    const html = this._html ?? base?.html;
    const attachments = [...this._attachments, ...(base?.attachments ?? [])];

    return {
      ...(from !== undefined ? { from } : {}),
      to,
      ...(cc.length > 0 ? { cc } : {}),
      ...(bcc.length > 0 ? { bcc } : {}),
      ...(replyTo !== undefined ? { replyTo } : {}),
      subject,
      ...(text !== undefined ? { text } : {}),
      ...(html !== undefined ? { html } : {}),
      ...(attachments.length > 0 ? { attachments } : {}),
    };
  }

  async send(mailable?: Mailable): Promise<void> {
    const msg = await this.buildMessage(mailable);
    await this.mailer.send(msg);
  }

  async queue(mailable?: Mailable, opts?: QueueMailOptions): Promise<string>;
  async queue(opts?: QueueMailOptions): Promise<string>;
  async queue(
    mailableOrOpts?: Mailable | QueueMailOptions,
    maybeOpts?: QueueMailOptions,
  ): Promise<string> {
    const mailable = mailableOrOpts instanceof Mailable ? mailableOrOpts : undefined;
    const opts = mailableOrOpts instanceof Mailable ? maybeOpts : mailableOrOpts;

    const qm =
      opts?.queueManager ??
      this.options.queue ??
      (QUEUE_KEY.isBound() ? QUEUE_KEY.get() : undefined);
    if (!qm) {
      throw new Error(
        "PendingMail.queue() requires a QueueManager (pass via options, queue(), or bind QUEUE_KEY).",
      );
    }

    const msg = await this.buildMessage(mailable);
    return qm.dispatch(queuedMailHandler(this.mailer), serializeMailForQueue(msg), {
      queue: opts?.queue,
      delaySeconds: opts?.delaySeconds,
    });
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
      created_at: toSqlTimestamp(now),
    });
  }
}

export interface MemoryNotificationRecord {
  readonly id: string;
  readonly notifiableId: string;
  readonly type: string;
  readonly data: Record<string, unknown>;
  readonly readAt: string | null;
  readonly createdAt: string;
}

/**
 * In-memory `NotificationChannel` recording delivered notifications for inspection/testing.
 */
export class MemoryNotificationChannel implements NotificationChannel {
  readonly records: MemoryNotificationRecord[] = [];

  constructor(readonly name = "memory") {}

  async send(notifiable: Notifiable, notification: Notification): Promise<void> {
    const now = Current.hasApp() ? Current.app().clock.now().toISOString() : new Date().toISOString();
    const data = notification.toDatabase ? notification.toDatabase(notifiable) : {};
    this.records.push({
      id: randomUUID(),
      notifiableId: String(notifiable.id),
      type: notification.type,
      data: structuredClone(data),
      readAt: null,
      createdAt: now,
    });
  }

  forNotifiable(notifiableId: string | number): readonly MemoryNotificationRecord[] {
    const id = String(notifiableId);
    return this.records.filter((r) => r.notifiableId === id);
  }

  unreadFor(notifiableId: string | number): readonly MemoryNotificationRecord[] {
    const id = String(notifiableId);
    return this.records.filter((r) => r.notifiableId === id && r.readAt === null);
  }

  markAsRead(recordId: string): boolean {
    const idx = this.records.findIndex((r) => r.id === recordId);
    if (idx < 0) return false;
    const now = Current.hasApp() ? Current.app().clock.now().toISOString() : new Date().toISOString();
    this.records[idx] = { ...this.records[idx]!, readAt: now };
    return true;
  }

  clear(): void {
    this.records.length = 0;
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
