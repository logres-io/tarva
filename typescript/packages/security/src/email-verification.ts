import {
  Current,
  HttpException,
  Redirect,
  type Middleware,
  type TarvaRequest,
  type TarvaResponse,
} from "@tarvajs/core";
import type { AuthSession } from "./auth-session.js";
import { constantTimeEquals, sha256Hex, SignedUrl } from "./crypto.js";
import { Auth, type Principal } from "./principal.js";

export interface EmailVerificationOptions {
  /** HMAC secret used to sign verification URLs (falls back to `APP_KEY` from active app config). */
  readonly secret?: string;
  /** Route path prefix for verification links (default `"/email/verify"`). */
  readonly path?: string;
  /** Optional origin prepended to generated links (e.g. `"https://app.example.com"`). */
  readonly baseUrl?: string;
  /** Default verification link lifetime in seconds (default `3600` = 60 minutes). */
  readonly ttlSeconds?: number;
}

export interface GenerateVerificationUrlOptions {
  readonly ttlSeconds?: number;
  readonly baseUrl?: string;
  readonly path?: string;
}

function normalizePathPrefix(path: string): string {
  const clean = path.trim().replace(/\/+$/, "");
  return clean.startsWith("/") ? clean : `/${clean}`;
}

/**
 * Generates and verifies time-limited, HMAC-signed email verification URLs
 * (`<path>/<userId>/<sha256(email)>?expires=...&signature=...`).
 */
export class EmailVerification {
  private readonly explicitSecret?: string;
  private readonly pathPrefix: string;
  private readonly baseUrl?: string;
  private readonly ttlSeconds: number;

  constructor(options: EmailVerificationOptions = {}) {
    this.explicitSecret = options.secret;
    this.pathPrefix = normalizePathPrefix(options.path ?? "/email/verify");
    this.baseUrl = options.baseUrl?.replace(/\/+$/, "");
    this.ttlSeconds = options.ttlSeconds ?? 3600;
  }

  private resolveSecret(): string {
    if (this.explicitSecret) return this.explicitSecret;
    if (Current.hasApp()) {
      const key = Current.app().config.string("APP_KEY", "");
      if (key) return key;
    }
    throw new Error("EmailVerification requires a signing secret (or APP_KEY in application config).");
  }

  private now(): Date {
    return Current.hasApp() ? Current.app().clock.now() : new Date();
  }

  static hashEmail(email: string): string {
    return sha256Hex(email.trim().toLowerCase());
  }

  generateUrl(
    userId: string,
    email: string,
    opts?: GenerateVerificationUrlOptions,
  ): string {
    const ttl = opts?.ttlSeconds ?? this.ttlSeconds;
    const prefix = opts?.path ? normalizePathPrefix(opts.path) : this.pathPrefix;
    const origin = opts?.baseUrl !== undefined ? opts.baseUrl.replace(/\/+$/, "") : this.baseUrl;
    const hash = EmailVerification.hashEmail(email);
    const relative = `${prefix}/${encodeURIComponent(userId)}/${hash}`;
    const rawUrl = origin ? `${origin}${relative}` : relative;
    const expiresAt = new Date(this.now().getTime() + ttl * 1000);
    return SignedUrl.sign(rawUrl, this.resolveSecret(), expiresAt);
  }

  verifyUrl(url: string, expectedUserId: string, expectedEmail: string, now?: Date): boolean {
    const secret = this.resolveSecret();
    if (!SignedUrl.verify(url, secret, now ?? this.now())) {
      return false;
    }
    let parsed: URL;
    try {
      parsed = new URL(url, "http://tarva.local");
    } catch {
      return false;
    }
    const prefix = `${this.pathPrefix}/`;
    if (!parsed.pathname.startsWith(prefix)) return false;
    const rest = parsed.pathname.slice(prefix.length);
    const parts = rest.split("/");
    if (parts.length !== 2) return false;
    const [encodedId, providedHash] = parts as [string, string];
    let decodedId: string;
    try {
      decodedId = decodeURIComponent(encodedId);
    } catch {
      return false;
    }
    if (!constantTimeEquals(decodedId, expectedUserId)) return false;
    return constantTimeEquals(providedHash, EmailVerification.hashEmail(expectedEmail));
  }

  verifyRequest(
    req: TarvaRequest,
    expectedUserId: string,
    expectedEmail: string,
    now?: Date,
  ): boolean {
    const target = req.rawQuery !== undefined ? `${req.path}?${req.rawQuery}` : req.path;
    return this.verifyUrl(target, expectedUserId, expectedEmail, now);
  }

  assertValidRequest(
    req: TarvaRequest,
    expectedUserId: string,
    expectedEmail: string,
    now?: Date,
  ): void {
    if (!this.verifyRequest(req, expectedUserId, expectedEmail, now)) {
      throw HttpException.forbidden("Invalid or expired email verification link.");
    }
  }
}

export interface RequireVerifiedEmailOptions {
  /** Custom predicate determining whether the authenticated principal has a verified email. */
  readonly isVerified?: (principal: Principal, req: TarvaRequest) => boolean | Promise<boolean>;
  /** Redirect target for unverified HTML requests (default `"/email/verify"`). */
  readonly redirectTo?: string;
  /** Redirect target for unauthenticated HTML requests (default `"/login"`). */
  readonly loginUrl?: string;
  /** Optional `AuthSession` used to resolve the authenticated principal if `Auth.principal()` is unset. */
  readonly auth?: AuthSession<Principal, unknown>;
}

function defaultIsVerified(principal: Principal): boolean {
  const rec = principal as unknown as {
    readonly emailVerified?: boolean;
    readonly emailVerifiedAt?: Date | string | number | null;
  };
  if (rec.emailVerified === true) return true;
  if (rec.emailVerifiedAt !== undefined && rec.emailVerifiedAt !== null) return true;
  return false;
}

/**
 * Middleware requiring the authenticated user's email address to be verified.
 * Returns `403 Forbidden` JSON for API/JSON requests, or redirects to `redirectTo` for HTML requests.
 */
export function requireVerifiedEmail(options: RequireVerifiedEmailOptions = {}): Middleware {
  const redirectTo = options.redirectTo ?? "/email/verify";
  const loginUrl = options.loginUrl ?? "/login";
  const check = options.isVerified ?? defaultIsVerified;

  return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
    const principal = Auth.principal() ?? (await options.auth?.user());
    if (!principal) {
      if (req.wantsJson()) {
        throw HttpException.unauthorized("Unauthenticated.");
      }
      return Redirect.to(loginUrl);
    }
    const verified = await check(principal, req);
    if (verified) {
      return next(req);
    }
    if (req.wantsJson()) {
      throw HttpException.forbidden("Your email address is not verified.");
    }
    return Redirect.to(redirectTo);
  };
}
