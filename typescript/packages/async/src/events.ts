import { createHmac } from "node:crypto";
import { Current } from "@seroni/core";
import { DB } from "@seroni/database";

export type EventListener<T = unknown> = (payload: T) => void | Promise<void>;

export class EventBus {
  private readonly listeners = new Map<string, Array<{ listener: EventListener; afterCommit: boolean }>>();

  listen<T>(eventName: string, listener: EventListener<T>, opts?: { afterCommit?: boolean }): this {
    let list = this.listeners.get(eventName);
    if (!list) {
      list = [];
      this.listeners.set(eventName, list);
    }
    list.push({
      listener: listener as EventListener,
      afterCommit: opts?.afterCommit ?? false,
    });
    return this;
  }

  async dispatch<T>(eventName: string, payload: T): Promise<void> {
    const list = this.listeners.get(eventName);
    if (!list) return;
    for (const entry of list) {
      if (entry.afterCommit && Current.hasApp()) {
        try {
          await DB.afterCommit(() => entry.listener(payload));
          continue;
        } catch {
          // No DB bound; execute directly
        }
      }
      await entry.listener(payload);
    }
  }
}

export type FeatureResolver<S = unknown> = (scope: S) => boolean | Promise<boolean>;

export class FeatureManager {
  private readonly resolvers = new Map<string, FeatureResolver>();
  private readonly overrides = new Map<string, boolean>();

  define<S = unknown>(flag: string, resolver: FeatureResolver<S>): this {
    this.resolvers.set(flag, resolver as FeatureResolver);
    return this;
  }

  activate(flag: string, scopeKey = "*"): void {
    this.overrides.set(`${flag}:${scopeKey}`, true);
  }

  deactivate(flag: string, scopeKey = "*"): void {
    this.overrides.set(`${flag}:${scopeKey}`, false);
  }

  async active<S = unknown>(flag: string, scope?: S, scopeKey?: string): Promise<boolean> {
    if (scopeKey !== undefined && this.overrides.has(`${flag}:${scopeKey}`)) {
      return this.overrides.get(`${flag}:${scopeKey}`)!;
    }
    if (this.overrides.has(`${flag}:*`)) {
      return this.overrides.get(`${flag}:*`)!;
    }
    const resolver = this.resolvers.get(flag);
    if (!resolver) return false;
    return Boolean(await resolver(scope));
  }
}

export interface BroadcastEvent {
  readonly channel: string;
  readonly event: string;
  readonly data: unknown;
}

/**
 * Pusher / Laravel Reverb v7 compatible broadcaster + test fake.
 */
export class BroadcastManager {
  readonly sent: BroadcastEvent[] = [];

  constructor(
    private readonly appKey = "seroni-key",
    private readonly appSecret = "seroni-secret",
  ) {}

  async publish(channel: string, event: string, data: unknown): Promise<void> {
    this.sent.push({ channel, event, data: structuredClone(data) });
  }

  /** Signs a Pusher/Reverb v7 private or presence channel auth payload. */
  authenticateChannel(socketId: string, channelName: string, channelData?: Record<string, unknown>): {
    readonly auth: string;
    readonly channel_data?: string;
  } {
    if (channelData) {
      const encoded = JSON.stringify(channelData);
      const sig = createHmac("sha256", this.appSecret)
        .update(`${socketId}:${channelName}:${encoded}`)
        .digest("hex");
      return { auth: `${this.appKey}:${sig}`, channel_data: encoded };
    }
    const sig = createHmac("sha256", this.appSecret)
      .update(`${socketId}:${channelName}`)
      .digest("hex");
    return { auth: `${this.appKey}:${sig}` };
  }

  assertBroadcasted(channel: string, event: string): void {
    if (!this.sent.some((e) => e.channel === channel && e.event === event)) {
      throw new Error(`Expected broadcast event "${event}" on channel "${channel}".`);
    }
  }
}
