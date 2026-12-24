import { createHmac } from "node:crypto";
import {
  Current,
  HttpException,
  TarvaResponse,
  type Handler,
  type TarvaRequest,
} from "@tarvajs/core";
import { DB, Schema, toSqlTimestamp, type Database } from "@tarvajs/database";

export type EventListener<T = unknown> = (payload: T, eventName?: string) => void | Promise<void>;

function compileWildcard(pattern: string): RegExp {
  const escaped = pattern.replace(/[.+?^${}()|[\]\\]/g, "\\$&").replace(/\*/g, ".*");
  return new RegExp(`^${escaped}$`);
}

function matchesEventPattern(pattern: string, eventName: string): boolean {
  if (pattern === "*" || pattern === eventName) return true;
  if (!pattern.includes("*")) return false;
  return compileWildcard(pattern).test(eventName);
}

interface ListenerEntry {
  readonly listener: EventListener;
  readonly afterCommit: boolean;
}

interface WildcardListenerEntry extends ListenerEntry {
  readonly pattern: string;
  readonly regex: RegExp;
}

export class EventBus {
  private readonly listeners = new Map<string, ListenerEntry[]>();
  private readonly wildcardListeners: WildcardListenerEntry[] = [];

  listen<T>(eventName: string, listener: EventListener<T>, opts?: { afterCommit?: boolean }): this {
    const entry: ListenerEntry = {
      listener: listener as EventListener,
      afterCommit: opts?.afterCommit ?? false,
    };
    if (eventName.includes("*")) {
      this.wildcardListeners.push({
        ...entry,
        pattern: eventName,
        regex: compileWildcard(eventName),
      });
      return this;
    }
    let list = this.listeners.get(eventName);
    if (!list) {
      list = [];
      this.listeners.set(eventName, list);
    }
    list.push(entry);
    return this;
  }

  async dispatch<T>(eventName: string, payload: T): Promise<void> {
    const exact = this.listeners.get(eventName);
    const matchedWildcards = this.wildcardListeners.filter((w) => w.regex.test(eventName));
    if ((!exact || exact.length === 0) && matchedWildcards.length === 0) return;

    const toRun: ListenerEntry[] = [
      ...(exact ?? []),
      ...matchedWildcards,
    ];

    for (const entry of toRun) {
      if (entry.afterCommit && Current.hasApp()) {
        try {
          await DB.afterCommit(() => entry.listener(payload, eventName));
          continue;
        } catch {
          // No DB bound; execute directly
        }
      }
      await entry.listener(payload, eventName);
    }
  }
}

export interface DispatchedEvent<T = unknown> {
  readonly event: string;
  readonly payload: T;
}

export interface EventFakeOptions {
  readonly only?: readonly string[];
  readonly except?: readonly string[];
}

/**
 * Test fake for `EventBus` that records dispatched events and provides Laravel-style assertions,
 * including `only` and `except` partial faking (with wildcard pattern support).
 */
export class EventFake extends EventBus {
  readonly dispatched: DispatchedEvent[] = [];
  private readonly onlyPatterns?: readonly string[];
  private readonly exceptPatterns?: readonly string[];

  constructor(eventsToFake?: readonly string[] | EventFakeOptions) {
    super();
    if (Array.isArray(eventsToFake)) {
      if (eventsToFake.length > 0) {
        this.onlyPatterns = [...eventsToFake];
      }
    } else if (eventsToFake && typeof eventsToFake === "object") {
      const opts = eventsToFake as EventFakeOptions;
      if (opts.only && opts.only.length > 0) {
        this.onlyPatterns = [...opts.only];
      }
      if (opts.except && opts.except.length > 0) {
        this.exceptPatterns = [...opts.except];
      }
    }
  }

  /** Creates an `EventFake` that only fakes the specified event names / wildcard patterns. */
  static only(...events: string[]): EventFake {
    return new EventFake({ only: events });
  }

  /** Creates an `EventFake` that fakes all events EXCEPT the specified names / wildcard patterns. */
  static except(...events: string[]): EventFake {
    return new EventFake({ except: events });
  }

  private shouldFake(eventName: string): boolean {
    if (this.onlyPatterns && !this.onlyPatterns.some((p) => matchesEventPattern(p, eventName))) {
      return false;
    }
    if (this.exceptPatterns && this.exceptPatterns.some((p) => matchesEventPattern(p, eventName))) {
      return false;
    }
    return true;
  }

  override async dispatch<T>(eventName: string, payload: T): Promise<void> {
    if (!this.shouldFake(eventName)) {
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

// ---- Feature Flags ----

export type FeatureResolver<S = unknown> = (scope: S) => unknown | Promise<unknown>;

export interface FeatureStore {
  get(flag: string, scopeKey: string): Promise<unknown | undefined>;
  set(flag: string, scopeKey: string, value: unknown): Promise<void>;
  delete(flag: string, scopeKey: string): Promise<boolean>;
  purge(flag?: string): Promise<void>;
  allForScope?(scopeKey: string): Promise<Record<string, unknown>>;
}

/**
 * SQL database-backed persistent `FeatureStore` (Laravel Pennant parity).
 */
export class DatabaseFeatureStore implements FeatureStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_features",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("feature_key", 255).primary();
      t.string("name", 191).index();
      t.string("scope", 191).index();
      t.text("value");
      t.timestamp("updated_at");
    });
  }

  private key(flag: string, scopeKey: string): string {
    // PostgreSQL text cannot hold a zero byte. The others keep theirs, which stored flags use.
    return `${flag}${this.db.dialect === "postgres" ? "\x1f" : "\0"}${scopeKey}`;
  }

  private nowIso(): string {
    return (Current.hasApp() ? Current.app().clock.now() : new Date()).toISOString();
  }

  async get(flag: string, scopeKey: string): Promise<unknown | undefined> {
    const row = await this.db
      .table(this.tableName)
      .where("feature_key", this.key(flag, scopeKey))
      .first();
    if (!row) return undefined;
    return JSON.parse(String(row["value"]));
  }

  async set(flag: string, scopeKey: string, value: unknown): Promise<void> {
    await this.db.table(this.tableName).upsert(
      {
        feature_key: this.key(flag, scopeKey),
        name: flag,
        scope: scopeKey,
        value: JSON.stringify(value),
        updated_at: toSqlTimestamp(this.nowIso()),
      },
      ["feature_key"],
    );
  }

  async delete(flag: string, scopeKey: string): Promise<boolean> {
    const deleted = await this.db
      .table(this.tableName)
      .where("feature_key", this.key(flag, scopeKey))
      .delete();
    return deleted > 0;
  }

  async purge(flag?: string): Promise<void> {
    const q = this.db.table(this.tableName);
    if (flag !== undefined) q.where("name", flag);
    await q.delete();
  }

  async allForScope(scopeKey: string): Promise<Record<string, unknown>> {
    const rows = await this.db.table(this.tableName).where("scope", scopeKey).get();
    const out: Record<string, unknown> = {};
    for (const r of rows) {
      out[String(r["name"])] = JSON.parse(String(r["value"]));
    }
    return out;
  }
}

function defaultSerializeScope(scope: unknown): string {
  if (scope === undefined || scope === null) return "*";
  if (typeof scope === "string" || typeof scope === "number" || typeof scope === "boolean") {
    return String(scope);
  }
  if (typeof scope === "object") {
    const rec = scope as Record<string, unknown>;
    if (rec["id"] !== undefined && rec["id"] !== null) {
      const ctor = (scope as { constructor?: { name?: string } }).constructor?.name;
      const prefix = ctor && ctor !== "Object" ? `${ctor}:` : "";
      return `${prefix}${String(rec["id"])}`;
    }
  }
  return JSON.stringify(scope);
}

/**
 * Scope-bound view over a `FeatureManager` (`featureManager.forScope(user)`).
 */
export class ScopedFeatureInteraction<S = unknown> {
  constructor(
    private readonly manager: FeatureManager,
    readonly scope: S,
    readonly scopeKey: string,
  ) {}

  active(flag: string): Promise<boolean> {
    return this.manager.active(flag, this.scope, this.scopeKey);
  }

  async inactive(flag: string): Promise<boolean> {
    return !(await this.active(flag));
  }

  value<T = unknown>(flag: string): Promise<T | undefined> {
    return this.manager.value<T>(flag, this.scope, this.scopeKey);
  }

  async all(flags: readonly string[]): Promise<Record<string, boolean>> {
    const out: Record<string, boolean> = {};
    for (const flag of flags) {
      out[flag] = await this.active(flag);
    }
    return out;
  }

  async someAreActive(flags: readonly string[]): Promise<boolean> {
    for (const flag of flags) {
      if (await this.active(flag)) return true;
    }
    return false;
  }

  async allAreActive(flags: readonly string[]): Promise<boolean> {
    for (const flag of flags) {
      if (!(await this.active(flag))) return false;
    }
    return true;
  }

  async activate(flag: string, value: unknown = true): Promise<void> {
    await this.manager.activateFor(flag, this.scopeKey, value);
  }

  async deactivate(flag: string): Promise<void> {
    await this.manager.deactivateFor(flag, this.scopeKey);
  }

  async forget(flag: string): Promise<void> {
    await this.manager.forget(flag, this.scopeKey);
  }

  async when<T>(
    flag: string,
    onActive: (val: unknown) => T | Promise<T>,
    onInactive?: () => T | Promise<T>,
  ): Promise<T | undefined> {
    const val = await this.value(flag);
    if (Boolean(val)) {
      return onActive(val);
    }
    return onInactive ? onInactive() : undefined;
  }
}

export class FeatureManager {
  private readonly resolvers = new Map<string, FeatureResolver>();
  private readonly overrides = new Map<string, unknown>();

  constructor(
    private readonly store?: FeatureStore,
    private readonly scopeSerializer: (scope: unknown) => string = defaultSerializeScope,
  ) {}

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

  /** Persists an active flag value (boolean or rich value) in memory and the backing `FeatureStore`. */
  async activateFor(flag: string, scopeKey = "*", value: unknown = true): Promise<void> {
    this.overrides.set(`${flag}:${scopeKey}`, value);
    if (this.store) {
      await this.store.set(flag, scopeKey, value);
    }
  }

  /** Persists a deactivated (`false`) flag state in memory and the backing `FeatureStore`. */
  async deactivateFor(flag: string, scopeKey = "*"): Promise<void> {
    this.overrides.set(`${flag}:${scopeKey}`, false);
    if (this.store) {
      await this.store.set(flag, scopeKey, false);
    }
  }

  /** Removes a stored flag decision for `scopeKey` so the resolver will be re-evaluated. */
  async forget(flag: string, scopeKey = "*"): Promise<void> {
    this.overrides.delete(`${flag}:${scopeKey}`);
    if (this.store) {
      await this.store.delete(flag, scopeKey);
    }
  }

  /** Purges all stored decisions for `flag` (or all flags when omitted). */
  async purge(flag?: string): Promise<void> {
    if (flag === undefined) {
      this.overrides.clear();
    } else {
      for (const key of [...this.overrides.keys()]) {
        if (key.startsWith(`${flag}:`)) this.overrides.delete(key);
      }
    }
    if (this.store) {
      await this.store.purge(flag);
    }
  }

  /** Returns a scoped interaction facade bound to `scope`. */
  forScope<S = unknown>(scope: S, scopeKey?: string): ScopedFeatureInteraction<S> {
    const resolvedKey = scopeKey ?? this.scopeSerializer(scope);
    return new ScopedFeatureInteraction(this, scope, resolvedKey);
  }

  async value<T = unknown, S = unknown>(
    flag: string,
    scope?: S,
    scopeKey?: string,
  ): Promise<T | undefined> {
    const effectiveScopeKey = scopeKey ?? (scope !== undefined ? this.scopeSerializer(scope) : undefined);

    if (effectiveScopeKey !== undefined && this.overrides.has(`${flag}:${effectiveScopeKey}`)) {
      return this.overrides.get(`${flag}:${effectiveScopeKey}`) as T;
    }
    if (this.overrides.has(`${flag}:*`)) {
      return this.overrides.get(`${flag}:*`) as T;
    }

    if (this.store) {
      if (effectiveScopeKey !== undefined) {
        const stored = await this.store.get(flag, effectiveScopeKey);
        if (stored !== undefined) return stored as T;
      }
      const globalStored = await this.store.get(flag, "*");
      if (globalStored !== undefined) return globalStored as T;
    }

    const resolver = this.resolvers.get(flag);
    if (!resolver) return undefined;
    const resolved = await resolver(scope);
    if (this.store && resolved !== undefined) {
      await this.store.set(flag, effectiveScopeKey ?? "*", resolved);
    }
    return resolved as T;
  }

  async active<S = unknown>(flag: string, scope?: S, scopeKey?: string): Promise<boolean> {
    const val = await this.value(flag, scope, scopeKey);
    return Boolean(val);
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

// ---- Broadcasting ----

export interface BroadcastEvent {
  readonly channel: string;
  readonly event: string;
  readonly data: unknown;
}

export type ChannelAuthorizer = (
  req: TarvaRequest,
  params: Record<string, string>,
) => boolean | Record<string, unknown> | null | undefined | Promise<boolean | Record<string, unknown> | null | undefined>;

interface ChannelRule {
  readonly pattern: string;
  readonly regex: RegExp;
  readonly paramNames: readonly string[];
  readonly authorizer: ChannelAuthorizer;
}

function compileChannelPattern(pattern: string): { regex: RegExp; paramNames: string[] } {
  const paramNames: string[] = [];
  let regexStr = "^";
  let i = 0;
  while (i < pattern.length) {
    if (pattern[i] === "{") {
      const close = pattern.indexOf("}", i + 1);
      if (close > i + 1) {
        const name = pattern.slice(i + 1, close).trim();
        paramNames.push(name);
        regexStr += "([^.]+)";
        i = close + 1;
        continue;
      }
    }
    const ch = pattern[i]!;
    if (ch === "*") {
      regexStr += ".*";
    } else {
      regexStr += ch.replace(/[.+?^${}()|[\]\\]/g, "\\$&");
    }
    i++;
  }
  regexStr += "$";
  return { regex: new RegExp(regexStr), paramNames };
}

function stripChannelPrefix(channelName: string): string {
  if (channelName.startsWith("private-")) return channelName.slice("private-".length);
  if (channelName.startsWith("presence-")) return channelName.slice("presence-".length);
  return channelName;
}

function parseBroadcastAuthBody(req: TarvaRequest): { socketId?: string; channelName?: string } {
  const ct = (req.header("content-type") ?? "").toLowerCase();
  if (req.body.byteLength > 0) {
    const raw = req.text();
    if (ct.includes("application/json")) {
      try {
        const obj = JSON.parse(raw) as Record<string, unknown>;
        return {
          socketId: typeof obj["socket_id"] === "string" ? obj["socket_id"] : undefined,
          channelName: typeof obj["channel_name"] === "string" ? obj["channel_name"] : undefined,
        };
      } catch {
        return {};
      }
    }
    if (ct.includes("application/x-www-form-urlencoded")) {
      const sp = new URLSearchParams(raw);
      return {
        socketId: sp.get("socket_id") ?? undefined,
        channelName: sp.get("channel_name") ?? undefined,
      };
    }
    // Fallback: try JSON first, then form-urlencoded
    const trimmed = raw.trim();
    if (trimmed.startsWith("{")) {
      try {
        const obj = JSON.parse(trimmed) as Record<string, unknown>;
        return {
          socketId: typeof obj["socket_id"] === "string" ? obj["socket_id"] : undefined,
          channelName: typeof obj["channel_name"] === "string" ? obj["channel_name"] : undefined,
        };
      } catch {
        return {};
      }
    }
    const sp = new URLSearchParams(trimmed);
    return {
      socketId: sp.get("socket_id") ?? undefined,
      channelName: sp.get("channel_name") ?? undefined,
    };
  }
  return {
    socketId: req.query("socket_id"),
    channelName: req.query("channel_name"),
  };
}

/**
 * Pusher / Laravel Reverb v7 compatible broadcaster + channel authorization handler + test fake.
 */
export class BroadcastManager {
  readonly sent: BroadcastEvent[] = [];
  private readonly channelRules: ChannelRule[] = [];

  constructor(
    private readonly appKey = "tarva-key",
    private readonly appSecret = "tarva-secret",
  ) {}

  async publish(channel: string, event: string, data: unknown): Promise<void> {
    this.sent.push({ channel, event, data: structuredClone(data) });
  }

  /**
   * Registers an authorization callback for a private or presence channel pattern
   * (e.g. `"orders.{id}"`, matching `"private-orders.42"` or `"presence-orders.42"`).
   */
  channel(pattern: string, authorizer: ChannelAuthorizer): this {
    const cleanPattern = stripChannelPrefix(pattern);
    const { regex, paramNames } = compileChannelPattern(cleanPattern);
    this.channelRules.push({ pattern: cleanPattern, regex, paramNames, authorizer });
    return this;
  }

  /** Evaluates registered channel authorizers against `channelName`. */
  async authorizeChannel(
    req: TarvaRequest,
    channelName: string,
  ): Promise<boolean | Record<string, unknown>> {
    const normalized = stripChannelPrefix(channelName);
    for (const rule of this.channelRules) {
      const m = rule.regex.exec(normalized);
      if (!m) continue;
      const params: Record<string, string> = {};
      for (let i = 0; i < rule.paramNames.length; i++) {
        params[rule.paramNames[i]!] = m[i + 1]!;
      }
      const result = await rule.authorizer(req, params);
      if (!result) return false;
      return result;
    }
    return false;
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

  /**
   * Returns a Tarva HTTP `Handler` for `POST /broadcasting/auth` that authorizes private and
   * presence channel subscriptions and signs Pusher/Reverb HMAC-SHA256 auth responses.
   */
  authHandler(): Handler {
    return async (req) => {
      const { socketId, channelName } = parseBroadcastAuthBody(req);
      if (!socketId || !channelName) {
        throw HttpException.badRequest("Both socket_id and channel_name are required.");
      }

      const authResult = await this.authorizeChannel(req, channelName);
      if (!authResult) {
        throw HttpException.forbidden("Channel subscription unauthorized.");
      }

      if (channelName.startsWith("presence-")) {
        if (typeof authResult !== "object" || authResult === null) {
          throw HttpException.forbidden("Presence channel authorizer must return user data.");
        }
        let channelData: Record<string, unknown>;
        if ("user_id" in authResult) {
          channelData = authResult;
        } else if ("id" in authResult) {
          const { id, ...rest } = authResult;
          channelData = {
            user_id: String(id),
            ...(Object.keys(rest).length > 0 ? { user_info: rest } : {}),
          };
        } else {
          channelData = authResult;
        }
        return TarvaResponse.json(this.authenticateChannel(socketId, channelName, channelData), 200);
      }

      return TarvaResponse.json(this.authenticateChannel(socketId, channelName), 200);
    };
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
