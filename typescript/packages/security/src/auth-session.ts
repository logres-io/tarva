import { createHash, randomBytes } from "node:crypto";
import {
  Cookie,
  Current,
  HttpException,
  INTENDED_URL_SESSION_KEY,
  Redirect,
  sanitizeRedirectTarget,
  type CookieOptions,
  type Middleware,
  type TarvaRequest,
  type TarvaResponse,
} from "@tarvajs/core";
import { constantTimeEquals } from "./crypto.js";
import { Auth, type Principal } from "./principal.js";
import { AUTH_QUEUED_COOKIES_ATTR, Session } from "./session.js";
import { keepTwoFactorOnlyFor } from "./totp.js";

const DEFAULT_SESSION_KEY = "_auth_principal";

const DEFAULT_REMEMBER_COOKIE = "remember_web";
const DEFAULT_REMEMBER_DURATION_SECONDS = 30 * 24 * 60 * 60; // 30 days
const VIA_REMEMBER_ATTR = "tarva.auth.viaRemember";

export interface RememberTokenRecord<P extends Principal = Principal> {
  readonly userId: string;
  readonly tokenHash: string;
  readonly expiresAt: number;
  readonly principal?: P;
}

export interface RememberTokenStore<P extends Principal = Principal> {
  save(record: RememberTokenRecord<P>): Promise<void> | void;
  findByUserId(userId: string): Promise<RememberTokenRecord<P> | undefined> | RememberTokenRecord<P> | undefined;
  /**
   * The user's record with this `tokenHash`. A store that has this method keeps a record for each
   * `save`, so that a user is remembered on several devices; without it, only on the last one.
   */
  findByToken?(
    userId: string,
    tokenHash: string,
  ): Promise<RememberTokenRecord<P> | undefined> | RememberTokenRecord<P> | undefined;
  /** Removes every record of the user. */
  revoke(userId: string): Promise<void> | void;
}

export class MemoryRememberTokenStore<P extends Principal = Principal>
  implements RememberTokenStore<P>
{
  private readonly records = new Map<string, RememberTokenRecord<P>[]>();

  save(record: RememberTokenRecord<P>): void {
    this.records.set(record.userId, [...this.active(record.userId), { ...record }]);
  }

  /** The user's newest record. */
  findByUserId(userId: string): RememberTokenRecord<P> | undefined {
    return this.active(userId).at(-1);
  }

  findByToken(userId: string, tokenHash: string): RememberTokenRecord<P> | undefined {
    return this.active(userId).find((rec) => constantTimeEquals(rec.tokenHash, tokenHash));
  }

  private active(userId: string): RememberTokenRecord<P>[] {
    const all = this.records.get(userId);
    if (!all) return [];
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const kept = all.filter((rec) => now <= rec.expiresAt);
    if (kept.length === 0) this.records.delete(userId);
    else this.records.set(userId, kept);
    return kept;
  }

  revoke(userId: string): void {
    this.records.delete(userId);
  }
}

export interface AuthLoginOptions {
  readonly remember?: boolean;
}

export interface AuthSessionOptions<
  P extends Principal = Principal,
  C = Record<string, unknown>,
> {
  /** Session key storing the authenticated identity (default `"_auth_principal"`). */
  readonly sessionKey?: string;
  /** Verifies credentials and returns the authenticated Principal, or undefined on failure. */
  readonly verifyCredentials?: (credentials: C) => Promise<P | undefined> | P | undefined;
  /**
   * Optional user loader by ID. When provided, only the principal's ID is stored in the session
   * and rehydrated via `retrieveById(id)` on each request; otherwise the Principal object itself
   * is stored in the session.
   */
  readonly retrieveById?: (id: string) => Promise<P | undefined> | P | undefined;
  /** Redirect target for unauthenticated HTML requests (default `"/login"`). */
  readonly loginUrl?: string;
  /** Redirect target for authenticated users hitting guest-only routes (default `"/"`). */
  readonly homeUrl?: string;
  /** Remember-me cookie name (default `"remember_web"`). */
  readonly rememberCookieName?: string;
  /** Remember-me cookie lifetime in seconds (default 30 days). */
  readonly rememberDurationSeconds?: number;
  /** Additional cookie attributes for the remember-me cookie. */
  readonly rememberCookieOptions?: Omit<CookieOptions, "maxAgeSeconds">;
  /** Persistent store for hashed remember-me tokens (defaults to in-memory store). */
  readonly rememberStore?: RememberTokenStore<P>;
  /** Custom callback to persist/rotate/clear a user's remember token hash (alternative to `rememberStore`). */
  readonly updateRememberToken?: (userId: string, tokenHash: string | null) => Promise<void> | void;
  /** Custom callback to verify and retrieve a user by `(userId, rawToken)` (alternative to `rememberStore`). */
  readonly retrieveByRememberToken?: (
    userId: string,
    rawToken: string,
  ) => Promise<P | undefined> | P | undefined;
}

export interface AuthenticateOptions {
  readonly loginUrl?: string;
}

export interface RedirectIfAuthenticatedOptions {
  readonly redirectTo?: string;
}

interface StoredIdentity {
  readonly mode: "id" | "principal";
  readonly id?: string;
  readonly principal?: Principal;
}

function hashRememberToken(rawToken: string): string {
  return createHash("sha256").update(rawToken, "utf8").digest("hex");
}

function queueAuthCookie(cookie: Cookie): void {
  if (!Current.inRequest()) return;
  let queued = Current.requestAttribute<Cookie[]>(AUTH_QUEUED_COOKIES_ATTR);
  if (!queued) {
    queued = [];
    Current.setRequestAttribute(AUTH_QUEUED_COOKIES_ATTR, queued);
  }
  const idx = queued.findIndex((c) => c.name === cookie.name);
  if (idx >= 0) queued[idx] = cookie;
  else queued.push(cookie);
}

function flushQueuedCookies(res: TarvaResponse): TarvaResponse {
  const queued = Current.requestAttribute<Cookie[]>(AUTH_QUEUED_COOKIES_ATTR);
  if (!queued || queued.length === 0) return res;
  let out = res;
  for (const cookie of queued) {
    out = out.withCookie(cookie);
  }
  queued.length = 0;
  return out;
}

/**
 * Session-backed authentication guard matching Laravel's `Auth` session guard.
 * Automatically regenerates the session ID on `login()` to prevent session fixation,
 * invalidates on `logout()`, supports `remember_web` persistent login cookies with rotation
 * on logout, and defends `redirectIntended()` against open redirects.
 */
export class AuthSession<
  P extends Principal = Principal,
  C = Record<string, unknown>,
> {
  private readonly sessionKey: string;
  private readonly loginUrl: string;
  private readonly homeUrl: string;
  private readonly rememberCookieName: string;
  private readonly rememberDurationSeconds: number;
  private readonly rememberStore: RememberTokenStore<P>;

  constructor(private readonly options: AuthSessionOptions<P, C> = {}) {
    this.sessionKey = options.sessionKey ?? DEFAULT_SESSION_KEY;
    this.loginUrl = options.loginUrl ?? "/login";
    this.homeUrl = options.homeUrl ?? "/";
    this.rememberCookieName = options.rememberCookieName ?? DEFAULT_REMEMBER_COOKIE;
    this.rememberDurationSeconds =
      options.rememberDurationSeconds ?? DEFAULT_REMEMBER_DURATION_SECONDS;
    this.rememberStore = options.rememberStore ?? new MemoryRememberTokenStore<P>();
  }

  async validate(credentials: C): Promise<boolean> {
    if (!this.options.verifyCredentials) {
      throw new Error("AuthSession requires verifyCredentials option for validate()/attempt().");
    }
    const found = await this.options.verifyCredentials(credentials);
    return found !== undefined;
  }

  async attempt(
    credentials: C,
    optionsOrRemember?: boolean | AuthLoginOptions,
  ): Promise<boolean> {
    if (!this.options.verifyCredentials) {
      throw new Error("AuthSession requires verifyCredentials option for attempt().");
    }
    const found = await this.options.verifyCredentials(credentials);
    if (!found) return false;
    const remember =
      typeof optionsOrRemember === "boolean" ? optionsOrRemember : optionsOrRemember?.remember;
    await this.login(found, { remember });
    return true;
  }

  async login(principal: P, options?: AuthLoginOptions): Promise<void> {
    this.startSessionFor(Session.current(), principal);
    Auth.set(principal);

    if (options?.remember) {
      const rawToken = randomBytes(32).toString("base64url");
      const tokenHash = hashRememberToken(rawToken);
      const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
      if (this.options.updateRememberToken) {
        await this.options.updateRememberToken(principal.id, tokenHash);
      } else {
        await this.rememberStore.save({
          userId: principal.id,
          tokenHash,
          expiresAt: now + this.rememberDurationSeconds * 1000,
          principal: this.options.retrieveById ? undefined : principal,
        });
      }
      queueAuthCookie(
        new Cookie(this.rememberCookieName, `${principal.id}|${rawToken}`, {
          httpOnly: true,
          sameSite: "Lax",
          path: "/",
          maxAgeSeconds: this.rememberDurationSeconds,
          ...this.options.rememberCookieOptions,
        }),
      );
    }
  }

  /** Makes `principal` the user of `session`, under a new session id. */
  private startSessionFor(session: Session, principal: P): void {
    const previous = session.get<StoredIdentity>(this.sessionKey);
    keepTwoFactorOnlyFor(
      session,
      principal,
      previous?.mode === "principal" ? previous.principal?.id : previous?.id,
    );
    session.regenerate();
    const identity: StoredIdentity = this.options.retrieveById
      ? { mode: "id", id: principal.id }
      : { mode: "principal", principal };
    session.put(this.sessionKey, identity);
    // Session stores find a user's sessions by the default key or by `_user_id`.
    if (this.sessionKey === DEFAULT_SESSION_KEY) {
      if (session.has("_user_id")) session.put("_user_id", principal.id);
    } else if (!session.has(DEFAULT_SESSION_KEY)) {
      session.put("_user_id", principal.id);
    }
  }

  async logout(): Promise<void> {
    const currentUser = await this.user();
    if (currentUser) {
      // Rotate/revoke remember token on logout so any previously issued remember cookie is dead.
      if (this.options.updateRememberToken) {
        await this.options.updateRememberToken(currentUser.id, null);
      } else {
        await this.rememberStore.revoke(currentUser.id);
      }
    }
    queueAuthCookie(Cookie.forget(this.rememberCookieName));

    Auth.set(undefined);
    if (Current.inRequest()) {
      Current.setRequestAttribute(VIA_REMEMBER_ATTR, false);
    }
    const session = Session.maybeCurrent();
    if (session) {
      session.invalidate();
    }
  }

  viaRemember(): boolean {
    return Current.requestAttribute<boolean>(VIA_REMEMBER_ATTR) === true;
  }

  async user(): Promise<P | undefined> {
    const existing = Auth.principal();
    if (existing) return existing as P;

    const session = Session.maybeCurrent();
    if (session) {
      const stored = session.get<StoredIdentity>(this.sessionKey);
      if (stored && typeof stored === "object") {
        let resolved: P | undefined;
        if (stored.mode === "id" && typeof stored.id === "string" && this.options.retrieveById) {
          resolved = await this.options.retrieveById(stored.id);
        } else if (stored.mode === "principal" && stored.principal) {
          resolved = stored.principal as P;
        }
        if (resolved) {
          Auth.set(resolved);
          return resolved;
        }
      }
    }

    // Attempt auto-login via the remember_web cookie when session has no active identity.
    const remembered = await this.authenticateViaRememberCookie(session);
    if (remembered) {
      return remembered;
    }

    return undefined;
  }

  private async authenticateViaRememberCookie(session: Session | undefined): Promise<P | undefined> {
    if (!Current.inRequest()) return undefined;
    const rawCookie = Current.request().cookie(this.rememberCookieName);
    if (!rawCookie) return undefined;
    const sep = rawCookie.indexOf("|");
    if (sep <= 0 || sep === rawCookie.length - 1) return undefined;
    const userId = rawCookie.slice(0, sep);
    const rawToken = rawCookie.slice(sep + 1);
    if (!userId || !rawToken) return undefined;

    let resolved: P | undefined;
    if (this.options.retrieveByRememberToken) {
      resolved = await this.options.retrieveByRememberToken(userId, rawToken);
    } else {
      const providedHash = hashRememberToken(rawToken);
      const storedRec = this.rememberStore.findByToken
        ? await this.rememberStore.findByToken(userId, providedHash)
        : await this.rememberStore.findByUserId(userId);
      if (!storedRec) return undefined;
      if (!constantTimeEquals(providedHash, storedRec.tokenHash)) return undefined;
      if (this.options.retrieveById) {
        resolved = await this.options.retrieveById(userId);
      } else {
        resolved = storedRec.principal;
      }
    }

    if (!resolved) return undefined;

    Auth.set(resolved);
    Current.setRequestAttribute(VIA_REMEMBER_ATTR, true);
    if (session) {
      this.startSessionFor(session, resolved);
    }
    return resolved;
  }

  async id(): Promise<string | undefined> {
    return (await this.user())?.id;
  }

  async check(): Promise<boolean> {
    return (await this.user()) !== undefined;
  }

  async guest(): Promise<boolean> {
    return !(await this.check());
  }

  /**
   * Redirects to the previously stored intended URL in the session (removing it), falling back
   * to `fallback` whenever absent or unsafe (rejects absolute URLs, `//`, `\`, control chars).
   */
  redirectIntended(_req?: TarvaRequest, fallback = this.homeUrl, status = 302): Redirect {
    const safeFallback = sanitizeRedirectTarget(fallback, "/");
    const session = Session.maybeCurrent();
    let target = safeFallback;
    if (session) {
      const intended = session.get<string>(INTENDED_URL_SESSION_KEY);
      if (intended !== undefined) {
        session.forget(INTENDED_URL_SESSION_KEY);
        target = sanitizeRedirectTarget(intended, safeFallback);
      }
    }
    return Redirect.to(target, status);
  }

  /** Middleware enforcing authentication: 401 JSON for API/JSON requests, redirect to login for HTML. */
  authenticate(opts: AuthenticateOptions = {}): Middleware {
    const loginUrl = opts.loginUrl ?? this.loginUrl;
    return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
      if (await this.check()) {
        return flushQueuedCookies(await next(req));
      }
      if (req.wantsJson()) {
        throw HttpException.unauthorized("Unauthenticated.");
      }
      const session = Session.maybeCurrent();
      if (session && (req.method === "GET" || req.method === "HEAD")) {
        const fullTarget = req.rawQuery ? `${req.path}?${req.rawQuery}` : req.path;
        const safe = sanitizeRedirectTarget(fullTarget, "");
        if (safe) {
          session.put(INTENDED_URL_SESSION_KEY, safe);
        }
      }
      return Redirect.to(loginUrl);
    };
  }

  /** Guest-only middleware: redirects already-authenticated users away from login/register routes. */
  redirectIfAuthenticated(opts: RedirectIfAuthenticatedOptions = {}): Middleware {
    const redirectTo = opts.redirectTo ?? this.homeUrl;
    return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
      if (await this.check()) {
        return Redirect.to(redirectTo);
      }
      return flushQueuedCookies(await next(req));
    };
  }
}

/**
 * Middleware enforcing authentication. Pass an `AuthSession` instance (or omit to use
 * a default session guard / `Auth.principal()`).
 */
export function authenticate<P extends Principal, C>(
  auth: AuthSession<P, C>,
  opts?: AuthenticateOptions,
): Middleware;
export function authenticate(opts?: AuthenticateOptions): Middleware;
export function authenticate<P extends Principal, C>(
  authOrOpts?: AuthSession<P, C> | AuthenticateOptions,
  maybeOpts?: AuthenticateOptions,
): Middleware {
  if (authOrOpts instanceof AuthSession) {
    return authOrOpts.authenticate(maybeOpts);
  }
  return new AuthSession().authenticate(authOrOpts);
}

/**
 * Guest-only middleware redirecting authenticated users to `redirectTo` (default `"/"`).
 */
export function redirectIfAuthenticated<P extends Principal, C>(
  auth: AuthSession<P, C>,
  opts?: RedirectIfAuthenticatedOptions,
): Middleware;
export function redirectIfAuthenticated(opts?: RedirectIfAuthenticatedOptions): Middleware;
export function redirectIfAuthenticated<P extends Principal, C>(
  authOrOpts?: AuthSession<P, C> | RedirectIfAuthenticatedOptions,
  maybeOpts?: RedirectIfAuthenticatedOptions,
): Middleware {
  if (authOrOpts instanceof AuthSession) {
    return authOrOpts.redirectIfAuthenticated(maybeOpts);
  }
  return new AuthSession().redirectIfAuthenticated(authOrOpts);
}
