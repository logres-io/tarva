import { randomBytes } from "node:crypto";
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
} from "@tarva/core";
import { Schema, type Database } from "@tarva/database";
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
    private readonly tableName = "tarva_sessions",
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

const SESSION_ATTR = "tarva.session";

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
  _incomingFlash(): Record<string, unknown> {
    return { ...this.incomingFlash };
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
  const cookieName = options.cookieName ?? "tarva_session";
  const ttlSeconds = options.ttlSeconds ?? 7200;

  return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
    const existingId = req.cookie(cookieName);
    const loaded = existingId ? await options.store.read(existingId) : undefined;
    const sessionId = loaded && existingId ? existingId : randomBytes(32).toString("base64url");
    const session = new Session(sessionId, loaded);
    const seed = Current.requestAttribute<Record<string, unknown>>("tarva.testing.sessionSeed");
    if (seed) {
      for (const [k, v] of Object.entries(seed)) {
        session.put(k, v);
      }
    }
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
  /** Allows requests marked `Sec-Fetch-Site: same-site` (for applications spanning subdomains). */
  readonly allowSameSite?: boolean;
  /** Optional cookie attributes for the `XSRF-TOKEN` cookie (`httpOnly` is always `false`). */
  readonly cookieOptions?: Omit<CookieOptions, "httpOnly" | "maxAgeSeconds">;
}

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

function isExcludedPath(path: string, patterns: readonly string[]): boolean {
  const cleanPath = path.replace(/^\/+/, "");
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
  if (ct.includes("application/x-www-form-urlencoded")) {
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
