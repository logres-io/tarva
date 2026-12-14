import { randomUUID } from "node:crypto";
import { Current } from "@seroni/core";
import { signAwsRequest, type AwsCredentials } from "./aws-sigv4.js";
import type { FailedJobRecord, QueueDriver, QueuedJobEnvelope } from "./queue.js";

export interface SqsQueueDriverOptions {
  readonly queueUrl: string;
  readonly region: string;
  readonly credentials: AwsCredentials;
  readonly waitTimeSeconds?: number;
  readonly visibilityTimeoutSeconds?: number;
  readonly fetchImpl?: typeof fetch;
}

/**
 * Amazon SQS QueueDriver using pure-TypeScript AWS SigV4 over SQS JSON protocol (`AmazonSQS.*`).
 */
export class SqsQueueDriver implements QueueDriver {
  private readonly fetchFn: typeof fetch;
  private readonly failed: FailedJobRecord[] = [];

  constructor(private readonly opts: SqsQueueDriverOptions) {
    this.fetchFn = opts.fetchImpl ?? globalThis.fetch.bind(globalThis);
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

  async push(envelope: QueuedJobEnvelope): Promise<void> {
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const delaySeconds = Math.max(0, Math.min(900, Math.ceil((envelope.availableAt - now) / 1000)));
    await this.rpc("SendMessage", {
      QueueUrl: this.opts.queueUrl,
      MessageBody: JSON.stringify(envelope),
      ...(delaySeconds > 0 ? { DelaySeconds: delaySeconds } : {}),
    });
  }

  async pop(_queue: string, _nowMs: number): Promise<QueuedJobEnvelope | undefined> {
    const data = await this.rpc<{
      Messages?: Array<{ Body: string; ReceiptHandle: string }>;
    }>("ReceiveMessage", {
      QueueUrl: this.opts.queueUrl,
      MaxNumberOfMessages: 1,
      WaitTimeSeconds: this.opts.waitTimeSeconds ?? 0,
      ...(this.opts.visibilityTimeoutSeconds !== undefined
        ? { VisibilityTimeout: this.opts.visibilityTimeoutSeconds }
        : {}),
    });
    const msg = data.Messages?.[0];
    if (!msg) return undefined;
    await this.rpc("DeleteMessage", {
      QueueUrl: this.opts.queueUrl,
      ReceiptHandle: msg.ReceiptHandle,
    });
    return JSON.parse(msg.Body) as QueuedJobEnvelope;
  }

  async recordFailure(record: FailedJobRecord): Promise<void> {
    this.failed.push(record);
  }

  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    return [...this.failed];
  }

  async retryFailed(id: string): Promise<boolean> {
    const idx = this.failed.findIndex((f) => f.id === id);
    if (idx < 0) return false;
    const [f] = this.failed.splice(idx, 1);
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    await this.push({
      id: randomUUID(),
      queue: f!.queue,
      jobName: f!.jobName,
      payload: f!.payload,
      context: { visible: {}, hidden: {} },
      attempts: 0,
      maxAttempts: 3,
      backoffSeconds: 0,
      availableAt: now,
    });
    return true;
  }

  async flushFailed(): Promise<number> {
    const n = this.failed.length;
    this.failed.length = 0;
    return n;
  }

  async size(): Promise<number> {
    const data = await this.rpc<{ Attributes?: Record<string, string> }>("GetQueueAttributes", {
      QueueUrl: this.opts.queueUrl,
      AttributeNames: ["ApproximateNumberOfMessages"],
    });
    return Number(data.Attributes?.["ApproximateNumberOfMessages"] ?? 0);
  }
}
