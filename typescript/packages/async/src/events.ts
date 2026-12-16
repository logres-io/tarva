import { createHmac } from "node:crypto";
import { Current } from "@tarva/core";
import { DB } from "@tarva/database";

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

export interface DispatchedEvent<T = unknown> {
  readonly event: string;
  readonly payload: T;
}

/**
 * Test fake for `EventBus` that records dispatched events and provides Laravel-style assertions.
 */
export class EventFake extends EventBus {
  readonly dispatched: DispatchedEvent[] = [];
  private readonly onlyFake?: Set<string>;

  constructor(eventsToFake?: readonly string[]) {
    super();
    if (eventsToFake && eventsToFake.length > 0) {
      this.onlyFake = new Set(eventsToFake);
    }
  }

  override async dispatch<T>(eventName: string, payload: T): Promise<void> {
    if (this.onlyFake && !this.onlyFake.has(eventName)) {
      await super.dispatch(eventName, payload);
      return;
    }
    this.dispatched.push({ event: eventName, payload: structuredClone(payload) });
  }

  dispatchedFor<T = unknown>(eventName: string): readonly T[] {
    return this.dispatched
      .filter((e) => e.event === eventName)
      .map((e) => e.payload as T);
  }

  assertDispatched(
    eventName: string,
    predicateOrTimes?: number | ((payload: unknown) => boolean),
  ): void {
    const matches = this.dispatched.filter((e) => e.event === eventName);
    if (typeof predicateOrTimes === "number") {
      this.assertDispatchedTimes(eventName, predicateOrTimes);
      return;
    }
    if (typeof predicateOrTimes === "function") {
      if (!matches.some((e) => predicateOrTimes(e.payload))) {
        throw new Error(
          `Expected event "${eventName}" to be dispatched matching predicate (saw ${matches.length} dispatch(es)).`,
        );
      }
      return;
    }
    if (matches.length === 0) {
      throw new Error(`Expected event "${eventName}" to be dispatched.`);
    }
  }

  assertDispatchedTimes(eventName: string, times = 1): void {
    const count = this.dispatched.filter((e) => e.event === eventName).length;
    if (count !== times) {
      throw new Error(
        `Expected event "${eventName}" to be dispatched ${times} time(s), got ${count}.`,
      );
    }
  }

  assertNotDispatched(eventName: string, predicate?: (payload: unknown) => boolean): void {
    const matches = this.dispatched.filter((e) => e.event === eventName);
    const hit = predicate ? matches.some((e) => predicate(e.payload)) : matches.length > 0;
    if (hit) {
      throw new Error(`Expected event "${eventName}" NOT to be dispatched.`);
    }
  }

  assertNothingDispatched(): void {
    if (this.dispatched.length > 0) {
      const names = this.dispatched.map((e) => e.event).join(", ");
      throw new Error(`Expected no events to be dispatched, but saw: [${names}].`);
    }
  }

  reset(): void {
    this.dispatched.length = 0;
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

export interface FeatureCheckRecord {
  readonly flag: string;
  readonly scope?: unknown;
  readonly scopeKey?: string;
  readonly result: boolean;
}

/**
 * Test fake for `FeatureManager` supporting preset flag states, check recording, and assertions.
 */
export class FeatureFake extends FeatureManager {
  readonly checked: FeatureCheckRecord[] = [];

  constructor(initialFlags: Record<string, boolean> = {}) {
    super();
    for (const [flag, state] of Object.entries(initialFlags)) {
      this.set(flag, state);
    }
  }

  set(flag: string, active: boolean, scopeKey = "*"): this {
    if (active) this.activate(flag, scopeKey);
    else this.deactivate(flag, scopeKey);
    return this;
  }

  override async active<S = unknown>(
    flag: string,
    scope?: S,
    scopeKey?: string,
  ): Promise<boolean> {
    const result = await super.active(flag, scope, scopeKey);
    this.checked.push({ flag, scope, scopeKey, result });
    return result;
  }

  async assertActive<S = unknown>(flag: string, scope?: S, scopeKey?: string): Promise<void> {
    const isActive = await super.active(flag, scope, scopeKey);
    if (!isActive) {
      throw new Error(`Expected feature flag "${flag}" to be active.`);
    }
  }

  async assertInactive<S = unknown>(flag: string, scope?: S, scopeKey?: string): Promise<void> {
    const isActive = await super.active(flag, scope, scopeKey);
    if (isActive) {
      throw new Error(`Expected feature flag "${flag}" to be inactive.`);
    }
  }

  assertChecked(flag: string, times?: number): void {
    const count = this.checked.filter((c) => c.flag === flag).length;
    if (times !== undefined) {
      if (count !== times) {
        throw new Error(
          `Expected feature flag "${flag}" to be checked ${times} time(s), got ${count}.`,
        );
      }
      return;
    }
    if (count === 0) {
      throw new Error(`Expected feature flag "${flag}" to have been checked.`);
    }
  }

  assertNotChecked(flag: string): void {
    const count = this.checked.filter((c) => c.flag === flag).length;
    if (count > 0) {
      throw new Error(`Expected feature flag "${flag}" NOT to be checked, but saw ${count} check(s).`);
    }
  }

  reset(): void {
    this.checked.length = 0;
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
    private readonly appKey = "tarva-key",
    private readonly appSecret = "tarva-secret",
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

  assertBroadcasted(
    channel: string,
    event: string,
    predicate?: (data: unknown) => boolean,
  ): void {
    const matches = this.sent.filter((e) => e.channel === channel && e.event === event);
    const ok = predicate ? matches.some((e) => predicate(e.data)) : matches.length > 0;
    if (!ok) {
      throw new Error(`Expected broadcast event "${event}" on channel "${channel}".`);
    }
  }
}

/**
 * Test fake for `BroadcastManager` with full broadcast assertions.
 */
export class BroadcastFake extends BroadcastManager {
  assertBroadcastedTimes(channel: string, event: string, times = 1): void {
    const count = this.sent.filter((e) => e.channel === channel && e.event === event).length;
    if (count !== times) {
      throw new Error(
        `Expected broadcast event "${event}" on channel "${channel}" ${times} time(s), got ${count}.`,
      );
    }
  }

  assertNotBroadcasted(channel: string, event?: string): void {
    const hit = this.sent.some(
      (e) => e.channel === channel && (event === undefined || e.event === event),
    );
    if (hit) {
      throw new Error(
        event !== undefined
          ? `Expected broadcast event "${event}" NOT to be sent on channel "${channel}".`
          : `Expected no broadcast events on channel "${channel}".`,
      );
    }
  }

  assertNothingBroadcasted(): void {
    if (this.sent.length > 0) {
      throw new Error(
        `Expected no broadcasts, but saw ${this.sent.length} event(s).`,
      );
    }
  }

  reset(): void {
    this.sent.length = 0;
  }
}
