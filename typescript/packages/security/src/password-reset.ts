import { createHash, randomBytes } from "node:crypto";
import { Current } from "@tarvajs/core";
import { constantTimeEquals } from "./crypto.js";

export interface PasswordTokenStore {
  create(email: string, ttlSeconds?: number): Promise<string>;
  exists?(email: string, rawToken: string): Promise<boolean>;
  consume(email: string, rawToken: string): Promise<boolean>;
  delete?(email: string): Promise<void>;
}

function nowSeconds(): number {
  return Math.floor((Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000);
}

/** In-memory single-use SHA-256 hashed password reset token store (for tests and ephemeral apps). */
export class MemoryPasswordTokenStore implements PasswordTokenStore {
  private readonly tokens = new Map<string, { readonly hash: string; readonly expiresAt: number }>();

  async create(email: string, ttlSeconds = 3600): Promise<string> {
    const rawToken = randomBytes(32).toString("base64url");
    const hash = createHash("sha256").update(rawToken).digest("hex");
    this.tokens.set(email.trim().toLowerCase(), {
      hash,
      expiresAt: nowSeconds() + ttlSeconds,
    });
    return rawToken;
  }

  async exists(email: string, rawToken: string): Promise<boolean> {
    const normalized = email.trim().toLowerCase();
    const entry = this.tokens.get(normalized);
    if (!entry) return false;
    if (nowSeconds() > entry.expiresAt) {
      this.tokens.delete(normalized);
      return false;
    }
    const hash = createHash("sha256").update(rawToken).digest("hex");
    return constantTimeEquals(hash, entry.hash);
  }

  async consume(email: string, rawToken: string): Promise<boolean> {
    const normalized = email.trim().toLowerCase();
    const entry = this.tokens.get(normalized);
    if (!entry) return false;
    if (nowSeconds() > entry.expiresAt) {
      this.tokens.delete(normalized);
      return false;
    }
    const hash = createHash("sha256").update(rawToken).digest("hex");
    if (!constantTimeEquals(hash, entry.hash)) return false;
    this.tokens.delete(normalized);
    return true;
  }

  async delete(email: string): Promise<void> {
    this.tokens.delete(email.trim().toLowerCase());
  }
}

export type PasswordResetStatus =
  | "passwords.sent"
  | "passwords.reset"
  | "passwords.user"
  | "passwords.token";

export interface PasswordBrokerOptions<U = unknown> {
  readonly store: PasswordTokenStore;
  /** Default token lifetime in seconds (default: `3600` = 60 minutes). */
  readonly ttlSeconds?: number;
  /** Resolves a user record by email address. */
  readonly findUserByEmail?: (email: string) => Promise<U | undefined> | U | undefined;
  /** Dispatches the reset notification/email containing the raw token. */
  readonly sendResetLink?: (user: U, token: string, email: string) => Promise<void> | void;
  /** Default callback that updates the user's password after a valid token is consumed. */
  readonly resetPassword?: (user: U, newPassword: string) => Promise<void> | void;
}

export interface PasswordResetInput {
  readonly email: string;
  readonly token: string;
  readonly password: string;
}

/**
 * Laravel-style password reset broker managing token creation, expiry, and single-use reset flows
 * backed by `MemoryPasswordTokenStore` or `DatabasePasswordTokenStore`.
 */
export class PasswordBroker<U = unknown> {
  static readonly RESET_LINK_SENT: PasswordResetStatus = "passwords.sent";
  static readonly PASSWORD_RESET: PasswordResetStatus = "passwords.reset";
  static readonly INVALID_USER: PasswordResetStatus = "passwords.user";
  static readonly INVALID_TOKEN: PasswordResetStatus = "passwords.token";

  private readonly ttlSeconds: number;

  constructor(private readonly options: PasswordBrokerOptions<U>) {
    this.ttlSeconds = options.ttlSeconds ?? 3600;
  }

  createToken(email: string, ttlSeconds = this.ttlSeconds): Promise<string> {
    return this.options.store.create(email.trim().toLowerCase(), ttlSeconds);
  }

  async tokenExists(email: string, token: string): Promise<boolean> {
    if (!this.options.store.exists) {
      throw new Error("Configured PasswordTokenStore does not implement exists().");
    }
    return this.options.store.exists(email.trim().toLowerCase(), token);
  }

  async deleteToken(email: string): Promise<void> {
    await this.options.store.delete?.(email.trim().toLowerCase());
  }

  async sendResetLink(
    email: string,
  ): Promise<{ readonly status: PasswordResetStatus; readonly token?: string }> {
    const normalized = email.trim().toLowerCase();
    let user: U | undefined;
    if (this.options.findUserByEmail) {
      user = await this.options.findUserByEmail(normalized);
      if (user === undefined) {
        return { status: PasswordBroker.INVALID_USER };
      }
    }
    const token = await this.createToken(normalized);
    if (this.options.sendResetLink) {
      await this.options.sendResetLink(user as U, token, normalized);
    }
    return { status: PasswordBroker.RESET_LINK_SENT, token };
  }

  async reset(
    input: PasswordResetInput,
    onReset?: (user: U, newPassword: string) => Promise<void> | void,
  ): Promise<PasswordResetStatus> {
    const normalized = input.email.trim().toLowerCase();
    let user: U | undefined;
    if (this.options.findUserByEmail) {
      user = await this.options.findUserByEmail(normalized);
      if (user === undefined) {
        return PasswordBroker.INVALID_USER;
      }
    }
    const valid = await this.options.store.consume(normalized, input.token);
    if (!valid) {
      return PasswordBroker.INVALID_TOKEN;
    }
    const updater = onReset ?? this.options.resetPassword;
    if (updater) {
      await updater(user as U, input.password);
    }
    return PasswordBroker.PASSWORD_RESET;
  }
}
