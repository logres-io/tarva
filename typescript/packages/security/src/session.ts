import { createHash, randomBytes, randomInt } from "node:crypto";
import { mkdir, readdir, readFile, rename, unlink, writeFile } from "node:fs/promises";
import path from "node:path";
import {
  Cookie,
  Current,
  HttpException,
  Str,
  type CookieOptions,
  type Middleware,
  type MiddlewareRef,
  type MiddlewareRegistry,
  type TarvaRequest,
  type TarvaResponse,
} from "@tarvajs/core";
import { Schema, type Database } from "@tarvajs/database";
import { constantTimeEquals, type Encrypter } from "./crypto.js";

export const AUTH_QUEUED_COOKIES_ATTR = "tarva.auth.queuedCookies";
const SESSION_ATTR = "tarva.session";
const ENCRYPTED_SESSION_KEY = "__tarva_encrypted__";
const FORBIDDEN_SEGMENTS = new Set(["__proto__", "constructor", "prototype"]);

export interface SessionData {
  readonly values: Record<string, unknown>;
  readonly flash: Record<string, unknown>;
  readonly csrfToken: string;
  readonly userId?: string;
}

export interface SessionStore {
  read(id: string): Promise<SessionData | undefined>;
  write(id: string, data: SessionData, ttlSeconds: number): Promise<void>;
  /**
   * Makes the session `id` last `ttlSeconds` from now without changing its data. Resolves to false
   * when there is no such session. Without this method, `startSession` reads and writes it again.
   */
  touch?(id: string, ttlSeconds: number): Promise<boolean>;
  destroy(id: string): Promise<void>;
  destroyOthers?(currentId: string, userId: string): Promise<number>;
  gc?(ttlSeconds?: number): Promise<number>;
}

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

function isPlainRecord(v: unknown): v is Record<string, unknown> {
  return v !== null && typeof v === "object" && !Array.isArray(v);
}

/** Extracts the authenticated user ID from a `SessionData` payload (supports `AuthSession` and `_user_id`). */
export function extractSessionUserId(data: SessionData): string | undefined {
  if (typeof data.userId === "string" && data.userId.length > 0) {
    return data.userId;
  }
  const explicit = data.values["_user_id"];
  if (typeof explicit === "string" && explicit.length > 0) {
    return explicit;
  }
  const auth = data.values["_auth_principal"];
  if (isPlainRecord(auth)) {
    if (typeof auth["id"] === "string" && auth["id"].length > 0) {
      return auth["id"];
    }
    const principal = auth["principal"];
    if (isPlainRecord(principal) && typeof principal["id"] === "string" && principal["id"].length > 0) {
      return principal["id"];
    }
  }
  return undefined;
}

export class MemorySessionStore implements SessionStore {
  private readonly entries = new Map<string, { data: SessionData; expiresAt: number }>();

  async read(id: string): Promise<SessionData | undefined> {
    const entry = this.entries.get(id);
    if (!entry) return undefined;
    if (nowMs() > entry.expiresAt) {
      this.entries.delete(id);
      return undefined;
    }
    return structuredClone(entry.data);
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    this.entries.set(id, {
      data: structuredClone(data),
      expiresAt: nowMs() + ttlSeconds * 1000,
    });
  }

  async touch(id: string, ttlSeconds: number): Promise<boolean> {
    const entry = this.entries.get(id);
    if (!entry) return false;
    entry.expiresAt = nowMs() + ttlSeconds * 1000;
    return true;
  }

  async destroy(id: string): Promise<void> {
    this.entries.delete(id);
  }

  async destroyOthers(currentId: string, userId: string): Promise<number> {
    let removed = 0;
    for (const [id, entry] of this.entries.entries()) {
      if (id === currentId) continue;
      if (extractSessionUserId(entry.data) === userId) {
        this.entries.delete(id);
        removed++;
      }
    }
    return removed;
  }

  async gc(): Promise<number> {
    const current = nowMs();
    let removed = 0;
    for (const [id, entry] of this.entries.entries()) {
      if (current > entry.expiresAt) {
        this.entries.delete(id);
        removed++;
      }
    }
    return removed;
  }
}

export class DatabaseSessionStore implements SessionStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_sessions",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 128).primary();
      t.longText("payload");
      t.bigInteger("expires_at").index();
    });
  }

  async read(id: string): Promise<SessionData | undefined> {
    const row = await this.db.table(this.tableName).where("id", id).first();
    if (!row) return undefined;
    const nowSec = Math.floor(nowMs() / 1000);
    if (Number(row["expires_at"]) < nowSec) {
      await this.destroy(id);
      return undefined;
    }
    return JSON.parse(String(row["payload"])) as SessionData;
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    const nowSec = Math.floor(nowMs() / 1000);
    await this.db.table(this.tableName).upsert(
      {
        id,
        payload: JSON.stringify(data),
        expires_at: nowSec + ttlSeconds,
      },
      ["id"],
    );
  }

  async touch(id: string, ttlSeconds: number): Promise<boolean> {
    const expiresAt = Math.floor(nowMs() / 1000) + ttlSeconds;
    const row = this.db.table(this.tableName).where("id", id);
    if ((await row.update({ expires_at: expiresAt })) > 0) return true;
    // MySQL counts only the rows that changed, and this one may already have had that time.
    return this.db.table(this.tableName).where("id", id).exists();
  }

  async destroy(id: string): Promise<void> {
    await this.db.table(this.tableName).where("id", id).delete();
  }

  async destroyOthers(currentId: string, userId: string): Promise<number> {
    const rows = await this.db.table(this.tableName).where("id", "!=", currentId).get();
    let removed = 0;
    for (const row of rows) {
      try {
        const parsed = JSON.parse(String(row["payload"])) as SessionData;
        if (extractSessionUserId(parsed) === userId) {
          await this.db.table(this.tableName).where("id", String(row["id"])).delete();
          removed++;
        }
      } catch {
        // Ignore unparseable rows
      }
    }
    return removed;
  }

  async gc(): Promise<number> {
    const nowSec = Math.floor(nowMs() / 1000);
    const expired = await this.db.table(this.tableName).where("expires_at", "<", nowSec).get();
    if (expired.length === 0) return 0;
    await this.db.table(this.tableName).where("expires_at", "<", nowSec).delete();
    return expired.length;
  }
}

interface StoredFileSessionRecord {
  readonly id: string;
  readonly expiresAt: number;
  readonly data: SessionData;
}

/**
 * File-backed session store using atomic temp-file + rename writes, TTL expiration,
 * `destroyOthers(currentId, userId)`, and `gc()` cleanup.
 */
export class FileSessionStore implements SessionStore {
  private readonly dirPath: string;
  private readonly prefix: string;

  constructor(directory: string, options: { readonly prefix?: string } = {}) {
    this.dirPath = path.resolve(directory);
    this.prefix = options.prefix ?? "sess_";
  }

  private filePathFor(id: string): string {
    const safe = /^[A-Za-z0-9_-]{1,128}$/.test(id)
      ? id
      : createHash("sha256").update(id, "utf8").digest("hex");
    return path.join(this.dirPath, `${this.prefix}${safe}.json`);
  }

  async read(id: string): Promise<SessionData | undefined> {
    const target = this.filePathFor(id);
    let raw: string;
    try {
      raw = await readFile(target, "utf8");
    } catch {
      return undefined;
    }
    let record: StoredFileSessionRecord;
    try {
      record = JSON.parse(raw) as StoredFileSessionRecord;
    } catch {
      return undefined;
    }
    if (nowMs() > record.expiresAt) {
      await this.destroy(id);
      return undefined;
    }
    return structuredClone(record.data);
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    await mkdir(this.dirPath, { recursive: true });
    const target = this.filePathFor(id);
    const tmp = `${target}.${process.pid}.${randomBytes(6).toString("hex")}.tmp`;
    const record: StoredFileSessionRecord = {
      id,
      expiresAt: nowMs() + ttlSeconds * 1000,
      data,
    };
    await writeFile(tmp, JSON.stringify(record), "utf8");
    await rename(tmp, target);
  }

  async touch(id: string, ttlSeconds: number): Promise<boolean> {
    const data = await this.read(id);
    if (!data) return false;
    await this.write(id, data, ttlSeconds);
    return true;
  }

  async destroy(id: string): Promise<void> {
    try {
      await unlink(this.filePathFor(id));
    } catch {
      // Already absent
    }
  }

  async destroyOthers(currentId: string, userId: string): Promise<number> {
    let files: string[];
    try {
      files = await readdir(this.dirPath);
    } catch {
      return 0;
    }
    let removed = 0;
    for (const name of files) {
      if (!name.startsWith(this.prefix) || !name.endsWith(".json")) continue;
      const fullPath = path.join(this.dirPath, name);
      try {
        const raw = await readFile(fullPath, "utf8");
        const record = JSON.parse(raw) as StoredFileSessionRecord;
        if (record.id !== currentId && extractSessionUserId(record.data) === userId) {
          await unlink(fullPath);
          removed++;
        }
      } catch {
        // Skip unreadable or concurrent files
      }
    }
    return removed;
  }

  async gc(): Promise<number> {
    let files: string[];
    try {
      files = await readdir(this.dirPath);
    } catch {
      return 0;
    }
    const current = nowMs();
    let removed = 0;
    for (const name of files) {
      if (!name.startsWith(this.prefix) || !name.endsWith(".json")) continue;
      const fullPath = path.join(this.dirPath, name);
      try {
        const raw = await readFile(fullPath, "utf8");
        const record = JSON.parse(raw) as StoredFileSessionRecord;
        if (current > record.expiresAt) {
          await unlink(fullPath);
          removed++;
        }
      } catch {
        // Skip unreadable or concurrent files
      }
    }
    return removed;
  }
}

interface CookieSessionPayload {
  readonly id: string;
  readonly expiresAt: number;
  readonly data: SessionData;
}

/**
 * Stateless encrypted-cookie session store enforcing a strict 4 KB cookie payload size limit.
 * Works directly with `startSession({ store: new CookieSessionStore(encrypter) })` and standalone.
 */
export class CookieSessionStore implements SessionStore {
  static readonly MAX_COOKIE_BYTES = 4096;

  readonly maxBytes: number;
  private readonly encodedById = new Map<string, string>();

  constructor(
    private readonly encrypter: Encrypter,
    options: { readonly maxBytes?: number } = {},
  ) {
    this.maxBytes = options.maxBytes ?? CookieSessionStore.MAX_COOKIE_BYTES;
  }

  encode(id: string, data: SessionData, ttlSeconds: number): string {
    const payload: CookieSessionPayload = {
      id,
      expiresAt: nowMs() + ttlSeconds * 1000,
      data,
    };
    const encrypted = this.encrypter.encrypt(JSON.stringify(payload));
    const byteLength = Buffer.byteLength(encrypted, "utf8");
    if (byteLength > this.maxBytes) {
      throw new Error(
        `Cookie session payload exceeds maximum size of ${this.maxBytes} bytes (got ${byteLength} bytes).`,
      );
    }
    return encrypted;
  }

  decode(cookieValue: string): CookieSessionPayload | undefined {
    let parsed: CookieSessionPayload;
    try {
      parsed = JSON.parse(this.encrypter.decrypt(cookieValue)) as CookieSessionPayload;
    } catch {
      return undefined;
    }
    if (
      !parsed ||
      typeof parsed.id !== "string" ||
      typeof parsed.expiresAt !== "number" ||
      !parsed.data ||
      nowMs() > parsed.expiresAt
    ) {
      return undefined;
    }
    return parsed;
  }

  async read(idOrCookieValue: string): Promise<SessionData | undefined> {
    const raw = this.encodedById.get(idOrCookieValue) ?? idOrCookieValue;
    const decoded = this.decode(raw);
    return decoded ? structuredClone(decoded.data) : undefined;
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    const encoded = this.encode(id, data, ttlSeconds);
    this.encodedById.set(id, encoded);
  }

  async destroy(id: string): Promise<void> {
    this.encodedById.delete(id);
  }
}

/**
 * Wraps any `SessionStore` to encrypt session data at rest using `Encrypter` (`SESSION_ENCRYPT`).
 */
export class EncryptedSessionStore implements SessionStore {
  constructor(
    private readonly inner: SessionStore,
    private readonly encrypter: Encrypter,
  ) {}

  async read(id: string): Promise<SessionData | undefined> {
    const stored = await this.inner.read(id);
    if (!stored) return undefined;
    const ciphertext = stored.values[ENCRYPTED_SESSION_KEY];
    if (typeof ciphertext !== "string") {
      return stored;
    }
    try {
      return JSON.parse(this.encrypter.decrypt(ciphertext)) as SessionData;
    } catch {
      return undefined;
    }
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    const userId = extractSessionUserId(data);
    const ciphertext = this.encrypter.encrypt(JSON.stringify(data));
    const envelope: SessionData = {
      values: { [ENCRYPTED_SESSION_KEY]: ciphertext },
      flash: {},
      csrfToken: "",
      ...(userId !== undefined ? { userId } : {}),
    };
    await this.inner.write(id, envelope, ttlSeconds);
  }

  touch(id: string, ttlSeconds: number): Promise<boolean> {
    return touchSession(this.inner, id, ttlSeconds);
  }

  destroy(id: string): Promise<void> {
    return this.inner.destroy(id);
  }

  destroyOthers(currentId: string, userId: string): Promise<number> {
    return this.inner.destroyOthers
      ? this.inner.destroyOthers(currentId, userId)
      : Promise.resolve(0);
  }

  gc(ttlSeconds?: number): Promise<number> {
    return this.inner.gc ? this.inner.gc(ttlSeconds) : Promise.resolve(0);
  }
}

async function touchSession(
  store: SessionStore,
  id: string,
  ttlSeconds: number,
): Promise<boolean> {
  if (store.touch) return store.touch(id, ttlSeconds);
  // Read again, so that a change another request made in the meantime is kept.
  const data = await store.read(id);
  if (!data) return false;
  await store.write(id, data, ttlSeconds);
  return true;
}

function getNestedValue(
  obj: Record<string, unknown>,
  key: string,
): { readonly found: boolean; readonly value: unknown } {
  if (Object.prototype.hasOwnProperty.call(obj, key)) {
    return { found: true, value: obj[key] };
  }
  if (!key.includes(".")) {
    return { found: false, value: undefined };
  }
  const segments = key.split(".");
  let cur: unknown = obj;
  for (const seg of segments) {
    if (FORBIDDEN_SEGMENTS.has(seg)) return { found: false, value: undefined };
    if (!isPlainRecord(cur) || !Object.prototype.hasOwnProperty.call(cur, seg)) {
      return { found: false, value: undefined };
    }
    cur = cur[seg];
  }
  return { found: true, value: cur };
}

function setNestedValue(obj: Record<string, unknown>, key: string, value: unknown): void {
  if (!key.includes(".")) {
    if (FORBIDDEN_SEGMENTS.has(key)) return;
    obj[key] = value;
    return;
  }
  const segments = key.split(".");
  for (const seg of segments) {
    if (FORBIDDEN_SEGMENTS.has(seg)) {
      throw new Error(`Invalid session key segment '${seg}'.`);
    }
  }
  // Remove any legacy flat key with the same dotted name so reads remain unambiguous.
  if (Object.prototype.hasOwnProperty.call(obj, key)) {
    delete obj[key];
  }
  let cur: Record<string, unknown> = obj;
  for (let i = 0; i < segments.length - 1; i++) {
    const seg = segments[i]!;
    const existing = cur[seg];
    if (!isPlainRecord(existing)) {
      cur[seg] = {};
    }
    cur = cur[seg] as Record<string, unknown>;
  }
  cur[segments[segments.length - 1]!] = value;
}

function deleteNestedValue(obj: Record<string, unknown>, key: string): boolean {
  let deleted = false;
  if (Object.prototype.hasOwnProperty.call(obj, key)) {
    delete obj[key];
    deleted = true;
  }
  if (!key.includes(".")) {
    return deleted;
  }
  const segments = key.split(".");
  let cur: Record<string, unknown> = obj;
  for (let i = 0; i < segments.length - 1; i++) {
    const seg = segments[i]!;
    if (FORBIDDEN_SEGMENTS.has(seg)) return deleted;
    const next = cur[seg];
    if (!isPlainRecord(next)) return deleted;
    cur = next;
  }
  const last = segments[segments.length - 1]!;
  if (!FORBIDDEN_SEGMENTS.has(last) && Object.prototype.hasOwnProperty.call(cur, last)) {
    delete cur[last];
    deleted = true;
  }
  return deleted;
}

export class Session {
  private idValue: string;
  private values: Record<string, unknown>;
  private readonly incomingFlash: Record<string, unknown>;
  private nextFlash: Record<string, unknown> = {};
  private csrf: string;
  private dirty = false;
  private regenerated = false;
  private destroyedId: string | undefined;
  private readonly storeRef?: SessionStore;

  constructor(id: string, data?: SessionData, storeRef?: SessionStore) {
    this.idValue = id;
    this.values = data ? structuredClone(data.values) : {};
    this.incomingFlash = data ? structuredClone(data.flash) : {};
    this.csrf = data?.csrfToken ?? randomBytes(32).toString("base64url");
    this.storeRef = storeRef;
    if (!data) this.dirty = true;
    if (Object.keys(this.incomingFlash).length > 0) this.dirty = true;
  }

  static current(): Session {
    const s = Current.requestAttribute<Session>(SESSION_ATTR);
    if (!s) {
      throw new Error("No active session in request scope. Did you register startSession middleware?");
    }
    return s;
  }

  static maybeCurrent(): Session | undefined {
    return Current.requestAttribute<Session>(SESSION_ATTR);
  }

  get id(): string {
    return this.idValue;
  }

  get csrfToken(): string {
    return this.csrf;
  }

  get<T = unknown>(key: string): T | undefined;
  get<T = unknown>(key: string, defaultValue: T): T;
  get<T = unknown>(key: string, defaultValue?: T): T | undefined {
    const fromValues = getNestedValue(this.values, key);
    if (fromValues.found) return fromValues.value as T;
    const fromFlash = getNestedValue(this.incomingFlash, key);
    if (fromFlash.found) return fromFlash.value as T;
    return defaultValue;
  }

  has(key: string): boolean {
    const fromValues = getNestedValue(this.values, key);
    if (fromValues.found && fromValues.value !== undefined && fromValues.value !== null) {
      return true;
    }
    const fromFlash = getNestedValue(this.incomingFlash, key);
    return fromFlash.found && fromFlash.value !== undefined && fromFlash.value !== null;
  }

  all(): Record<string, unknown> {
    return { ...this.incomingFlash, ...this.values };
  }

  put(key: string, value: unknown): void {
    setNestedValue(this.values, key, value);
    this.dirty = true;
  }

  forget(key: string): void {
    deleteNestedValue(this.values, key);
    deleteNestedValue(this.incomingFlash, key);
    this.dirty = true;
  }

  pull<T = unknown>(key: string): T | undefined;
  pull<T = unknown>(key: string, defaultValue: T): T;
  pull<T = unknown>(key: string, defaultValue?: T): T | undefined {
    const val = this.get<T>(key);
    this.forget(key);
    return val === undefined ? defaultValue : val;
  }

  flash(key: string, value: unknown): void {
    this.nextFlash[key] = value;
    this.dirty = true;
  }

  /** Keeps all incoming flash data alive for one additional request. */
  reflash(): void {
    for (const [k, v] of Object.entries(this.incomingFlash)) {
      if (!Object.prototype.hasOwnProperty.call(this.nextFlash, k)) {
        this.nextFlash[k] = structuredClone(v);
      }
    }
    this.dirty = true;
  }

  /** Keeps only the specified incoming flash keys alive for one additional request. */
  keep(...keys: (string | readonly string[])[]): void {
    const flat: string[] = [];
    for (const k of keys) {
      if (Array.isArray(k)) flat.push(...k);
      else flat.push(k as string);
    }
    for (const key of flat) {
      if (Object.prototype.hasOwnProperty.call(this.incomingFlash, key)) {
        this.nextFlash[key] = structuredClone(this.incomingFlash[key]);
        this.dirty = true;
      }
    }
  }

  /** Destroys all other sessions for the current (or specified) user on supporting stores. */
  async destroyOthers(userId?: string): Promise<number> {
    if (!this.storeRef?.destroyOthers) return 0;
    const resolved = userId ?? extractSessionUserId(this._serialize());
    if (!resolved) return 0;
    return this.storeRef.destroyOthers(this.idValue, resolved);
  }

  regenerate(): void {
    // The first id is the one in the store, when the id changes twice in one request.
    this.destroyedId ??= this.idValue;
    this.idValue = randomBytes(32).toString("base64url");
    this.csrf = randomBytes(32).toString("base64url");
    this.regenerated = true;
    this.dirty = true;
  }

  invalidate(): void {
    // The first id is the one in the store, when the id changes twice in one request.
    this.destroyedId ??= this.idValue;
    this.values = {};
    this.nextFlash = {};
    this.idValue = randomBytes(32).toString("base64url");
    this.csrf = randomBytes(32).toString("base64url");
    this.regenerated = true;
    this.dirty = true;
  }

  /** @internal */
  _needsSave(): boolean {
    return this.dirty || this.regenerated;
  }

  /** @internal */
  _destroyedId(): string | undefined {
    return this.destroyedId;
  }

  /** @internal */
  _incomingFlash(): Record<string, unknown> {
    return { ...this.incomingFlash };
  }

  /** @internal */
  _serialize(): SessionData {
    const data: SessionData = {
      values: this.values,
      flash: this.nextFlash,
      csrfToken: this.csrf,
    };
    const userId = extractSessionUserId(data);
    return userId !== undefined ? { ...data, userId } : data;
  }
}

export interface SessionMiddlewareOptions {
  readonly store: SessionStore;
  readonly cookieName?: string;
  readonly ttlSeconds?: number;
  readonly cookieOptions?: Omit<CookieOptions, "maxAgeSeconds">;
  /** Encrypt session payloads at rest (defaults to `SESSION_ENCRYPT` env config if set). */
  readonly encrypt?: boolean;
  /** Encrypter used when `encrypt: true` or `SESSION_ENCRYPT=true`. */
  readonly encrypter?: Encrypter;
  /** Probabilistic garbage collection lottery `[hits, outOf]` (e.g. `[2, 100]` or `[1, 1]`). */
  readonly lottery?: readonly [number, number];
}

function shouldRunGcLottery(lottery: readonly [number, number] | undefined): boolean {
  if (!lottery) return false;
  const [hits, outOf] = lottery;
  if (hits <= 0 || outOf <= 0) return false;
  if (hits >= outOf) return true;
  return randomInt(outOf) < hits;
}

function flushQueuedAuthCookies(res: TarvaResponse): TarvaResponse {
  const queued = Current.requestAttribute<Cookie[]>(AUTH_QUEUED_COOKIES_ATTR);
  if (!queued || queued.length === 0) return res;
  let out = res;
  for (const cookie of queued) {
    out = out.withCookie(cookie);
  }
  queued.length = 0;
  return out;
}

export function startSession(options: SessionMiddlewareOptions): Middleware {
  const cookieName = options.cookieName ?? "tarva_session";
  const ttlSeconds = options.ttlSeconds ?? 7200;

  return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
    const encryptEnabled =
      options.encrypt ??
      (Current.hasApp() ? Current.app().config.bool("SESSION_ENCRYPT", false) : false);

    let activeStore: SessionStore = options.store;
    const isCookieStore = options.store instanceof CookieSessionStore;
    if (encryptEnabled && !isCookieStore) {
      if (!options.encrypter) {
        throw new Error(
          "Session encryption is enabled (encrypt: true / SESSION_ENCRYPT=true) but no encrypter was provided.",
        );
      }
      activeStore = new EncryptedSessionStore(options.store, options.encrypter);
    }

    const rawCookie = req.cookie(cookieName);
    let loaded: SessionData | undefined;
    let sessionId: string;
    let cookieExpiresAt = 0;

    if (isCookieStore) {
      const decoded = rawCookie ? (options.store as CookieSessionStore).decode(rawCookie) : undefined;
      if (decoded) {
        loaded = decoded.data;
        sessionId = decoded.id;
        cookieExpiresAt = decoded.expiresAt;
      } else {
        sessionId = randomBytes(32).toString("base64url");
      }
    } else {
      loaded = rawCookie ? await activeStore.read(rawCookie) : undefined;
      sessionId = loaded && rawCookie ? rawCookie : randomBytes(32).toString("base64url");
    }

    const session = new Session(sessionId, loaded, activeStore);
    const seed = Current.requestAttribute<Record<string, unknown>>("tarva.testing.sessionSeed");
    if (seed) {
      for (const [k, v] of Object.entries(seed)) {
        session.put(k, v);
      }
    }
    Current.setRequestAttribute(SESSION_ATTR, session);

    let res = await next(req);

    const oldId = session._destroyedId();
    if (oldId && !isCookieStore) {
      await activeStore.destroy(oldId);
    }

    // The lifetime counts from the last request. A cookie session is sent again only once a minute,
    // as the answer to a slower request would otherwise put back the data from before a change.
    const save = session._needsSave() || !loaded;
    const renew = isCookieStore
      ? cookieExpiresAt - nowMs() <= ttlSeconds * 1000 - Math.min(60_000, ttlSeconds * 100)
      : !save && (await touchSession(activeStore, session.id, ttlSeconds));

    if (save || renew) {
      let cookieValue: string;
      if (isCookieStore) {
        cookieValue = (options.store as CookieSessionStore).encode(
          session.id,
          session._serialize(),
          ttlSeconds,
        );
      } else {
        if (save) await activeStore.write(session.id, session._serialize(), ttlSeconds);
        cookieValue = session.id;
      }
      res = res.withCookie(
        new Cookie(cookieName, cookieValue, {
          httpOnly: true,
          sameSite: "Lax",
          path: "/",
          maxAgeSeconds: ttlSeconds,
          ...options.cookieOptions,
        }),
      );
    }

    res = flushQueuedAuthCookies(res);

    if (shouldRunGcLottery(options.lottery) && activeStore.gc) {
      await activeStore.gc(ttlSeconds);
    }

    return res;
  };
}

export interface CsrfOptions {
  readonly exceptPaths?: readonly string[];
  /** Allows requests marked `Sec-Fetch-Site: same-site` (for applications spanning subdomains). */
  readonly allowSameSite?: boolean;
  /** Optional cookie attributes for the `XSRF-TOKEN` cookie (`httpOnly` is always `false`). */
  readonly cookieOptions?: Omit<CookieOptions, "httpOnly" | "maxAgeSeconds">;
}

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

function isExcludedPath(pathStr: string, patterns: readonly string[]): boolean {
  const cleanPath = pathStr.replace(/^\/+/, "");
  for (const pattern of patterns) {
    const cleanPattern = pattern.replace(/^\/+/, "");
    if (cleanPattern.includes("*")) {
      if (Str.isMatch(cleanPattern, cleanPath)) return true;
    } else {
      const trimmed = cleanPattern.replace(/\/+$/, "");
      if (trimmed === "") {
        if (cleanPath === "") return true;
      } else if (cleanPath === trimmed || cleanPath.startsWith(`${trimmed}/`)) {
        return true;
      }
    }
  }
  return false;
}

function tokenFromRequest(req: TarvaRequest): string | undefined {
  const headerToken = req.header("x-csrf-token") ?? req.header("x-xsrf-token");
  if (headerToken) return headerToken;
  const ct = req.header("content-type")?.toLowerCase() ?? "";
  if (ct.includes("application/x-www-form-urlencoded") || req.isMultipart()) {
    const formToken = req.form()["_token"];
    if (formToken) return formToken;
  } else if (req.isJson() && req.body.byteLength > 0) {
    try {
      const parsed = req.json<Record<string, unknown>>();
      if (parsed && typeof parsed === "object" && typeof parsed["_token"] === "string") {
        return parsed["_token"];
      }
    } catch {
      // Malformed JSON body does not supply a CSRF token.
    }
  }
  return undefined;
}

/**
 * Verifies CSRF protection for state-changing session requests (matching Tarva Java's
 * `PreventRequestForgery`):
 * 1. Passes if `Sec-Fetch-Site` is `same-origin` (or `same-site` when `allowSameSite` is enabled).
 * 2. Otherwise requires the session CSRF token via `X-CSRF-TOKEN`, `X-XSRF-TOKEN`, or `_token`.
 *
 * Skips safe methods, Bearer-token API requests, and segment-boundary / glob `exceptPaths`.
 * Emits an `XSRF-TOKEN` cookie (`httpOnly: false`) on responses when a session is active.
 */
export function preventRequestForgery(options: CsrfOptions = {}): Middleware {
  const except = options.exceptPaths ?? [];
  const allowSameSite = options.allowSameSite ?? false;

  return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
    const auth = req.header("authorization");
    const isBearer = Boolean(auth && auth.toLowerCase().startsWith("bearer "));
    const requiresCheck =
      !SAFE_METHODS.has(req.method) && !isBearer && !isExcludedPath(req.path, except);

    if (requiresCheck) {
      const session = Session.maybeCurrent();
      if (!session) {
        throw new HttpException(419, "Session missing for CSRF verification.");
      }

      const fetchSite = req.header("sec-fetch-site")?.trim().toLowerCase();
      const trustedFetchSite =
        fetchSite === "same-origin" || (allowSameSite && fetchSite === "same-site");

      if (!trustedFetchSite) {
        const provided = tokenFromRequest(req);
        if (!provided || !constantTimeEquals(provided, session.csrfToken)) {
          throw new HttpException(419, "CSRF token mismatch.", [
            { name: "X-CSRF-Error", value: "token-mismatch" },
          ]);
        }
      }
    }

    let res = await next(req);
    const activeSession = Session.maybeCurrent();
    if (activeSession) {
      res = res.withCookie(
        new Cookie("XSRF-TOKEN", activeSession.csrfToken, {
          sameSite: "Lax",
          path: "/",
          ...options.cookieOptions,
          httpOnly: false,
        }),
      );
    }
    return res;
  };
}

export interface WebMiddlewareDefaultsOptions {
  readonly session: SessionMiddlewareOptions;
  readonly csrf?: CsrfOptions;
  readonly encryptCookies?: Middleware;
  readonly extra?: readonly MiddlewareRef[];
  readonly groupName?: string;
}

/**
 * Registers Tarva's default `web` middleware stack (`start_session`, `csrf`, optional
 * `encrypt_cookies`, and the `"web"` group) on a `MiddlewareRegistry`.
 */
export function registerWebDefaults(
  registry: MiddlewareRegistry,
  options: WebMiddlewareDefaultsOptions,
): MiddlewareRegistry {
  return registry.webDefaults({
    encryptCookies: options.encryptCookies,
    startSession: startSession(options.session),
    csrf: preventRequestForgery(options.csrf),
    extra: options.extra,
    groupName: options.groupName,
  });
}
