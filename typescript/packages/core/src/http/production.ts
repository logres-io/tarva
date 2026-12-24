import { AsyncLocalStorage } from "node:async_hooks";
import { createHash, createHmac, timingSafeEqual } from "node:crypto";
import { stat } from "node:fs/promises";
import type { Config } from "../env.js";
import { Current } from "../scope.js";
import { Str } from "../support.js";
import { Cookie } from "./cookies.js";
import type { Handler, Middleware, TarvaRequest } from "./types.js";
import { HttpException, TarvaResponse } from "./types.js";

// ---- CORS -------------------------------------------------------------------

const DEFAULT_CORS_METHODS: readonly string[] = [
  "GET",
  "POST",
  "PUT",
  "PATCH",
  "DELETE",
  "OPTIONS",
  "HEAD",
];

export interface CorsConfig {
  allowedOrigins: readonly string[];
  allowedOriginPatterns?: readonly string[];
  paths?: readonly string[];
  allowedMethods: readonly string[];
  allowedHeaders: readonly string[];
  exposedHeaders: readonly string[];
  supportsCredentials: boolean;
  maxAgeSeconds: number;
}

export function corsPermissive(): CorsConfig {
  return {
    allowedOrigins: ["*"],
    allowedOriginPatterns: [],
    paths: ["*"],
    allowedMethods: DEFAULT_CORS_METHODS,
    allowedHeaders: ["*"],
    exposedHeaders: [],
    supportsCredentials: false,
    maxAgeSeconds: 86400,
  };
}

export function corsForOrigins(...origins: string[]): CorsConfig {
  return {
    allowedOrigins: origins,
    allowedOriginPatterns: [],
    paths: ["*"],
    allowedMethods: DEFAULT_CORS_METHODS,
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

export function corsFromConfig(config: Config): CorsConfig {
  const parseCsv = (key: string): string[] => {
    const raw = config.string(key, "");
    if (!raw.trim()) return [];
    return raw
      .split(",")
      .map((s) => s.trim())
      .filter((s) => s.length > 0);
  };
  const origins = parseCsv("CORS_ALLOWED_ORIGINS");
  const patterns = [
    ...parseCsv("CORS_ALLOWED_PATTERNS"),
    ...parseCsv("CORS_ALLOWED_ORIGIN_PATTERNS"),
  ];
  const paths = parseCsv("CORS_PATHS");
  const methods = parseCsv("CORS_ALLOWED_METHODS");
  const headers = parseCsv("CORS_ALLOWED_HEADERS");
  const exposed = parseCsv("CORS_EXPOSED_HEADERS");
  const maxAgeRaw = config.string("CORS_MAX_AGE", "");
  const maxAgeParsed = maxAgeRaw ? Number.parseInt(maxAgeRaw, 10) : 0;
  return {
    allowedOrigins: origins,
    allowedOriginPatterns: patterns,
    paths: paths.length > 0 ? paths : ["*"],
    allowedMethods: methods.length > 0 ? methods : DEFAULT_CORS_METHODS,
    allowedHeaders: headers.length > 0 ? headers : ["*"],
    exposedHeaders: exposed,
    supportsCredentials: config.bool("CORS_SUPPORTS_CREDENTIALS", false),
    maxAgeSeconds: Number.isNaN(maxAgeParsed) ? 0 : Math.max(0, maxAgeParsed),
  };
}

export function handleCors(config: CorsConfig): Middleware {
  const rawPaths = config.paths ?? [];
  const matchAllPaths = rawPaths.length === 0 || rawPaths.some((p) => p.trim() === "*");
  const pathMatchers = matchAllPaths ? [] : rawPaths.map(compileCorsGlob);
  const allOriginPatterns = [
    ...config.allowedOrigins,
    ...(config.allowedOriginPatterns ?? []),
  ];
  const originMatchers = allOriginPatterns.map(compileCorsOriginPattern);
  const wildcardOrigin = allOriginPatterns.some((p) => p.trim() === "*");

  return async (req, next) => {
    const origin = req.header("origin")?.trim();
    if (
      !origin ||
      !corsPathMatches(req.path, matchAllPaths, pathMatchers) ||
      !originMatchers.some((re) => re.test(origin))
    ) {
      return next(req);
    }
    const apply = (res: TarvaResponse): TarvaResponse => {
      const allowOrigin = !config.supportsCredentials && wildcardOrigin ? "*" : origin;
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
      const allowMethods = config.allowedMethods.includes("*")
        ? DEFAULT_CORS_METHODS.join(", ")
        : config.allowedMethods.join(", ");
      let preflight = apply(TarvaResponse.noContent()).withHeader(
        "Access-Control-Allow-Methods",
        allowMethods,
      );
      const reqHeaders = req.header("access-control-request-headers");
      const allowHeaders = config.allowedHeaders.includes("*")
        ? (reqHeaders && reqHeaders.trim().length > 0 ? reqHeaders : "*")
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

function corsPathMatches(
  rawPath: string,
  matchAll: boolean,
  matchers: readonly RegExp[],
): boolean {
  if (matchAll) return true;
  const normalized = rawPath.trim().replace(/^\/+/, "");
  return matchers.some((re) => re.test(normalized));
}

function compileCorsOriginPattern(raw: string): RegExp {
  const s = raw.trim();
  if (s === "*") return /.*/;
  if (s.startsWith("^")) return new RegExp(s, "i");
  if (s.length >= 2 && ((s.startsWith("/") && s.endsWith("/")) || (s.startsWith("#") && s.endsWith("#")))) {
    return new RegExp(s.slice(1, -1), "i");
  }
  return compileCorsGlob(s);
}

function compileCorsGlob(raw: string): RegExp {
  const s = raw.trim().replace(/^\/+/, "");
  const escaped = s
    .split("*")
    .map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"))
    .join(".*");
  return new RegExp(`^${escaped}$`, "i");
}

// ---- TrustProxies & TrustHosts ----------------------------------------------

export interface ForwardedClient {
  readonly clientIp: string;
  readonly scheme: string;
  readonly host?: string;
  readonly port?: number;
}

export type ForwardedHeaderFlag = "for" | "proto" | "host" | "port";

export interface TrustProxiesOptions {
  /**
   * Trusted proxy IP addresses, IPv4/IPv6 CIDR ranges (e.g. `"10.0.0.0/8"`, `"fd00::/8"`),
   * or `"*"` to explicitly trust all reverse proxies. An empty list trusts no proxies.
   */
  readonly proxies: "*" | readonly string[];
  /**
   * Which `X-Forwarded-*` headers to honor when the immediate peer is trusted.
   * Defaults to `["for", "proto", "host", "port"]`.
   */
  readonly headers?: readonly ForwardedHeaderFlag[];
}

const ALL_FORWARDED_HEADERS: readonly ForwardedHeaderFlag[] = ["for", "proto", "host", "port"];

const FORWARDED_STORE = new AsyncLocalStorage<ForwardedClient>();

type ProxyRule =
  | { readonly kind: "v4"; readonly network: number; readonly mask: number }
  | { readonly kind: "v6"; readonly network: bigint; readonly mask: bigint }
  | { readonly kind: "raw"; readonly value: string };

interface ProxyMatcher {
  readonly trustAll: boolean;
  matches(ip: string): boolean;
}

function compileProxyMatcher(proxies: "*" | readonly string[]): ProxyMatcher {
  if (proxies === "*" || proxies.includes("*")) {
    return { trustAll: true, matches: () => true };
  }
  const rules: ProxyRule[] = [];
  for (const entry of proxies) {
    const trimmed = entry.trim();
    if (!trimmed) continue;
    const slash = trimmed.indexOf("/");
    if (slash >= 0) {
      const addr = normalizeIp(trimmed.slice(0, slash));
      const prefixRaw = trimmed.slice(slash + 1).trim();
      if (!/^\d+$/.test(prefixRaw)) {
        throw new Error(`invalid trusted proxy CIDR '${entry}'`);
      }
      const prefix = Number.parseInt(prefixRaw, 10);
      const v4 = parseIpv4(addr);
      if (v4 !== undefined) {
        if (prefix < 0 || prefix > 32) {
          throw new Error(`invalid IPv4 CIDR prefix length in '${entry}'`);
        }
        const mask = prefix === 0 ? 0 : (0xffffffff << (32 - prefix)) >>> 0;
        rules.push({ kind: "v4", network: (v4 & mask) >>> 0, mask });
        continue;
      }
      const v6 = parseIpv6(addr);
      if (v6 !== undefined) {
        if (prefix < 0 || prefix > 128) {
          throw new Error(`invalid IPv6 CIDR prefix length in '${entry}'`);
        }
        const full = (1n << 128n) - 1n;
        const mask = prefix === 0 ? 0n : full ^ ((1n << BigInt(128 - prefix)) - 1n);
        rules.push({ kind: "v6", network: v6 & mask, mask });
        continue;
      }
      throw new Error(`invalid trusted proxy CIDR '${entry}'`);
    }

    const norm = normalizeIp(trimmed);
    const v4 = parseIpv4(norm);
    if (v4 !== undefined) {
      rules.push({ kind: "v4", network: v4, mask: 0xffffffff });
      continue;
    }
    const v6 = parseIpv6(norm);
    if (v6 !== undefined) {
      rules.push({ kind: "v6", network: v6, mask: (1n << 128n) - 1n });
      continue;
    }
    rules.push({ kind: "raw", value: trimmed });
  }

  return {
    trustAll: false,
    matches(ip: string): boolean {
      if (rules.length === 0) return false;
      const norm = normalizeIp(ip);
      const v4 = parseIpv4(norm);
      if (v4 !== undefined) {
        for (const r of rules) {
          if (r.kind === "v4" && ((v4 & r.mask) >>> 0) === r.network) return true;
        }
        return false;
      }
      const v6 = parseIpv6(norm);
      if (v6 !== undefined) {
        for (const r of rules) {
          if (r.kind === "v6" && (v6 & r.mask) === r.network) return true;
        }
        return false;
      }
      for (const r of rules) {
        if (r.kind === "raw" && r.value === ip.trim()) return true;
      }
      return false;
    },
  };
}

function resolveClientIpFromForwardedFor(
  headers: readonly string[],
  remote: string,
  matcher: ProxyMatcher,
): string {
  const hops: string[] = [];
  for (const header of headers) {
    for (const part of header.split(",")) {
      const trimmed = part.trim();
      if (trimmed) hops.push(trimmed);
    }
  }
  if (hops.length === 0) return remote;
  if (matcher.trustAll) return hops[0]!;
  // Walk right-to-left skipping trusted reverse proxies so clients cannot spoof leftmost hops.
  for (let i = hops.length - 1; i >= 0; i--) {
    const hop = hops[i]!;
    if (!matcher.matches(hop)) {
      return hop;
    }
  }
  return hops[0]!;
}

function parseForwardedProto(value: string | undefined): string {
  const raw = firstForwarded(value)?.toLowerCase();
  if (raw === "https" || raw === "http") return raw;
  return "http";
}

function parseForwardedHost(value: string | undefined, fallback: string | undefined): string | undefined {
  const raw = firstForwarded(value);
  if (!raw || /[\s\x00-\x1f]/.test(raw)) return fallback;
  return raw;
}

/**
 * Resolves real client IP, scheme, host, and port from `X-Forwarded-*` headers ONLY when
 * `request.remoteAddress` matches a configured trusted proxy IP/CIDR (or explicit `"*"` opt-in),
 * preventing untrusted clients from spoofing client IP or HTTPS scheme.
 */
export function trustProxies(options: TrustProxiesOptions): Middleware {
  const matcher = compileProxyMatcher(options.proxies);
  const enabled = new Set<ForwardedHeaderFlag>(options.headers ?? ALL_FORWARDED_HEADERS);

  return (req, next) => {
    const remote = req.remoteAddress ?? "127.0.0.1";
    if (!matcher.matches(remote)) return next(req);

    const client: ForwardedClient = {
      clientIp: enabled.has("for")
        ? resolveClientIpFromForwardedFor(req.headersAll("x-forwarded-for"), remote, matcher)
        : remote,
      scheme: enabled.has("proto") ? parseForwardedProto(req.header("x-forwarded-proto")) : "http",
      host: enabled.has("host")
        ? parseForwardedHost(req.header("x-forwarded-host"), req.header("host"))
        : req.header("host"),
      port: enabled.has("port") ? parsePort(firstForwarded(req.header("x-forwarded-port"))) : undefined,
    };
    return FORWARDED_STORE.run(client, () => next(req));
  };
}

export const TrustProxies = {
  of(...proxyIps: string[]): Middleware {
    return trustProxies({ proxies: proxyIps });
  },

  all(): Middleware {
    return trustProxies({ proxies: "*" });
  },

  current(): ForwardedClient | undefined {
    return FORWARDED_STORE.getStore();
  },

  clientIp(req: TarvaRequest): string {
    return FORWARDED_STORE.getStore()?.clientIp ?? req.remoteAddress ?? "127.0.0.1";
  },

  scheme(): string {
    return FORWARDED_STORE.getStore()?.scheme ?? "http";
  },

  isSecure(): boolean {
    return (FORWARDED_STORE.getStore()?.scheme ?? "http").toLowerCase() === "https";
  },

  host(req: TarvaRequest): string | undefined {
    return FORWARDED_STORE.getStore()?.host ?? req.header("host");
  },

  port(): number | undefined {
    return FORWARDED_STORE.getStore()?.port;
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
  if (!raw || !/^\d{1,5}$/.test(raw)) return undefined;
  const n = Number.parseInt(raw, 10);
  return n >= 1 && n <= 65535 ? n : undefined;
}

function normalizeIp(raw: string): string {
  let s = raw.trim();
  if (s.startsWith("[") && s.endsWith("]")) {
    s = s.slice(1, -1);
  }
  const pct = s.indexOf("%");
  if (pct >= 0) {
    s = s.slice(0, pct);
  }
  const lower = s.toLowerCase();
  if (lower.startsWith("::ffff:")) {
    const maybeV4 = s.slice(7);
    if (parseIpv4(maybeV4) !== undefined) {
      return maybeV4;
    }
  }
  return s;
}

function parseIpv4(ip: string): number | undefined {
  const parts = ip.split(".");
  if (parts.length !== 4) return undefined;
  let out = 0;
  for (const part of parts) {
    if (!/^\d{1,3}$/.test(part)) return undefined;
    if (part.length > 1 && part.startsWith("0")) return undefined;
    const n = Number.parseInt(part, 10);
    if (n < 0 || n > 255) return undefined;
    out = ((out << 8) | n) >>> 0;
  }
  return out >>> 0;
}

function parseIpv6(ip: string): bigint | undefined {
  if (!ip.includes(":")) return undefined;
  const doubleColonParts = ip.split("::");
  if (doubleColonParts.length > 2) return undefined;

  const parseSide = (side: string, allowEmbeddedV4: boolean): number[] | undefined => {
    if (side === "") return [];
    const tokens = side.split(":");
    const groups: number[] = [];
    for (let i = 0; i < tokens.length; i++) {
      const tok = tokens[i]!;
      if (allowEmbeddedV4 && i === tokens.length - 1 && tok.includes(".")) {
        const v4 = parseIpv4(tok);
        if (v4 === undefined) return undefined;
        groups.push((v4 >>> 16) & 0xffff, v4 & 0xffff);
      } else {
        if (!/^[0-9a-fA-F]{1,4}$/.test(tok)) return undefined;
        groups.push(Number.parseInt(tok, 16));
      }
    }
    return groups;
  };

  let fullGroups: number[];
  if (doubleColonParts.length === 2) {
    const left = parseSide(doubleColonParts[0]!, false);
    const right = parseSide(doubleColonParts[1]!, true);
    if (!left || !right) return undefined;
    const missing = 8 - (left.length + right.length);
    if (missing <= 0) return undefined;
    fullGroups = [...left, ...new Array<number>(missing).fill(0), ...right];
  } else {
    const groups = parseSide(ip, true);
    if (!groups || groups.length !== 8) return undefined;
    fullGroups = groups;
  }

  let out = 0n;
  for (const g of fullGroups) {
    out = (out << 16n) | BigInt(g);
  }
  return out;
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
    return TarvaResponse.json(body, healthy ? 200 : 503).withHeader("Cache-Control", "no-store");
  };
}

// ---- MaintenanceMode --------------------------------------------------------

export interface MaintenanceModeOptions {
  /** Whether maintenance mode is active (boolean or dynamic predicate). Defaults to `true` in `maintenanceMode(options)`. */
  readonly active?: boolean | (() => boolean);
  /** Value for the `Retry-After` response header in seconds (omitted when `<= 0` or unset). */
  readonly retryAfterSeconds?: number;
  /** Secret bypass token: hitting `/<secret>` sets the bypass cookie and redirects to `redirectTo`. */
  readonly secret?: string;
  /**
   * Optional HMAC signing key for the bypass cookie. When set, the bypass cookie is HMAC-SHA256
   * signed with an embedded expiry timestamp; when omitted, SHA-256 of `secret` is used (matching
   * Tarva Java's `MaintenanceMode`).
   */
  readonly signingKey?: string;
  /** Redirect location after a successful `/<secret>` bypass hit. Defaults to `"/"`. */
  readonly redirectTo?: string;
  /** Bypass cookie lifetime in seconds. Defaults to `43200` (12 hours). */
  readonly cookieMaxAgeSeconds?: number;
  /** Exempt path patterns (exact paths like `"/up"` or glob wildcards like `"/health/*"`). */
  readonly except?: readonly string[];
  /** HTTP status code for maintenance responses. Defaults to `503`. */
  readonly status?: number;
  /** Custom JSON payload when `req.wantsJson()` is true. */
  readonly jsonBody?: Record<string, unknown>;
  /** Custom HTML body when `req.wantsJson()` is false. */
  readonly htmlBody?: string;
  /** Custom response renderer overriding default JSON/HTML/text 503 responses. */
  readonly render?: (req: TarvaRequest) => TarvaResponse | Promise<TarvaResponse>;
}

const DEFAULT_BYPASS_MAX_AGE_SECONDS = 12 * 3600;

interface ResolvedMaintenanceConfig {
  readonly active: boolean;
  readonly retryAfterSeconds: number;
  readonly secret?: string;
  readonly signingKey?: string;
  readonly redirectTo: string;
  readonly cookieMaxAgeSeconds: number;
  readonly except: readonly string[];
  readonly status: number;
  readonly jsonBody?: Record<string, unknown>;
  readonly htmlBody?: string;
  readonly render?: (req: TarvaRequest) => TarvaResponse | Promise<TarvaResponse>;
}

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

function matchesMaintenanceExcept(path: string, patterns: readonly string[]): boolean {
  if (patterns.length === 0) return false;
  const cleanPath = path.replace(/^\/+/, "");
  for (const pattern of patterns) {
    const cleanPattern = pattern.replace(/^\/+/, "");
    if (Str.isMatch(cleanPattern, cleanPath)) return true;
  }
  return false;
}

function createBypassCookieValue(secret: string, signingKey: string | undefined, maxAgeSeconds: number): string {
  if (signingKey) {
    const expiresAt = nowMs() + maxAgeSeconds * 1000;
    const sig = hmacSha256Hex(signingKey, `${secret}:${expiresAt}`);
    return `${expiresAt}.${sig}`;
  }
  return sha256Hex(secret);
}

function verifyBypassCookieValue(
  cookie: string,
  secret: string,
  signingKey: string | undefined,
): boolean {
  if (signingKey) {
    const dot = cookie.indexOf(".");
    if (dot <= 0) return false;
    const rawExp = cookie.slice(0, dot);
    const sig = cookie.slice(dot + 1);
    if (!/^\d+$/.test(rawExp) || !sig) return false;
    const expectedSig = hmacSha256Hex(signingKey, `${secret}:${rawExp}`);
    if (!constantTimeEquals(sig, expectedSig)) return false;
    const expiresAt = Number(rawExp);
    return Number.isFinite(expiresAt) && nowMs() <= expiresAt;
  }
  return constantTimeEquals(cookie, sha256Hex(secret));
}

function buildMaintenanceMiddleware(getConfig: () => ResolvedMaintenanceConfig): Middleware {
  return async (req, next) => {
    const cfg = getConfig();
    if (!cfg.active || matchesMaintenanceExcept(req.path, cfg.except)) {
      return next(req);
    }

    const secret = cfg.secret?.trim() ? cfg.secret : undefined;
    if (secret) {
      if (req.path === `/${secret}`) {
        const token = createBypassCookieValue(secret, cfg.signingKey, cfg.cookieMaxAgeSeconds);
        return TarvaResponse.redirect(cfg.redirectTo).withCookie(
          Cookie.of(MaintenanceMode.BYPASS_COOKIE, token, cfg.cookieMaxAgeSeconds),
        );
      }
      const cookie = req.cookie(MaintenanceMode.BYPASS_COOKIE);
      if (cookie && verifyBypassCookieValue(cookie, secret, cfg.signingKey)) {
        return next(req);
      }
    }

    let res: TarvaResponse;
    if (cfg.render) {
      res = await cfg.render(req);
    } else if (req.wantsJson()) {
      res = TarvaResponse.json(cfg.jsonBody ?? { message: "Service Unavailable" }, cfg.status);
    } else if (cfg.htmlBody !== undefined) {
      res = TarvaResponse.html(cfg.htmlBody, cfg.status);
    } else {
      res = TarvaResponse.text("Service Unavailable", cfg.status);
    }

    if (cfg.retryAfterSeconds > 0 && !res.header("retry-after")) {
      res = res.withHeader("Retry-After", String(cfg.retryAfterSeconds));
    }
    return res;
  };
}

export class MaintenanceMode {
  static readonly BYPASS_COOKIE = "tarva_maintenance_bypass";

  private active = false;
  private retryAfterSeconds = 0;
  private secret?: string;
  private signingKey?: string;
  private redirectTo = "/";
  private cookieMaxAgeSeconds = DEFAULT_BYPASS_MAX_AGE_SECONDS;
  private exceptPatterns: string[] = [];
  private status = 503;
  private jsonBody?: Record<string, unknown>;
  private htmlBody?: string;
  private renderFn?: (req: TarvaRequest) => TarvaResponse | Promise<TarvaResponse>;
  private readonly defaults: Omit<MaintenanceModeOptions, "active">;

  constructor(defaults: Omit<MaintenanceModeOptions, "active"> = {}) {
    this.defaults = defaults;
    this.applyDefaults();
  }

  private applyDefaults(): void {
    this.retryAfterSeconds = this.defaults.retryAfterSeconds ?? 0;
    this.secret = this.defaults.secret;
    this.signingKey = this.defaults.signingKey;
    this.redirectTo = this.defaults.redirectTo ?? "/";
    this.cookieMaxAgeSeconds = this.defaults.cookieMaxAgeSeconds ?? DEFAULT_BYPASS_MAX_AGE_SECONDS;
    this.exceptPatterns = [...(this.defaults.except ?? [])];
    this.status = this.defaults.status ?? 503;
    this.jsonBody = this.defaults.jsonBody;
    this.htmlBody = this.defaults.htmlBody;
    this.renderFn = this.defaults.render;
  }

  down(options: Omit<MaintenanceModeOptions, "active">): void;
  down(retryAfterSeconds: number, secret?: string, ...allowedPaths: string[]): void;
  down(
    retryAfterOrOptions: number | Omit<MaintenanceModeOptions, "active">,
    secret?: string,
    ...allowedPaths: string[]
  ): void {
    this.applyDefaults();
    this.active = true;
    if (typeof retryAfterOrOptions === "number") {
      this.retryAfterSeconds = retryAfterOrOptions;
      this.secret = secret;
      this.exceptPatterns = [...(this.defaults.except ?? []), ...allowedPaths];
    } else {
      const opts = retryAfterOrOptions;
      if (opts.retryAfterSeconds !== undefined) this.retryAfterSeconds = opts.retryAfterSeconds;
      if (opts.secret !== undefined) this.secret = opts.secret;
      if (opts.signingKey !== undefined) this.signingKey = opts.signingKey;
      if (opts.redirectTo !== undefined) this.redirectTo = opts.redirectTo;
      if (opts.cookieMaxAgeSeconds !== undefined) this.cookieMaxAgeSeconds = opts.cookieMaxAgeSeconds;
      if (opts.except !== undefined) this.exceptPatterns = [...opts.except];
      if (opts.status !== undefined) this.status = opts.status;
      if (opts.jsonBody !== undefined) this.jsonBody = opts.jsonBody;
      if (opts.htmlBody !== undefined) this.htmlBody = opts.htmlBody;
      if (opts.render !== undefined) this.renderFn = opts.render;
    }
  }

  up(): void {
    this.active = false;
    this.applyDefaults();
  }

  isDown(): boolean {
    return this.active;
  }

  middleware(): Middleware {
    return buildMaintenanceMiddleware(() => ({
      active: this.active,
      retryAfterSeconds: this.retryAfterSeconds,
      secret: this.secret,
      signingKey: this.signingKey,
      redirectTo: this.redirectTo,
      cookieMaxAgeSeconds: this.cookieMaxAgeSeconds,
      except: this.exceptPatterns,
      status: this.status,
      jsonBody: this.jsonBody,
      htmlBody: this.htmlBody,
      render: this.renderFn,
    }));
  }
}

/**
 * Laravel-style maintenance mode middleware: accepts either a mutable `MaintenanceMode` controller
 * instance or declarative `MaintenanceModeOptions` (with optional dynamic `active: () => boolean`).
 */
export function maintenanceMode(stateOrOptions: MaintenanceMode | MaintenanceModeOptions): Middleware {
  if (stateOrOptions instanceof MaintenanceMode) {
    return stateOrOptions.middleware();
  }
  const opts = stateOrOptions;
  return buildMaintenanceMiddleware(() => {
    const active =
      opts.active === undefined
        ? true
        : typeof opts.active === "function"
          ? opts.active()
          : opts.active;
    return {
      active,
      retryAfterSeconds: opts.retryAfterSeconds ?? 0,
      secret: opts.secret,
      signingKey: opts.signingKey,
      redirectTo: opts.redirectTo ?? "/",
      cookieMaxAgeSeconds: opts.cookieMaxAgeSeconds ?? DEFAULT_BYPASS_MAX_AGE_SECONDS,
      except: opts.except ?? [],
      status: opts.status ?? 503,
      jsonBody: opts.jsonBody,
      htmlBody: opts.htmlBody,
      render: opts.render,
    };
  });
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

/** Answers `200`, `206` or `416` for `bytes`, following the request's `Range` header. */
export function serveBytesWithRange(
  req: TarvaRequest,
  bytes: Uint8Array,
  contentType: string,
  options: RangeOptions = {},
): TarvaResponse {
  return serveRange(req, bytes.byteLength, options, (status, start, size) =>
    TarvaResponse.bytes(status, bytes.subarray(start, start + size), contentType),
  );
}

export interface RangeOptions {
  /**
   * The `Last-Modified` value the content is sent with. A range is honored only when `If-Range`, if
   * the request has one, names the same value, so a resumed download cannot mix two versions.
   */
  readonly lastModified?: string;
}

/**
 * Answers `200`, `206` or `416` for the file at `path`, following the request's `Range` header. The
 * file is sent from disk, never read into memory as a whole. A missing file answers `404`.
 */
export async function serveFileWithRange(
  req: TarvaRequest,
  path: string,
  contentType: string,
  options: RangeOptions = {},
): Promise<TarvaResponse> {
  const info = await stat(path).catch((error: NodeJS.ErrnoException) => {
    if (error.code === "ENOENT" || error.code === "ENOTDIR") return undefined;
    throw error;
  });
  if (!info?.isFile()) throw HttpException.notFound();
  return serveRange(
    req,
    info.size,
    options,
    (status, offset, size) =>
      new TarvaResponse(
        status,
        [
          { name: "Content-Type", value: contentType },
          { name: "Content-Length", value: String(size) },
        ],
        size === 0 ? { kind: "empty" } : { kind: "file", path, offset, size },
      ),
  );
}

function serveRange(
  req: TarvaRequest,
  total: number,
  options: RangeOptions,
  respond: (status: number, start: number, size: number) => TarvaResponse,
): TarvaResponse {
  const condition = req.header("if-range")?.trim();
  // Tarva's entity tags are weak, which rules them out for `If-Range`: only a date can match.
  const header =
    condition === undefined || condition === options.lastModified ? req.header("range") : undefined;
  let range: ByteRange | undefined;
  try {
    range = parseByteRange(header, total);
  } catch {
    return TarvaResponse.status(416)
      .withHeader("Accept-Ranges", "bytes")
      .withHeader("Content-Range", `bytes */${total}`);
  }
  if (!range) return respond(200, 0, total).withHeader("Accept-Ranges", "bytes");
  const size = range.end - range.start + 1;
  return respond(206, range.start, size)
    .withHeader("Accept-Ranges", "bytes")
    .withHeader("Content-Range", `bytes ${range.start}-${range.end}/${total}`)
    .withHeader("Content-Length", String(size));
}

function sha256Hex(value: string): string {
  return createHash("sha256").update(value, "utf8").digest("hex");
}

function hmacSha256Hex(key: string, value: string): string {
  return createHmac("sha256", key).update(value, "utf8").digest("hex");
}

function constantTimeEquals(a: string, b: string): boolean {
  const ba = Buffer.from(a, "utf8");
  const bb = Buffer.from(b, "utf8");
  if (ba.length !== bb.length) return false;
  return timingSafeEqual(ba, bb);
}
