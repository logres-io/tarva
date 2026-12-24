import * as nodeCrypto from "node:crypto";
import {
  createCipheriv,
  createDecipheriv,
  createHash,
  createHmac,
  randomBytes,
  scrypt as scryptCb,
  timingSafeEqual,
} from "node:crypto";
import { promisify } from "node:util";
import { Current, HttpException } from "@tarvajs/core";

const scrypt = promisify(scryptCb);
const UTF8_ENC = new TextEncoder();
const UTF8_DEC = new TextDecoder();

/** Wrapper for decrypted secrets that prevents accidental logging or JSON serialization. */
export class Encrypted<T = string> {
  readonly #value: T;
  constructor(value: T) {
    this.#value = value;
  }
  reveal(): T {
    return this.#value;
  }
  toString(): string {
    return "[REDACTED]";
  }
  toJSON(): string {
    return "[REDACTED]";
  }
}

export class Encrypter {
  private readonly keys: readonly Buffer[];

  constructor(primaryKey: string | Uint8Array, previousKeys: readonly (string | Uint8Array)[] = []) {
    this.keys = [parseAppKey(primaryKey), ...previousKeys.map(parseAppKey)];
  }

  static generateKey(): string {
    return `base64:${randomBytes(32).toString("base64")}`;
  }

  encrypt(plaintext: string): string {
    const key = this.keys[0]!;
    const iv = randomBytes(12);
    const cipher = createCipheriv("aes-256-gcm", key, iv);
    const encrypted = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
    const tag = cipher.getAuthTag();
    const payload = {
      v: 1,
      alg: "aes-256-gcm",
      iv: iv.toString("base64url"),
      tag: tag.toString("base64url"),
      ct: encrypted.toString("base64url"),
    };
    return Buffer.from(JSON.stringify(payload), "utf8").toString("base64url");
  }

  decrypt(token: string): string {
    let parsed: { v?: number; alg?: string; iv?: string; tag?: string; ct?: string };
    try {
      parsed = JSON.parse(Buffer.from(token, "base64url").toString("utf8")) as typeof parsed;
    } catch {
      throw new Error("Invalid encrypted payload.");
    }
    if (
      parsed.v !== 1 ||
      parsed.alg !== "aes-256-gcm" ||
      typeof parsed.iv !== "string" ||
      !parsed.iv ||
      typeof parsed.tag !== "string" ||
      !parsed.tag ||
      typeof parsed.ct !== "string"
    ) {
      throw new Error("Malformed encrypted payload.");
    }
    const iv = Buffer.from(parsed.iv, "base64url");
    const tag = Buffer.from(parsed.tag, "base64url");
    const ct = Buffer.from(parsed.ct, "base64url");

    for (const key of this.keys) {
      try {
        const decipher = createDecipheriv("aes-256-gcm", key, iv);
        decipher.setAuthTag(tag);
        const out = Buffer.concat([decipher.update(ct), decipher.final()]);
        return out.toString("utf8");
      } catch {
        // Try next rotated key
      }
    }
    throw new Error("Unable to decrypt payload with configured keys.");
  }

  decryptSecret(token: string): Encrypted<string> {
    return new Encrypted(this.decrypt(token));
  }

  /** Computes an HMAC-SHA256 hex digest using the primary key (for cookie-name binding, etc.). */
  hmacHex(value: string): string {
    return createHmac("sha256", this.keys[0]!).update(value, "utf8").digest("hex");
  }

  /** Verifies an HMAC-SHA256 hex digest against the primary and any rotated previous keys. */
  verifyHmacHex(value: string, expectedHex: string): boolean {
    for (const key of this.keys) {
      const computed = createHmac("sha256", key).update(value, "utf8").digest("hex");
      if (constantTimeEquals(computed, expectedHex)) {
        return true;
      }
    }
    return false;
  }
}

function parseAppKey(input: string | Uint8Array): Buffer {
  if (input instanceof Uint8Array) {
    if (input.byteLength !== 32) {
      throw new Error(`APP_KEY must be 32 bytes (got ${input.byteLength}).`);
    }
    return Buffer.from(input);
  }
  const raw = input.startsWith("base64:")
    ? Buffer.from(input.slice("base64:".length), "base64")
    : Buffer.from(input, "utf8");
  if (raw.byteLength !== 32) {
    throw new Error(`APP_KEY must decode to 32 bytes (got ${raw.byteLength}).`);
  }
  return raw;
}

interface NodeArgon2Options {
  readonly message: string;
  readonly nonce: Uint8Array;
  readonly parallelism: number;
  readonly tagLength: number;
  readonly memory: number;
  readonly passes: number;
}

type NodeArgon2 = (
  algorithm: "argon2id",
  options: NodeArgon2Options,
  callback: (error: Error | null, derived: Uint8Array) => void,
) => void;

/** Verifies a hash made by `Bun.password` (`$argon2id$v=19$m=65536,t=2,p=1$salt$hash`) on Node.js. */
async function verifyArgon2id(password: string, storedHash: string): Promise<boolean> {
  const match =
    /^\$argon2id\$v=19\$m=(\d+),t=(\d+),p=(\d+)\$([A-Za-z0-9+/]+)\$([A-Za-z0-9+/]+)$/.exec(storedHash);
  if (!match) return false;
  const argon2 = (nodeCrypto as unknown as { argon2?: NodeArgon2 }).argon2;
  if (!argon2) {
    // Answering "wrong password" would hide why nobody can log in.
    throw new Error("Verifying an argon2id password hash needs Node.js 24.7 or later, or Bun.");
  }
  const expected = Buffer.from(match[5]!, "base64");
  const actual = await new Promise<Uint8Array>((resolve, reject) => {
    argon2(
      "argon2id",
      {
        message: password,
        nonce: Buffer.from(match[4]!, "base64"),
        parallelism: Number(match[3]),
        tagLength: expected.byteLength,
        memory: Number(match[1]),
        passes: Number(match[2]),
      },
      (error, derived) => (error ? reject(error) : resolve(derived)),
    );
  });
  return actual.byteLength === expected.byteLength && timingSafeEqual(actual, expected);
}

interface BunPasswordApi {
  hash(password: string, opts?: { algorithm?: "argon2id" | "bcrypt" }): Promise<string>;
  verify(password: string, hash: string): Promise<boolean>;
}

function getBunPassword(): BunPasswordApi | undefined {
  const b = (globalThis as unknown as { Bun?: { password?: BunPasswordApi } }).Bun;
  return b?.password;
}

/**
 * Dual-target password hasher:
 * - On Bun: uses native Zig `Bun.password` (`argon2id`).
 * - On Node.js: uses built-in `node:crypto.scrypt` (`$tarva-scrypt$...`).
 * Each verifies the other's hashes, so an app can move between the two. Node.js needs 24.7 or later
 * to verify `argon2id`.
 */
export const Hasher = {
  async hash(password: string): Promise<string> {
    const bunPw = getBunPassword();
    if (bunPw) {
      return bunPw.hash(password, { algorithm: "argon2id" });
    }
    const salt = randomBytes(16);
    const derived = (await scrypt(password, salt, 32)) as Buffer;
    return `$tarva-scrypt$v=1$${salt.toString("base64url")}$${derived.toString("base64url")}`;
  },

  async verify(password: string, storedHash: string): Promise<boolean> {
    if (storedHash.startsWith("$tarva-scrypt$v=1$")) {
      const parts = storedHash.split("$");
      if (parts.length !== 5) return false;
      const salt = Buffer.from(parts[3]!, "base64url");
      const expected = Buffer.from(parts[4]!, "base64url");
      const actual = (await scrypt(password, salt, expected.byteLength)) as Buffer;
      return actual.byteLength === expected.byteLength && timingSafeEqual(actual, expected);
    }
    const bunPw = getBunPassword();
    if (bunPw) {
      return bunPw.verify(password, storedHash);
    }
    if (storedHash.startsWith("$argon2id$")) return verifyArgon2id(password, storedHash);
    return false;
  },
} as const;

export const SignedUrl = {
  sign(url: string, secret: string, expiresAt?: Date): string {
    const u = new URL(url, "http://tarva.local");
    if (expiresAt) {
      u.searchParams.set("expires", String(Math.floor(expiresAt.getTime() / 1000)));
    }
    u.searchParams.delete("signature");
    const canonical = `${u.pathname}?${u.searchParams.toString()}`;
    const sig = createHmac("sha256", secret).update(canonical).digest("base64url");
    u.searchParams.set("signature", sig);
    const isAbsolute = /^https?:\/\//i.test(url);
    return isAbsolute ? u.toString() : `${u.pathname}${u.search}`;
  },

  verify(url: string, secret: string, now?: Date): boolean {
    const u = new URL(url, "http://tarva.local");
    const sig = u.searchParams.get("signature");
    if (!sig) return false;
    const expStr = u.searchParams.get("expires");
    if (expStr !== null) {
      const exp = Number(expStr);
      const current = (now ?? (Current.hasApp() ? Current.app().clock.now() : new Date())).getTime() / 1000;
      if (!Number.isFinite(exp) || current > exp) return false;
    }
    u.searchParams.delete("signature");
    const canonical = `${u.pathname}?${u.searchParams.toString()}`;
    const expected = createHmac("sha256", secret).update(canonical).digest("base64url");
    const a = UTF8_ENC.encode(sig);
    const b = UTF8_ENC.encode(expected);
    return a.byteLength === b.byteLength && timingSafeEqual(a, b);
  },

  assertValid(url: string, secret: string, now?: Date): void {
    if (!SignedUrl.verify(url, secret, now)) {
      throw new HttpException(403, "Invalid or expired signature.");
    }
  },
} as const;

export function sha256Hex(data: Uint8Array | string): string {
  const bytes = typeof data === "string" ? UTF8_ENC.encode(data) : data;
  return createHash("sha256").update(bytes).digest("hex");
}

export function constantTimeEquals(a: string | Uint8Array, b: string | Uint8Array): boolean {
  const ba = typeof a === "string" ? UTF8_ENC.encode(a) : a;
  const bb = typeof b === "string" ? UTF8_ENC.encode(b) : b;
  return ba.byteLength === bb.byteLength && timingSafeEqual(ba, bb);
}

export { UTF8_DEC, UTF8_ENC };
