import { createHash, createHmac, randomBytes } from "node:crypto";
import { Current, HttpException, TarvaResponse, type Middleware } from "@tarvajs/core";
import { Schema, type Database } from "@tarvajs/database";
import { constantTimeEquals } from "./crypto.js";
import { Auth, type Principal } from "./principal.js";
import { Session } from "./session.js";

const BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

function base32Encode(bytes: Uint8Array): string {
  let bits = 0;
  let value = 0;
  let out = "";
  for (const b of bytes) {
    value = (value << 8) | b;
    bits += 8;
    while (bits >= 5) {
      out += BASE32_ALPHABET[(value >>> (bits - 5)) & 31]!;
      bits -= 5;
    }
  }
  if (bits > 0) {
    out += BASE32_ALPHABET[(value << (5 - bits)) & 31]!;
  }
  return out;
}

function base32Decode(input: string): Uint8Array {
  const clean = input.toUpperCase().replace(/[\s=-]/g, "");
  let bits = 0;
  let value = 0;
  const out: number[] = [];
  for (const ch of clean) {
    const idx = BASE32_ALPHABET.indexOf(ch);
    if (idx < 0) throw new Error(`Invalid Base32 character: ${ch}`);
    value = (value << 5) | idx;
    bits += 5;
    if (bits >= 8) {
      out.push((value >>> (bits - 8)) & 0xff);
      bits -= 8;
    }
  }
  return new Uint8Array(out);
}

/** RFC 6238 Time-based One-Time Password (TOTP) authenticator. */
export const Totp = {
  STEP_SECONDS: 30,
  DIGITS: 6,

  generateSecret(bytes = 20): string {
    return base32Encode(randomBytes(bytes));
  },

  codeAt(secretBase32: string, at: Date, stepSeconds = 30, digits = 6): string {
    const counter = BigInt(Math.floor(at.getTime() / 1000 / stepSeconds));
    const buf = Buffer.alloc(8);
    buf.writeBigUInt64BE(counter, 0);
    const key = base32Decode(secretBase32);
    const hmac = createHmac("sha1", key).update(buf).digest();
    const offset = hmac[hmac.length - 1]! & 0x0f;
    const binCode =
      ((hmac[offset]! & 0x7f) << 24) |
      ((hmac[offset + 1]! & 0xff) << 16) |
      ((hmac[offset + 2]! & 0xff) << 8) |
      (hmac[offset + 3]! & 0xff);
    return String(binCode % 10 ** digits).padStart(digits, "0");
  },

  verify(
    secretBase32: string,
    code: string,
    at?: Date,
    windowSteps = 1,
    stepSeconds = 30,
    digits = 6,
  ): boolean {
    const normalized = code.replace(/\s+/g, "");
    if (!/^\d+$/.test(normalized) || normalized.length !== digits) return false;
    const baseMs = (at ?? (Current.hasApp() ? Current.app().clock.now() : new Date())).getTime();
    for (let delta = -windowSteps; delta <= windowSteps; delta++) {
      const candidate = Totp.codeAt(
        secretBase32,
        new Date(baseMs + delta * stepSeconds * 1000),
        stepSeconds,
        digits,
      );
      if (constantTimeEquals(normalized, candidate)) return true;
    }
    return false;
  },

  otpauthUri(issuer: string, account: string, secretBase32: string): string {
    const label = `${encodeURIComponent(issuer)}:${encodeURIComponent(account)}`;
    return `otpauth://totp/${label}?secret=${encodeURIComponent(secretBase32)}&issuer=${encodeURIComponent(issuer)}&digits=6&period=30`;
  },

  generateRecoveryCodes(count = 8): string[] {
    const codes: string[] = [];
    for (let i = 0; i < count; i++) {
      const hex = randomBytes(5).toString("hex").toUpperCase();
      codes.push(`${hex.slice(0, 5)}-${hex.slice(5)}`);
    }
    return codes;
  },
} as const;

const TWO_FACTOR_KEY = "_tarva_2fa_confirmed_at";
/** The user who passed the check, so that it does not count for the next one to log in here. */
const TWO_FACTOR_USER_KEY = "_tarva_2fa_user";

function principalKey(principal: Principal): string {
  return `${principal.kind}:${principal.id}`;
}

/**
 * Called before `principal` is logged in to `session`. Drops a confirmation that belongs to someone
 * else, and keeps one made just before the login, as in "ask for the code, then log in".
 */
export function keepTwoFactorOnlyFor(
  session: Session,
  principal: Principal,
  previousId: string | undefined,
): void {
  if (session.get(TWO_FACTOR_KEY) === undefined) return;
  const owner = session.get<string>(TWO_FACTOR_USER_KEY);
  const same =
    owner === undefined
      ? previousId === undefined || previousId === principal.id
      : owner === principalKey(principal);
  if (same) session.put(TWO_FACTOR_USER_KEY, principalKey(principal));
  else TwoFactor.clear(session);
}

export const TwoFactor = {
  markConfirmed(session: Session = Session.current()): void {
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    session.put(TWO_FACTOR_KEY, now);
    const principal = Auth.principal();
    if (principal) session.put(TWO_FACTOR_USER_KEY, principalKey(principal));
    else session.forget(TWO_FACTOR_USER_KEY);
  },

  clear(session: Session = Session.current()): void {
    session.forget(TWO_FACTOR_KEY);
    session.forget(TWO_FACTOR_USER_KEY);
  },

  isConfirmed(session: Session = Session.current(), maxAgeSeconds?: number): boolean {
    const ts = session.get<number>(TWO_FACTOR_KEY);
    if (typeof ts !== "number") return false;
    const owner = session.get<string>(TWO_FACTOR_USER_KEY);
    const principal = Auth.principal();
    if (owner !== undefined && principal && owner !== principalKey(principal)) return false;
    if (maxAgeSeconds === undefined) return true;
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    return now - ts <= maxAgeSeconds * 1000;
  },
} as const;

export function requireTwoFactor(opts?: { redirectTo?: string; maxAgeSeconds?: number }): Middleware {
  const redirectTo = opts?.redirectTo ?? "/two-factor-challenge";
  return async (req, next) => {
    const session = Session.maybeCurrent();
    if (session && TwoFactor.isConfirmed(session, opts?.maxAgeSeconds)) {
      return next(req);
    }
    if (req.wantsJson()) {
      throw HttpException.forbidden("Two-factor authentication confirmation required.");
    }
    return TarvaResponse.redirect(redirectTo, 302);
  };
}

/** Persistent SQL-backed password reset token store (SHA-256 hashed tokens, single-use). */
export class DatabasePasswordTokenStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "password_reset_tokens",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("email", 255).primary();
      t.string("token_hash", 64);
      t.bigInteger("expires_at").index();
    });
  }

  async create(email: string, ttlSeconds = 3600): Promise<string> {
    const rawToken = randomBytes(32).toString("base64url");
    const hash = createHash("sha256").update(rawToken).digest("hex");
    const nowSec = Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
    await this.db.table(this.tableName).upsert(
      { email: email.toLowerCase(), token_hash: hash, expires_at: nowSec + ttlSeconds },
      ["email"],
    );
    return rawToken;
  }

  async exists(email: string, rawToken: string): Promise<boolean> {
    const normalized = email.toLowerCase();
    const row = await this.db.table(this.tableName).where("email", normalized).first();
    if (!row) return false;
    const nowSec = Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
    if (Number(row["expires_at"]) < nowSec) {
      await this.db.table(this.tableName).where("email", normalized).delete();
      return false;
    }
    const hash = createHash("sha256").update(rawToken).digest("hex");
    return constantTimeEquals(hash, String(row["token_hash"]));
  }

  async consume(email: string, rawToken: string): Promise<boolean> {
    const normalized = email.toLowerCase();
    const row = await this.db.table(this.tableName).where("email", normalized).first();
    if (!row) return false;
    const nowSec = Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
    if (Number(row["expires_at"]) < nowSec) {
      await this.db.table(this.tableName).where("email", normalized).delete();
      return false;
    }
    const hash = createHash("sha256").update(rawToken).digest("hex");
    if (!constantTimeEquals(hash, String(row["token_hash"]))) return false;
    // Two requests with the same link can both get here, but only one deletes the row.
    const deleted = await this.db
      .table(this.tableName)
      .where("email", normalized)
      .where("token_hash", hash)
      .delete();
    return deleted > 0;
  }

  async delete(email: string): Promise<void> {
    await this.db.table(this.tableName).where("email", email.toLowerCase()).delete();
  }
}
