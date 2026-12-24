import { Current } from "@tarvajs/core";
import { signAwsRequest, type AwsCredentials } from "./aws-sigv4.js";
import {
  MemoryQueueDriver,
  retryEnvelope,
  type FailedJobRecord,
  type QueueDriver,
  type QueuedJobEnvelope,
} from "./queue.js";

export interface SqsQueueDriverOptions {
  /** The SQS queue for every queue name that `queueUrls` does not list. */
  readonly queueUrl: string;
  /** SQS queues by queue name, such as `{ emails: "https://sqs…/emails" }`. */
  readonly queueUrls?: Readonly<Record<string, string>>;
  /**
   * Keeps failed jobs with another driver, such as a `DatabaseQueueDriver` with a failed-jobs table
   * of its own. SQS has no place for them: without this they stay in this process's memory and are
   * lost when it stops.
   */
  readonly failedJobs?: QueueDriver;
  readonly region: string;
  readonly credentials: AwsCredentials;
  readonly waitTimeSeconds?: number;
  readonly waitTimeSecondsByQueue?: Readonly<Record<string, number>>;
  readonly visibilityTimeoutSeconds?: number;
  readonly fetchImpl?: typeof fetch;
}

/**
 * Amazon SQS QueueDriver using pure-TypeScript AWS SigV4 over SQS JSON protocol (`AmazonSQS.*`).
 */
export class SqsQueueDriver implements QueueDriver {
  private readonly fetchFn: typeof fetch;
  private readonly receiptHandles = new Map<string, { handle: string; expiresAt: number }>();
  private readonly failures: QueueDriver;

  constructor(private readonly opts: SqsQueueDriverOptions) {
    this.failures = opts.failedJobs ?? new MemoryQueueDriver();
    this.fetchFn = opts.fetchImpl ?? globalThis.fetch.bind(globalThis);
  }

  private urlOf(queue = "default"): string {
    return this.opts.queueUrls?.[queue] ?? this.opts.queueUrl;
  }

  private receiptKey(id: string, attempts: number): string {
    return `${id}:${attempts}`;
  }

  private sweepExpiredReceipts(nowMs: number): void {
    if (this.receiptHandles.size < 64) return;
    for (const [k, v] of this.receiptHandles) {
      if (v.expiresAt <= nowMs) this.receiptHandles.delete(k);
    }
  }

  private async rpc<T>(action: string, payload: Record<string, unknown>): Promise<T> {
    const body = JSON.stringify(payload);
    const headers = signAwsRequest({
      method: "POST",
      url: this.opts.queueUrl,
      service: "sqs",
      region: this.opts.region,
      credentials: this.opts.credentials,
      headers: {
        "content-type": "application/x-amz-json-1.0",
        "x-amz-target": `AmazonSQS.${action}`,
      },
      body,
      now: Current.hasApp() ? Current.app().clock.now() : new Date(),
    });

    const res = await this.fetchFn(this.opts.queueUrl, {
      method: "POST",
      headers,
      body,
    });
    if (!res.ok) {
      throw new Error(`SQS ${action} failed (${res.status}): ${await res.text()}`);
    }
    const text = await res.text();
    return (text ? JSON.parse(text) : {}) as T;
  }

  /** SQS delays a message by 15 minutes at most; `pop` sends a job that arrives early again. */
  async push(envelope: QueuedJobEnvelope): Promise<void> {
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const delaySeconds = Math.max(0, Math.min(900, Math.ceil((envelope.availableAt - now) / 1000)));
    await this.rpc("SendMessage", {
      QueueUrl: this.urlOf(envelope.queue),
      MessageBody: JSON.stringify(envelope),
      ...(delaySeconds > 0 ? { DelaySeconds: delaySeconds } : {}),
    });
  }

  async pop(
    queue: string,
    nowMs: number,
    retryAfterMs = 90_000,
  ): Promise<QueuedJobEnvelope | undefined> {
    for (;;) {
      const claimed = await this.receive(queue, nowMs, retryAfterMs);
      // Only the first delivery can be early: release() uses a message's visibility.
      if (!claimed || claimed.attempts > 1 || claimed.availableAt <= nowMs) return claimed;
      await this.push({ ...claimed, attempts: 0 });
      await this.ack(claimed);
    }
  }

  private async receive(
    queue: string,
    nowMs: number,
    retryAfterMs: number,
  ): Promise<QueuedJobEnvelope | undefined> {
    const visibilitySeconds =
      this.opts.visibilityTimeoutSeconds ?? Math.max(1, Math.ceil(retryAfterMs / 1000));
    const configuredWait = this.opts.waitTimeSecondsByQueue?.[queue] ?? this.opts.waitTimeSeconds ?? 20;
    const waitSeconds = Math.max(0, Math.min(20, configuredWait));
    const data = await this.rpc<{
      Messages?: Array<{
        Body: string;
        ReceiptHandle: string;
        Attributes?: Record<string, string>;
      }>;
    }>("ReceiveMessage", {
      QueueUrl: this.urlOf(queue),
      MaxNumberOfMessages: 1,
      WaitTimeSeconds: waitSeconds,
      VisibilityTimeout: visibilitySeconds,
      MessageSystemAttributeNames: ["ApproximateReceiveCount"],
    });
    const msg = data.Messages?.[0];
    if (!msg) return undefined;
    const parsed = JSON.parse(msg.Body) as QueuedJobEnvelope;
    const recvCount = Number(msg.Attributes?.["ApproximateReceiveCount"] ?? parsed.attempts + 1);
    const attempts = Number.isFinite(recvCount) && recvCount > 0 ? recvCount : parsed.attempts + 1;
    const claimed: QueuedJobEnvelope = { ...parsed, attempts };
    this.sweepExpiredReceipts(nowMs);
    this.receiptHandles.set(this.receiptKey(claimed.id, claimed.attempts), {
      handle: msg.ReceiptHandle,
      expiresAt: nowMs + visibilitySeconds * 1000,
    });
    return claimed;
  }

  async ack(job: QueuedJobEnvelope): Promise<void> {
    const key = this.receiptKey(job.id, job.attempts);
    const entry = this.receiptHandles.get(key);
    if (!entry) return;
    this.receiptHandles.delete(key);
    await this.rpc("DeleteMessage", {
      QueueUrl: this.urlOf(job.queue),
      ReceiptHandle: entry.handle,
    });
  }

  async release(job: QueuedJobEnvelope, availableAtMs: number): Promise<void> {
    const key = this.receiptKey(job.id, job.attempts);
    const entry = this.receiptHandles.get(key);
    if (!entry) return;
    this.receiptHandles.delete(key);
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const visibility = Math.max(0, Math.min(43_200, Math.ceil((availableAtMs - now) / 1000)));
    await this.rpc("ChangeMessageVisibility", {
      QueueUrl: this.urlOf(job.queue),
      ReceiptHandle: entry.handle,
      VisibilityTimeout: visibility,
    });
  }

  async fail(job: QueuedJobEnvelope, record: FailedJobRecord): Promise<void> {
    await this.failures.recordFailure(record);
    await this.ack(job);
  }

  async recordFailure(record: FailedJobRecord): Promise<void> {
    await this.failures.recordFailure(record);
  }

  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    return this.failures.failedJobs();
  }

  async retryFailed(id: string): Promise<boolean> {
    const found = (await this.failures.failedJobs()).find((f) => f.id === id);
    if (!found) return false;
    await this.push(retryEnvelope(found));
    return this.forgetFailed(id);
  }

  async forgetFailed(id: string): Promise<boolean> {
    if (!this.failures.forgetFailed) {
      throw new Error("The driver that keeps the failed SQS jobs does not implement forgetFailed().");
    }
    return this.failures.forgetFailed(id);
  }

  async flushFailed(): Promise<number> {
    return this.failures.flushFailed();
  }

  async size(queue?: string): Promise<number> {
    const data = await this.rpc<{ Attributes?: Record<string, string> }>("GetQueueAttributes", {
      QueueUrl: this.urlOf(queue),
      AttributeNames: ["ApproximateNumberOfMessages"],
    });
    return Number(data.Attributes?.["ApproximateNumberOfMessages"] ?? 0);
  }
}
