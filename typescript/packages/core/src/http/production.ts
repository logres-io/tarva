import { AsyncLocalStorage } from "node:async_hooks";
import { createHash, timingSafeEqual } from "node:crypto";
import { Cookie } from "./cookies.js";
import type { Handler, Middleware, SeroniRequest } from "./types.js";
import { HttpException, SeroniResponse } from "./types.js";

// ---- CORS -------------------------------------------------------------------

export interface CorsConfig {
  allowedOrigins: readonly string[];
  allowedMethods: readonly string[];
  allowedHeaders: readonly string[];
  exposedHeaders: readonly string[];
  supportsCredentials: boolean;
  maxAgeSeconds: number;
}

export function corsForOrigins(...origins: string[]): CorsConfig {
  return {
    allowedOrigins: origins,
    allowedMethods: ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
    allowedHeaders: [
      "Authorization",
      "Content-Type",
      "Accept",
      "X-Requested-With",
      "X-CSRF-TOKEN",
      "X-XSRF-TOKEN",
    ],
    exposedHeaders: [],
    supportsCredentials: true,
    maxAgeSeconds: 3600,
  };
}

export function handleCors(config: CorsConfig): Middleware {
  return async (req, next) => {
    const origin = req.header("origin");
    if (!origin || !originAllowed(origin, config.allowedOrigins)) {
      return next(req);
    }
    const apply = (res: SeroniResponse): SeroniResponse => {
      const allowOrigin =
        !config.supportsCredentials && config.allowedOrigins.includes("*") ? "*" : origin;
      let out = res.withHeader("Access-Control-Allow-Origin", allowOrigin);
      if (config.supportsCredentials) {
        out = out.withHeader("Access-Control-Allow-Credentials", "true");
      }
      const vary = out.header("vary");
      if (!vary) out = out.withHeader("Vary", "Origin");
      else if (!vary.toLowerCase().includes("origin")) out = out.withHeader("Vary", `${vary}, Origin`);
      return out;
    };

    if (req.method === "OPTIONS" && req.header("access-control-request-method")) {
      let preflight = apply(SeroniResponse.noContent()).withHeader(
        "Access-Control-Allow-Methods",
        config.allowedMethods.join(", "),
      );
      const allowHeaders = config.allowedHeaders.includes("*")
        ? (req.header("access-control-request-headers") ?? "*")
        : config.allowedHeaders.join(", ");
      preflight = preflight.withHeader("Access-Control-Allow-Headers", allowHeaders);
      if (config.maxAgeSeconds > 0) {
        preflight = preflight.withHeader("Access-Control-Max-Age", String(config.maxAgeSeconds));
      }
      return preflight;
    }

    let res = apply(await next(req));
    if (config.exposedHeaders.length > 0) {
      res = res.withHeader("Access-Control-Expose-Headers", config.exposedHeaders.join(", "));
    }
    return res;
  };
}

function originAllowed(origin: string, patterns: readonly string[]): boolean {
  const lower = origin.toLowerCase();
  for (const p of patterns) {
    if (p === "*" || p.toLowerCase() === lower) return true;
    if (p.startsWith("*.") && lower.endsWith(p.slice(1).toLowerCase())) return true;
  }
  return false;
}

// ---- TrustProxies & TrustHosts ----------------------------------------------

export interface ForwardedClient {
  readonly clientIp: string;
  readonly scheme: string;
  readonly host?: string;
  readonly port?: number;
}

const FORWARDED_STORE = new AsyncLocalStorage<ForwardedClient>();

export const TrustProxies = {
  of(...proxyIps: string[]): Middleware {
    const trusted = new Set(proxyIps);
    return (req, next) => {
      const remote = req.remoteAddress ?? "127.0.0.1";
      if (!trusted.has(remote)) return next(req);
      const client: ForwardedClient = {
        clientIp: firstForwarded(req.header("x-forwarded-for")) ?? remote,
        scheme: firstForwarded(req.header("x-forwarded-proto")) ?? "http",
        host: firstForwarded(req.header("x-forwarded-host")) ?? req.header("host"),
        port: parsePort(firstForwarded(req.header("x-forwarded-port"))),
      };
      return FORWARDED_STORE.run(client, () => next(req));
    };
  },

  clientIp(req: SeroniRequest): string {
    return FORWARDED_STORE.getStore()?.clientIp ?? req.remoteAddress ?? "127.0.0.1";
  },

  scheme(): string {
    return FORWARDED_STORE.getStore()?.scheme ?? "http";
  },

  host(req: SeroniRequest): string | undefined {
    return FORWARDED_STORE.getStore()?.host ?? req.header("host");
  },
};

export function trustHosts(...patterns: string[]): Middleware {
  const lowered = patterns.map((p) => p.toLowerCase());
  return (req, next) => {
    const rawHost = TrustProxies.host(req);
    if (!rawHost) throw HttpException.badRequest("Missing Host header.");
    const host = stripPort(rawHost).toLowerCase();
    for (const p of lowered) {
      if (p === host) return next(req);
      if (p.startsWith("*.")) {
        const suffix = p.slice(1);
        if (host.endsWith(suffix) && host.length > suffix.length) return next(req);
      }
    }
    throw HttpException.badRequest("Untrusted Host header.");
  };
}

function firstForwarded(value: string | undefined): string | undefined {
  if (!value) return undefined;
  const first = value.split(",")[0]?.trim();
  return first || undefined;
}

function parsePort(raw: string | undefined): number | undefined {
  if (!raw) return undefined;
  const n = Number.parseInt(raw, 10);
  return Number.isNaN(n) ? undefined : n;
}

function stripPort(host: string): string {
  if (host.startsWith("[")) {
    const end = host.indexOf("]");
    return end > 0 ? host.slice(0, end + 1) : host;
  }
  const colon = host.lastIndexOf(":");
  return colon > 0 ? host.slice(0, colon) : host;
}

// ---- SecurityHeaders --------------------------------------------------------

export interface SecurityHeadersOptions {
  frameOptions?: string;
  referrerPolicy?: string;
  hsts?: string;
  contentSecurityPolicy?: string;
}

export function securityHeaders(opts: SecurityHeadersOptions = {}): Middleware {
  const frame = opts.frameOptions ?? "SAMEORIGIN";
  const referrer = opts.referrerPolicy ?? "strict-origin-when-cross-origin";
  return async (req, next) => {
    let res = (await next(req))
      .withHeader("X-Content-Type-Options", "nosniff")
      .withHeader("X-Frame-Options", frame)
      .withHeader("Referrer-Policy", referrer);
    if (opts.hsts) res = res.withHeader("Strict-Transport-Security", opts.hsts);
    if (opts.contentSecurityPolicy) {
      res = res.withHeader("Content-Security-Policy", opts.contentSecurityPolicy);
    }
    return res;
  };
}

// ---- HealthCheck (/up) ------------------------------------------------------

export type HealthProbe = () => void | Promise<void>;

export function healthCheck(probes: Record<string, HealthProbe> = {}): Handler {
  return async () => {
    const checks: Record<string, string> = {};
    let healthy = true;
    for (const [name, probe] of Object.entries(probes)) {
      try {
        await probe();
        checks[name] = "ok";
      } catch {
        healthy = false;
        checks[name] = "failed";
      }
    }
    const body: Record<string, unknown> = { status: healthy ? "ok" : "degraded" };
    if (Object.keys(checks).length > 0) body["checks"] = checks;
    return SeroniResponse.json(body, healthy ? 200 : 503).withHeader("Cache-Control", "no-store");
  };
}

// ---- MaintenanceMode --------------------------------------------------------

export class MaintenanceMode {
  static readonly BYPASS_COOKIE = "seroni_maintenance_bypass";

  private active = false;
  private retryAfterSeconds = 0;
  private secret?: string;
  private allowedPaths = new Set<string>();

  down(retryAfterSeconds: number, secret?: string, ...allowedPaths: string[]): void {
    this.active = true;
    this.retryAfterSeconds = retryAfterSeconds;
    this.secret = secret;
    this.allowedPaths = new Set(allowedPaths);
  }

  up(): void {
    this.active = false;
    this.secret = undefined;
    this.allowedPaths.clear();
  }

  middleware(): Middleware {
    return (req, next) => {
      if (!this.active || this.allowedPaths.has(req.path)) return next(req);
      if (this.secret) {
        const expected = sha256Hex(this.secret);
        if (req.path === `/${this.secret}`) {
          return SeroniResponse.redirect("/").withCookie(
            Cookie.of(MaintenanceMode.BYPASS_COOKIE, expected, 12 * 3600),
          );
        }
        const cookie = req.cookie(MaintenanceMode.BYPASS_COOKIE);
        if (cookie && constantTimeEquals(cookie, expected)) {
          return next(req);
        }
      }
      let res = req.wantsJson()
        ? SeroniResponse.json({ message: "Service Unavailable" }, 503)
        : SeroniResponse.text("Service Unavailable", 503);
      if (this.retryAfterSeconds > 0) {
        res = res.withHeader("Retry-After", String(this.retryAfterSeconds));
      }
      return res;
    };
  }
}

// ---- RFC 9110 ByteRanges ----------------------------------------------------

export interface ByteRange {
  readonly start: number;
  readonly end: number;
  readonly totalLength: number;
}

export function parseByteRange(header: string | undefined, totalLength: number): ByteRange | undefined {
  if (!header || !header.trim().toLowerCase().startsWith("bytes=")) return undefined;
  if (totalLength <= 0) throw new Error("empty resource");
  const spec = header.trim().slice(6).split(",")[0]!.trim();
  const dash = spec.indexOf("-");
  if (dash < 0) throw new Error("invalid Range header");
  const left = spec.slice(0, dash).trim();
  const right = spec.slice(dash + 1).trim();
  let start: number;
  let end: number;
  if (left === "") {
    const suffix = Number.parseInt(right, 10);
    if (!Number.isFinite(suffix) || suffix <= 0) throw new Error("invalid suffix range");
    start = Math.max(0, totalLength - suffix);
    end = totalLength - 1;
  } else if (right === "") {
    start = Number.parseInt(left, 10);
    end = totalLength - 1;
  } else {
    start = Number.parseInt(left, 10);
    end = Math.min(Number.parseInt(right, 10), totalLength - 1);
  }
  if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || start >= totalLength || end < start) {
    throw new Error("range out of bounds");
  }
  return { start, end, totalLength };
}

export function serveBytesWithRange(
  req: SeroniRequest,
  bytes: Uint8Array,
  contentType: string,
): SeroniResponse {
  const header = req.header("range");
  if (!header) {
    return SeroniResponse.bytes(200, bytes, contentType).withHeader("Accept-Ranges", "bytes");
  }
  let range: ByteRange | undefined;
  try {
    range = parseByteRange(header, bytes.byteLength);
  } catch {
    return SeroniResponse.status(416)
      .withHeader("Accept-Ranges", "bytes")
      .withHeader("Content-Range", `bytes */${bytes.byteLength}`);
  }
  if (!range) {
    return SeroniResponse.bytes(200, bytes, contentType).withHeader("Accept-Ranges", "bytes");
  }
  const slice = bytes.subarray(range.start, range.end + 1);
  return SeroniResponse.bytes(206, slice, contentType)
    .withHeader("Accept-Ranges", "bytes")
    .withHeader("Content-Range", `bytes ${range.start}-${range.end}/${range.totalLength}`)
    .withHeader("Content-Length", String(slice.byteLength));
}

function sha256Hex(value: string): string {
  return createHash("sha256").update(value, "utf8").digest("hex");
}

function constantTimeEquals(a: string, b: string): boolean {
  const ba = Buffer.from(a, "utf8");
  const bb = Buffer.from(b, "utf8");
  if (ba.length !== bb.length) return false;
  return timingSafeEqual(ba, bb);
}
