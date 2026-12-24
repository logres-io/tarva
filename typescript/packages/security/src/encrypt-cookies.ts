import {
  Current,
  TarvaResponse,
  type HeaderPair,
  type Middleware,
  type TarvaRequest,
} from "@tarvajs/core";
import type { Encrypter } from "./crypto.js";

/**
 * Encrypts and decrypts cookie values with a cookie-name-bound HMAC prefix (`hmac(name)|value`)
 * matching Tarva Java's `CookieCipher` / `EncryptCookies` anti-cookie-swapping design.
 * Replaying a valid ciphertext under a different cookie name fails verification.
 */
export const CookieCipher = {
  encrypt(encrypter: Encrypter, cookieName: string, plaintext: string): string {
    const prefix = encrypter.hmacHex(cookieName);
    return encrypter.encrypt(`${prefix}|${plaintext}`);
  },

  decrypt(encrypter: Encrypter, cookieName: string, ciphertext: string): string | undefined {
    let decrypted: string;
    try {
      decrypted = encrypter.decrypt(ciphertext);
    } catch {
      return undefined;
    }
    const sep = decrypted.indexOf("|");
    if (sep <= 0) return undefined;
    const prefix = decrypted.slice(0, sep);
    if (!encrypter.verifyHmacHex(cookieName, prefix)) {
      return undefined;
    }
    return decrypted.slice(sep + 1);
  },
} as const;

export interface EncryptCookiesOptions {
  /** Cookie names excluded from encryption/decryption (e.g. `["XSRF-TOKEN", "theme"]`). */
  readonly except?: readonly string[];
}

function isExpiredSetCookie(value: string, attributes: readonly string[]): boolean {
  for (const attr of attributes) {
    const lower = attr.trim().toLowerCase();
    if (lower.startsWith("max-age=")) {
      const n = Number(lower.slice("max-age=".length).trim());
      if (Number.isFinite(n) && n <= 0) return true;
    }
    if (lower.startsWith("expires=")) {
      const ts = Date.parse(attr.trim().slice("expires=".length).trim());
      if (Number.isFinite(ts) && ts <= 0 && value === "") return true;
    }
  }
  return false;
}

function encryptSetCookieHeader(
  rawHeader: string,
  encrypter: Encrypter,
  exceptSet: ReadonlySet<string>,
): string {
  const parts = rawHeader.split(";");
  const first = parts[0] ?? "";
  const eq = first.indexOf("=");
  if (eq <= 0) return rawHeader;

  const name = first.slice(0, eq).trim();
  const value = first.slice(eq + 1).trim();
  const attributes = parts.slice(1);

  if (exceptSet.has(name) || isExpiredSetCookie(value, attributes)) {
    return rawHeader;
  }

  const encryptedValue = CookieCipher.encrypt(encrypter, name, value);
  return [`${name}=${encryptedValue}`, ...attributes].join(";");
}

/**
 * Middleware that decrypts incoming request cookies and encrypts outgoing `Set-Cookie` headers
 * using `CookieCipher` with cookie-name HMAC binding.
 *
 * Tampered, undecryptable, or swapped incoming cookies are silently discarded (`req.cookie(name)`
 * returns `undefined`).
 */
export function encryptCookies(
  encrypter: Encrypter,
  options: EncryptCookiesOptions = {},
): Middleware {
  // Scripts read this one and send it back, and it is checked as they send it.
  const exceptSet = new Set(["XSRF-TOKEN", ...(options.except ?? [])]);

  return async (req: TarvaRequest, next): Promise<TarvaResponse> => {
    const incoming = req.cookies();
    let inbound = req;
    if (Object.keys(incoming).length > 0) {
      const decrypted: Record<string, string> = {};
      for (const [name, raw] of Object.entries(incoming)) {
        if (exceptSet.has(name)) {
          decrypted[name] = raw;
        } else {
          const plain = CookieCipher.decrypt(encrypter, name, raw);
          if (plain !== undefined) {
            decrypted[name] = plain;
          }
        }
      }
      inbound = req.withCookies(decrypted);
      Current.updateRequest(inbound);
    }

    const res = await next(inbound);
    const hasSetCookie = res.headers.some((h) => h.name.toLowerCase() === "set-cookie");
    if (!hasSetCookie) return res;

    const updatedHeaders: HeaderPair[] = res.headers.map((h) => {
      if (h.name.toLowerCase() !== "set-cookie") return h;
      return {
        name: h.name,
        value: encryptSetCookieHeader(h.value, encrypter, exceptSet),
      };
    });
    return new TarvaResponse(res.status, updatedHeaders, res.body);
  };
}
