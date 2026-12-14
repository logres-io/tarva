import { randomBytes } from "node:crypto";
import {
  Cookie,
  Current,
  HttpException,
  type CookieOptions,
  type Middleware,
  type SeroniRequest,
  type SeroniResponse,
} from "@seroni/core";
import { Schema, type Database } from "@seroni/database";
import { constantTimeEquals } from "./crypto.js";

export interface SessionData {
  readonly values: Record<string, unknown>;
  readonly flash: Record<string, unknown>;
  readonly csrfToken: string;
}

export interface SessionStore {
  read(id: string): Promise<SessionData | undefined>;
  write(id: string, data: SessionData, ttlSeconds: number): Promise<void>;
  destroy(id: string): Promise<void>;
}

export class MemorySessionStore implements SessionStore {
  private readonly entries = new Map<string, { data: SessionData; expiresAt: number }>();

  async read(id: string): Promise<SessionData | undefined> {
    const entry = this.entries.get(id);
    if (!entry) return undefined;
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    if (now > entry.expiresAt) {
      this.entries.delete(id);
      return undefined;
    }
    return structuredClone(entry.data);
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    this.entries.set(id, {
      data: structuredClone(data),
      expiresAt: now + ttlSeconds * 1000,
    });
  }

  async destroy(id: string): Promise<void> {
    this.entries.delete(id);
  }
}

export class DatabaseSessionStore implements SessionStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "seroni_sessions",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 128).primary();
      t.text("payload");
      t.bigInteger("expires_at").index();
    });
  }

  async read(id: string): Promise<SessionData | undefined> {
    const row = await this.db.table(this.tableName).where("id", id).first();
    if (!row) return undefined;
    const nowSec = Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
    if (Number(row["expires_at"]) < nowSec) {
      await this.destroy(id);
      return undefined;
    }
    return JSON.parse(String(row["payload"])) as SessionData;
  }

  async write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    const nowSec = Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
    await this.db.table(this.tableName).upsert(
      {
        id,
        payload: JSON.stringify(data),
        expires_at: nowSec + ttlSeconds,
      },
      ["id"],
    );
  }

  async destroy(id: string): Promise<void> {
    await this.db.table(this.tableName).where("id", id).delete();
  }
}

const SESSION_ATTR = "seroni.session";

export class Session {
  private idValue: string;
  private values: Record<string, unknown>;
  private readonly incomingFlash: Record<string, unknown>;
  private nextFlash: Record<string, unknown> = {};
  private csrf: string;
  private dirty = false;
  private regenerated = false;
  private destroyedId: string | undefined;

  constructor(id: string, data?: SessionData) {
    this.idValue = id;
    this.values = data ? { ...data.values } : {};
    this.incomingFlash = data ? { ...data.flash } : {};
    this.csrf = data?.csrfToken ?? randomBytes(32).toString("base64url");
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

  get<T = unknown>(key: string): T | undefined {
    if (key in this.values) return this.values[key] as T;
    if (key in this.incomingFlash) return this.incomingFlash[key] as T;
    return undefined;
  }

  put(key: string, value: unknown): void {
    this.values[key] = value;
    this.dirty = true;
  }

  forget(key: string): void {
    delete this.values[key];
    this.dirty = true;
  }

  flash(key: string, value: unknown): void {
    this.nextFlash[key] = value;
    this.dirty = true;
  }

  regenerate(): void {
    this.destroyedId = this.idValue;
    this.idValue = randomBytes(32).toString("base64url");
    this.csrf = randomBytes(32).toString("base64url");
    this.regenerated = true;
    this.dirty = true;
  }

  invalidate(): void {
    this.destroyedId = this.idValue;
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
  _serialize(): SessionData {
    return {
      values: this.values,
      flash: this.nextFlash,
      csrfToken: this.csrf,
    };
  }
}

export interface SessionMiddlewareOptions {
  readonly store: SessionStore;
  readonly cookieName?: string;
  readonly ttlSeconds?: number;
  readonly cookieOptions?: Omit<CookieOptions, "maxAgeSeconds">;
}

export function startSession(options: SessionMiddlewareOptions): Middleware {
  const cookieName = options.cookieName ?? "seroni_session";
  const ttlSeconds = options.ttlSeconds ?? 7200;

  return async (req: SeroniRequest, next): Promise<SeroniResponse> => {
    const existingId = req.cookie(cookieName);
    const loaded = existingId ? await options.store.read(existingId) : undefined;
    const sessionId = loaded && existingId ? existingId : randomBytes(32).toString("base64url");
    const session = new Session(sessionId, loaded);
    Current.setRequestAttribute(SESSION_ATTR, session);

    let res = await next(req);

    const oldId = session._destroyedId();
    if (oldId) {
      await options.store.destroy(oldId);
    }
    if (session._needsSave() || !loaded) {
      await options.store.write(session.id, session._serialize(), ttlSeconds);
      res = res.withCookie(
        new Cookie(cookieName, session.id, {
          httpOnly: true,
          sameSite: "Lax",
          path: "/",
          maxAgeSeconds: ttlSeconds,
          ...options.cookieOptions,
        }),
      );
    }
    return res;
  };
}

export interface CsrfOptions {
  readonly exceptPaths?: readonly string[];
}

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

/**
 * Verifies CSRF token (`X-CSRF-Token`, `X-XSRF-Token`, or `_token` form field)
 * for state-changing session requests. Skips safe methods and Bearer-token API requests.
 */
export function preventRequestForgery(options: CsrfOptions = {}): Middleware {
  const except = options.exceptPaths ?? [];

  return async (req: SeroniRequest, next): Promise<SeroniResponse> => {
    if (SAFE_METHODS.has(req.method)) return next(req);
    const auth = req.header("authorization");
    if (auth && auth.toLowerCase().startsWith("bearer ")) return next(req);
    for (const prefix of except) {
      if (req.path === prefix || req.path.startsWith(prefix)) return next(req);
    }

    const session = Session.maybeCurrent();
    if (!session) {
      throw new HttpException(419, "Session missing for CSRF verification.");
    }
    const headerToken = req.header("x-csrf-token") ?? req.header("x-xsrf-token");
    let provided = headerToken;
    if (!provided && req.header("content-type")?.includes("application/x-www-form-urlencoded")) {
      provided = req.form()["_token"];
    }
    if (!provided || !constantTimeEquals(provided, session.csrfToken)) {
      throw new HttpException(419, "CSRF token mismatch.");
    }
    return next(req);
  };
}
