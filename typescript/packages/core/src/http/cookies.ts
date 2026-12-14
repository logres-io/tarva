export type SameSite = "Lax" | "Strict" | "None";

export interface CookieOptions {
  maxAgeSeconds?: number;
  expires?: Date;
  path?: string;
  domain?: string;
  secure?: boolean;
  httpOnly?: boolean;
  sameSite?: SameSite;
}

export class Cookie {
  readonly name: string;
  readonly value: string;
  readonly maxAgeSeconds?: number;
  readonly expires?: Date;
  readonly path: string;
  readonly domain?: string;
  readonly secure: boolean;
  readonly httpOnly: boolean;
  readonly sameSite: SameSite;

  constructor(name: string, value: string, opts: CookieOptions = {}) {
    if (!name || /[\x00-\x20\x7f;=,]/.test(name)) {
      throw new Error(`invalid cookie name: '${name}'`);
    }
    if (/[\r\n;]/.test(value)) {
      throw new Error(`invalid cookie value for '${name}'`);
    }
    this.name = name;
    this.value = value;
    this.maxAgeSeconds = opts.maxAgeSeconds;
    this.expires = opts.expires;
    this.path = opts.path ?? "/";
    this.domain = opts.domain;
    this.secure = opts.secure ?? false;
    this.httpOnly = opts.httpOnly ?? true;
    this.sameSite = opts.sameSite ?? "Lax";
  }

  static of(name: string, value: string, maxAgeSeconds?: number): Cookie {
    return new Cookie(name, value, { maxAgeSeconds });
  }

  static session(name: string, value: string): Cookie {
    return new Cookie(name, value);
  }

  static forget(name: string): Cookie {
    return new Cookie(name, "", { maxAgeSeconds: 0, expires: new Date(0) });
  }

  toSetCookieHeader(): string {
    const parts = [`${this.name}=${this.value}`];
    if (this.maxAgeSeconds !== undefined) parts.push(`Max-Age=${this.maxAgeSeconds}`);
    if (this.expires !== undefined) parts.push(`Expires=${this.expires.toUTCString()}`);
    if (this.path) parts.push(`Path=${this.path}`);
    if (this.domain) parts.push(`Domain=${this.domain}`);
    if (this.secure) parts.push("Secure");
    if (this.httpOnly) parts.push("HttpOnly");
    if (this.sameSite) parts.push(`SameSite=${this.sameSite}`);
    return parts.join("; ");
  }
}

export function parseRequestCookies(cookieHeader: string | undefined): Record<string, string> {
  if (!cookieHeader) return {};
  const out: Record<string, string> = {};
  for (const part of cookieHeader.split(";")) {
    const eq = part.indexOf("=");
    if (eq <= 0) continue;
    const key = part.slice(0, eq).trim();
    const val = part.slice(eq + 1).trim();
    if (key && !(key in out)) {
      out[key] = val;
    }
  }
  return out;
}
