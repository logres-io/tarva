import {
  HttpException,
  INTENDED_URL_SESSION_KEY,
  Redirect,
  sanitizeRedirectTarget,
  type Middleware,
  type TarvaRequest,
  type TarvaResponse,
} from "@tarva/core";
import { Auth, type Principal } from "./principal.js";
import { Session } from "./session.js";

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

/**
 * Session-backed authentication guard matching Laravel's `Auth` session guard.
 * Automatically regenerates the session ID on `login()` to prevent session fixation,
 * invalidates on `logout()`, and defends `redirectIntended()` against backslash and
 * control-character open redirects.
 */
export class AuthSession<
  P extends Principal = Principal,
  C = Record<string, unknown>,
> {
  private readonly sessionKey: string;
  private readonly loginUrl: string;
  private readonly homeUrl: string;

  constructor(private readonly options: AuthSessionOptions<P, C> = {}) {
    this.sessionKey = options.sessionKey ?? "_auth_principal";
    this.loginUrl = options.loginUrl ?? "/login";
    this.homeUrl = options.homeUrl ?? "/";
  }

  async validate(credentials: C): Promise<boolean> {
    if (!this.options.verifyCredentials) {
      throw new Error("AuthSession requires verifyCredentials option for validate()/attempt().");
    }
    const found = await this.options.verifyCredentials(credentials);
    return found !== undefined;
  }

  async attempt(credentials: C): Promise<boolean> {
    if (!this.options.verifyCredentials) {
      throw new Error("AuthSession requires verifyCredentials option for attempt().");
    }
    const found = await this.options.verifyCredentials(credentials);
    if (!found) return false;
    await this.login(found);
    return true;
  }

  async login(principal: P): Promise<void> {
    const session = Session.current();
    session.regenerate();
    const record: StoredIdentity = this.options.retrieveById
      ? { mode: "id", id: principal.id }
      : { mode: "principal", principal };
    session.put(this.sessionKey, record);
    Auth.set(principal);
  }

  async logout(): Promise<void> {
    Auth.set(undefined);
    const session = Session.maybeCurrent();
    if (session) {
      session.invalidate();
    }
  }

  async user(): Promise<P | undefined> {
    const existing = Auth.principal();
    if (existing) return existing as P;

    const session = Session.maybeCurrent();
    if (!session) return undefined;

    const stored = session.get<StoredIdentity>(this.sessionKey);
    if (!stored || typeof stored !== "object") return undefined;

    let resolved: P | undefined;
    if (stored.mode === "id" && typeof stored.id === "string" && this.options.retrieveById) {
      resolved = await this.options.retrieveById(stored.id);
    } else if (stored.mode === "principal" && stored.principal) {
      resolved = stored.principal as P;
    }

    if (resolved) {
      Auth.set(resolved);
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
        return next(req);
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
      return next(req);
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
