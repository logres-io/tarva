import { createHash, randomBytes } from "node:crypto";
import { Current, HttpException, type Middleware } from "@seroni/core";
import { Schema, type Database } from "@seroni/database";
import { constantTimeEquals } from "./crypto.js";
import type { SigningKeyRing } from "./pq.js";
import { Auth, type ApplicationIdentityService, type Principal } from "./principal.js";

export interface PassportClaims {
  readonly iss: string;
  readonly sub: string;
  readonly jti: string;
  readonly kind: Principal["kind"];
  readonly scopes: readonly string[];
  readonly iat: number;
  readonly exp: number;
  readonly client_id?: string;
  readonly tenant_id?: string;
  readonly email?: string;
  readonly name?: string;
  readonly roles?: readonly string[];
}

export interface AuthCodeRecord {
  readonly code: string;
  readonly clientId: string;
  readonly redirectUri: string;
  readonly principal: Principal;
  readonly scopes: readonly string[];
  readonly codeChallenge: string;
  readonly expiresAt: number;
  readonly used: boolean;
}

export interface RefreshTokenRecord {
  readonly tokenHash: string;
  readonly familyId: string;
  readonly principal: Principal;
  readonly scopes: readonly string[];
  readonly expiresAt: number;
  readonly rotated: boolean;
  readonly revoked: boolean;
}

export interface PersonalAccessTokenRecord {
  readonly id: string;
  readonly tokenHash: string;
  readonly name: string;
  readonly principal: Principal;
  readonly scopes: readonly string[];
  readonly expiresAt: number | null;
  readonly revoked: boolean;
}

export interface PassportStore {
  isJtiRevoked(jti: string): Promise<boolean>;
  revokeJti(jti: string, expiresAt: number): Promise<void>;

  saveAuthCode(record: AuthCodeRecord): Promise<void>;
  consumeAuthCode(code: string): Promise<AuthCodeRecord | undefined>;

  saveRefreshToken(record: RefreshTokenRecord): Promise<void>;
  findRefreshToken(tokenHash: string): Promise<RefreshTokenRecord | undefined>;
  markRefreshTokenRotated(tokenHash: string): Promise<void>;
  revokeRefreshFamily(familyId: string): Promise<void>;

  savePersonalAccessToken(record: PersonalAccessTokenRecord): Promise<void>;
  findPersonalAccessToken(tokenHash: string): Promise<PersonalAccessTokenRecord | undefined>;
  revokePersonalAccessToken(id: string): Promise<void>;
}

export class MemoryPassportStore implements PassportStore {
  private readonly revokedJtis = new Map<string, number>();
  private readonly authCodes = new Map<string, AuthCodeRecord>();
  private readonly refreshTokens = new Map<string, RefreshTokenRecord>();
  private readonly pats = new Map<string, PersonalAccessTokenRecord>();

  async isJtiRevoked(jti: string): Promise<boolean> {
    return this.revokedJtis.has(jti);
  }
  async revokeJti(jti: string, expiresAt: number): Promise<void> {
    this.revokedJtis.set(jti, expiresAt);
  }

  async saveAuthCode(record: AuthCodeRecord): Promise<void> {
    this.authCodes.set(record.code, record);
  }
  async consumeAuthCode(code: string): Promise<AuthCodeRecord | undefined> {
    const rec = this.authCodes.get(code);
    if (!rec || rec.used) return undefined;
    this.authCodes.set(code, { ...rec, used: true });
    return rec;
  }

  async saveRefreshToken(record: RefreshTokenRecord): Promise<void> {
    this.refreshTokens.set(record.tokenHash, record);
  }
  async findRefreshToken(tokenHash: string): Promise<RefreshTokenRecord | undefined> {
    return this.refreshTokens.get(tokenHash);
  }
  async markRefreshTokenRotated(tokenHash: string): Promise<void> {
    const rec = this.refreshTokens.get(tokenHash);
    if (rec) this.refreshTokens.set(tokenHash, { ...rec, rotated: true });
  }
  async revokeRefreshFamily(familyId: string): Promise<void> {
    for (const [k, v] of this.refreshTokens.entries()) {
      if (v.familyId === familyId) {
        this.refreshTokens.set(k, { ...v, revoked: true });
      }
    }
  }

  async savePersonalAccessToken(record: PersonalAccessTokenRecord): Promise<void> {
    this.pats.set(record.tokenHash, record);
  }
  async findPersonalAccessToken(tokenHash: string): Promise<PersonalAccessTokenRecord | undefined> {
    return this.pats.get(tokenHash);
  }
  async revokePersonalAccessToken(id: string): Promise<void> {
    for (const [k, v] of this.pats.entries()) {
      if (v.id === id) this.pats.set(k, { ...v, revoked: true });
    }
  }
}

export class DatabasePassportStore implements PassportStore {
  constructor(private readonly db: Database) {}

  async ensureTables(): Promise<void> {
    const schema = new Schema(this.db);
    if (!(await schema.hasTable("passport_revoked_jtis"))) {
      await schema.create("passport_revoked_jtis", (t) => {
        t.string("jti", 128).primary();
        t.bigInteger("expires_at");
      });
    }
    if (!(await schema.hasTable("passport_auth_codes"))) {
      await schema.create("passport_auth_codes", (t) => {
        t.string("code", 128).primary();
        t.text("payload");
        t.boolean("used").default(false);
      });
    }
    if (!(await schema.hasTable("passport_refresh_tokens"))) {
      await schema.create("passport_refresh_tokens", (t) => {
        t.string("token_hash", 64).primary();
        t.string("family_id", 64).index();
        t.text("payload");
        t.boolean("rotated").default(false);
        t.boolean("revoked").default(false);
      });
    }
    if (!(await schema.hasTable("passport_personal_access_tokens"))) {
      await schema.create("passport_personal_access_tokens", (t) => {
        t.string("id", 64).primary();
        t.string("token_hash", 64).unique();
        t.text("payload");
        t.boolean("revoked").default(false);
      });
    }
  }

  async isJtiRevoked(jti: string): Promise<boolean> {
    return this.db.table("passport_revoked_jtis").where("jti", jti).exists();
  }
  async revokeJti(jti: string, expiresAt: number): Promise<void> {
    await this.db.table("passport_revoked_jtis").upsert({ jti, expires_at: expiresAt }, ["jti"]);
  }

  async saveAuthCode(record: AuthCodeRecord): Promise<void> {
    await this.db.table("passport_auth_codes").insert({
      code: record.code,
      payload: JSON.stringify(record),
      used: false,
    });
  }
  async consumeAuthCode(code: string): Promise<AuthCodeRecord | undefined> {
    const row = await this.db.table("passport_auth_codes").where("code", code).first();
    if (!row || Boolean(row["used"])) return undefined;
    const affected = await this.db
      .table("passport_auth_codes")
      .where("code", code)
      .where("used", false)
      .update({ used: true });
    if (affected === 0) return undefined;
    return JSON.parse(String(row["payload"])) as AuthCodeRecord;
  }

  async saveRefreshToken(record: RefreshTokenRecord): Promise<void> {
    await this.db.table("passport_refresh_tokens").insert({
      token_hash: record.tokenHash,
      family_id: record.familyId,
      payload: JSON.stringify(record),
      rotated: record.rotated,
      revoked: record.revoked,
    });
  }
  async findRefreshToken(tokenHash: string): Promise<RefreshTokenRecord | undefined> {
    const row = await this.db
      .table("passport_refresh_tokens")
      .where("token_hash", tokenHash)
      .first();
    if (!row) return undefined;
    const parsed = JSON.parse(String(row["payload"])) as RefreshTokenRecord;
    return {
      ...parsed,
      rotated: Boolean(row["rotated"]),
      revoked: Boolean(row["revoked"]),
    };
  }
  async markRefreshTokenRotated(tokenHash: string): Promise<void> {
    await this.db
      .table("passport_refresh_tokens")
      .where("token_hash", tokenHash)
      .update({ rotated: true });
  }
  async revokeRefreshFamily(familyId: string): Promise<void> {
    await this.db
      .table("passport_refresh_tokens")
      .where("family_id", familyId)
      .update({ revoked: true });
  }

  async savePersonalAccessToken(record: PersonalAccessTokenRecord): Promise<void> {
    await this.db.table("passport_personal_access_tokens").insert({
      id: record.id,
      token_hash: record.tokenHash,
      payload: JSON.stringify(record),
      revoked: record.revoked,
    });
  }
  async findPersonalAccessToken(tokenHash: string): Promise<PersonalAccessTokenRecord | undefined> {
    const row = await this.db
      .table("passport_personal_access_tokens")
      .where("token_hash", tokenHash)
      .first();
    if (!row) return undefined;
    const parsed = JSON.parse(String(row["payload"])) as PersonalAccessTokenRecord;
    return { ...parsed, revoked: Boolean(row["revoked"]) };
  }
  async revokePersonalAccessToken(id: string): Promise<void> {
    await this.db
      .table("passport_personal_access_tokens")
      .where("id", id)
      .update({ revoked: true });
  }
}

export interface PassportOptions {
  readonly issuer: string;
  readonly keys: SigningKeyRing;
  readonly store: PassportStore;
  readonly accessTokenTtlSeconds?: number;
  readonly refreshTokenTtlSeconds?: number;
  readonly appIdentities?: ApplicationIdentityService;
}

/**
 * Seroni Passport — OAuth 2.0 + Post-Quantum JWT/JWS server (`Ed25519`, `ML-DSA-44/65/87`,
 * `Ed25519+ML-DSA-65` hybrid), PKCE S256, rotating refresh tokens with reuse-detection
 * family revocation, JTI revocation, Personal Access Tokens (`seroni_pat_...`), and JWKS.
 */
export class PassportServer {
  private readonly accessTtl: number;
  private readonly refreshTtl: number;

  constructor(private readonly opts: PassportOptions) {
    this.accessTtl = opts.accessTokenTtlSeconds ?? 900;
    this.refreshTtl = opts.refreshTokenTtlSeconds ?? 2_592_000;
  }

  private nowSec(): number {
    return Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
  }

  jwks(): { readonly keys: readonly unknown[] } {
    return this.opts.keys.toJwks();
  }

  issueAccessToken(
    principal: Principal,
    scopes: readonly string[] = principal.scopes,
    ttlSeconds = this.accessTtl,
  ): { readonly accessToken: string; readonly jti: string; readonly expiresIn: number } {
    const key = this.opts.keys.active;
    const iat = this.nowSec();
    const exp = iat + ttlSeconds;
    const jti = `jti_${randomBytes(16).toString("hex")}`;
    const header = { typ: "JWT", alg: key.algorithm, kid: key.kid };
    const claims: PassportClaims = {
      iss: this.opts.issuer,
      sub: principal.id,
      jti,
      kind: principal.kind,
      scopes: [...scopes],
      iat,
      exp,
      ...(principal.kind === "application"
        ? { client_id: principal.clientId, tenant_id: principal.tenantId, name: principal.name }
        : principal.kind === "workforce"
          ? { email: principal.email, tenant_id: principal.tenantId, roles: principal.roles }
          : { email: principal.email, name: principal.name }),
    };

    const h64 = Buffer.from(JSON.stringify(header), "utf8").toString("base64url");
    const p64 = Buffer.from(JSON.stringify(claims), "utf8").toString("base64url");
    const signingInput = new TextEncoder().encode(`${h64}.${p64}`);
    const sig = Buffer.from(key.sign(signingInput)).toString("base64url");
    return { accessToken: `${h64}.${p64}.${sig}`, jti, expiresIn: ttlSeconds };
  }

  async verifyAccessToken(token: string): Promise<{ principal: Principal; claims: PassportClaims } | undefined> {
    if (token.startsWith("seroni_pat_")) {
      return this.verifyPersonalAccessToken(token);
    }
    const parts = token.split(".");
    if (parts.length !== 3) return undefined;
    const [h64, p64, s64] = parts as [string, string, string];
    let header: { alg?: string; kid?: string };
    let claims: PassportClaims;
    try {
      header = JSON.parse(Buffer.from(h64, "base64url").toString("utf8")) as {
        alg?: string;
        kid?: string;
      };
      claims = JSON.parse(Buffer.from(p64, "base64url").toString("utf8")) as PassportClaims;
    } catch {
      return undefined;
    }
    if (!header.kid || !header.alg || claims.iss !== this.opts.issuer) return undefined;
    const key = this.opts.keys.find(header.kid);
    if (!key || key.algorithm !== header.alg) return undefined;

    const valid = key.verify(
      new TextEncoder().encode(`${h64}.${p64}`),
      new Uint8Array(Buffer.from(s64, "base64url")),
    );
    if (!valid) return undefined;
    if (this.nowSec() > claims.exp) return undefined;
    if (await this.opts.store.isJtiRevoked(claims.jti)) return undefined;

    return { principal: claimsToPrincipal(claims), claims };
  }

  async revokeToken(jti: string, exp: number): Promise<void> {
    await this.opts.store.revokeJti(jti, exp);
  }

  /** OAuth 2.0 `client_credentials` grant for first-class M2M Application Identities. */
  async grantClientCredentials(
    clientId: string,
    clientSecret: string,
    requestedScopes?: readonly string[],
  ): Promise<{ readonly accessToken: string; readonly tokenType: "Bearer"; readonly expiresIn: number; readonly scopes: readonly string[] }> {
    if (!this.opts.appIdentities) {
      throw new HttpException(500, "ApplicationIdentityService is not configured on PassportServer.");
    }
    const appPrincipal = await this.opts.appIdentities.authenticate(clientId, clientSecret);
    if (!appPrincipal) {
      throw HttpException.unauthorized("Invalid client credentials.");
    }
    const scopes =
      requestedScopes && requestedScopes.length > 0
        ? requestedScopes.filter((s) => appPrincipal.scopes.includes(s))
        : appPrincipal.scopes;
    if (requestedScopes && scopes.length !== requestedScopes.length) {
      throw HttpException.forbidden("Requested scope exceeds client authorization.");
    }
    const issued = this.issueAccessToken(appPrincipal, scopes);
    return {
      accessToken: issued.accessToken,
      tokenType: "Bearer",
      expiresIn: issued.expiresIn,
      scopes,
    };
  }

  /** Issues an authorization code bound to a PKCE S256 `codeChallenge`. */
  async createAuthorizationCode(opts: {
    clientId: string;
    redirectUri: string;
    principal: Principal;
    scopes: readonly string[];
    codeChallenge: string;
    ttlSeconds?: number;
  }): Promise<string> {
    const code = `code_${randomBytes(24).toString("base64url")}`;
    await this.opts.store.saveAuthCode({
      code,
      clientId: opts.clientId,
      redirectUri: opts.redirectUri,
      principal: opts.principal,
      scopes: [...opts.scopes],
      codeChallenge: opts.codeChallenge,
      expiresAt: this.nowSec() + (opts.ttlSeconds ?? 300),
      used: false,
    });
    return code;
  }

  /** Exchanges an authorization code + PKCE `codeVerifier` for access + rotating refresh tokens. */
  async exchangeAuthorizationCode(opts: {
    code: string;
    clientId: string;
    redirectUri: string;
    codeVerifier: string;
  }): Promise<{
    readonly accessToken: string;
    readonly refreshToken: string;
    readonly expiresIn: number;
  }> {
    const rec = await this.opts.store.consumeAuthCode(opts.code);
    if (!rec || rec.expiresAt < this.nowSec()) {
      throw HttpException.unauthorized("Invalid or expired authorization code.");
    }
    if (rec.clientId !== opts.clientId || rec.redirectUri !== opts.redirectUri) {
      throw HttpException.unauthorized("Client or redirect_uri mismatch.");
    }
    const computedChallenge = createHash("sha256").update(opts.codeVerifier).digest("base64url");
    if (!constantTimeEquals(computedChallenge, rec.codeChallenge)) {
      throw HttpException.unauthorized("PKCE code_verifier mismatch.");
    }
    const access = this.issueAccessToken(rec.principal, rec.scopes);
    const refresh = await this.issueRefreshToken(rec.principal, rec.scopes);
    return {
      accessToken: access.accessToken,
      refreshToken: refresh,
      expiresIn: access.expiresIn,
    };
  }

  private async issueRefreshToken(
    principal: Principal,
    scopes: readonly string[],
    familyId = `fam_${randomBytes(12).toString("hex")}`,
  ): Promise<string> {
    const raw = `seroni_rt_${randomBytes(32).toString("base64url")}`;
    const tokenHash = createHash("sha256").update(raw).digest("hex");
    await this.opts.store.saveRefreshToken({
      tokenHash,
      familyId,
      principal,
      scopes: [...scopes],
      expiresAt: this.nowSec() + this.refreshTtl,
      rotated: false,
      revoked: false,
    });
    return raw;
  }

  /**
   * Rotates a refresh token. If an already-rotated token is presented again (reuse attack!),
   * immediately revokes the ENTIRE token family and rejects with 401.
   */
  async rotateRefreshToken(rawToken: string): Promise<{
    readonly accessToken: string;
    readonly refreshToken: string;
    readonly expiresIn: number;
  }> {
    const hash = createHash("sha256").update(rawToken).digest("hex");
    const rec = await this.opts.store.findRefreshToken(hash);
    if (!rec) throw HttpException.unauthorized("Invalid refresh token.");
    if (rec.rotated) {
      await this.opts.store.revokeRefreshFamily(rec.familyId);
      throw HttpException.unauthorized("Refresh token reuse detected; token family revoked.");
    }
    if (rec.revoked || rec.expiresAt < this.nowSec()) {
      throw HttpException.unauthorized("Refresh token revoked or expired.");
    }
    await this.opts.store.markRefreshTokenRotated(hash);
    const nextRefresh = await this.issueRefreshToken(rec.principal, rec.scopes, rec.familyId);
    const access = this.issueAccessToken(rec.principal, rec.scopes);
    return {
      accessToken: access.accessToken,
      refreshToken: nextRefresh,
      expiresIn: access.expiresIn,
    };
  }

  /** Creates a Personal Access Token (`seroni_pat_...`) hashed at rest with SHA-256. */
  async createPersonalAccessToken(
    principal: Principal,
    name: string,
    scopes: readonly string[] = principal.scopes,
    ttlSeconds?: number,
  ): Promise<{ readonly id: string; readonly plainTextToken: string }> {
    const id = `pat_${randomBytes(10).toString("hex")}`;
    const plainTextToken = `seroni_pat_${randomBytes(28).toString("base64url")}`;
    const tokenHash = createHash("sha256").update(plainTextToken).digest("hex");
    await this.opts.store.savePersonalAccessToken({
      id,
      tokenHash,
      name,
      principal,
      scopes: [...scopes],
      expiresAt: ttlSeconds ? this.nowSec() + ttlSeconds : null,
      revoked: false,
    });
    return { id, plainTextToken };
  }

  async revokePersonalAccessToken(id: string): Promise<void> {
    await this.opts.store.revokePersonalAccessToken(id);
  }

  private async verifyPersonalAccessToken(
    plainTextToken: string,
  ): Promise<{ principal: Principal; claims: PassportClaims } | undefined> {
    const hash = createHash("sha256").update(plainTextToken).digest("hex");
    const rec = await this.opts.store.findPersonalAccessToken(hash);
    if (!rec || rec.revoked) return undefined;
    if (rec.expiresAt !== null && this.nowSec() > rec.expiresAt) return undefined;
    const principal: Principal = { ...rec.principal, scopes: [...rec.scopes] };
    return {
      principal,
      claims: {
        iss: this.opts.issuer,
        sub: principal.id,
        jti: rec.id,
        kind: principal.kind,
        scopes: rec.scopes,
        iat: this.nowSec(),
        exp: rec.expiresAt ?? this.nowSec() + 3600,
      },
    };
  }
}

function claimsToPrincipal(c: PassportClaims): Principal {
  if (c.kind === "application") {
    return {
      kind: "application",
      id: c.sub,
      clientId: c.client_id ?? c.sub,
      name: c.name ?? c.sub,
      tenantId: c.tenant_id,
      scopes: c.scopes,
    };
  }
  if (c.kind === "workforce") {
    return {
      kind: "workforce",
      id: c.sub,
      email: c.email ?? "",
      tenantId: c.tenant_id ?? "",
      issuer: c.iss,
      roles: c.roles ?? [],
      scopes: c.scopes,
    };
  }
  return {
    kind: "customer",
    id: c.sub,
    email: c.email ?? "",
    name: c.name,
    scopes: c.scopes,
  };
}

export function passportGuard(passport: PassportServer): Middleware {
  return async (req, next) => {
    const auth = req.header("authorization");
    if (!auth || !auth.toLowerCase().startsWith("bearer ")) {
      throw HttpException.unauthorized("Bearer token required.");
    }
    const token = auth.slice(7).trim();
    const verified = await passport.verifyAccessToken(token);
    if (!verified) {
      throw HttpException.unauthorized("Invalid or revoked bearer token.");
    }
    Auth.set(verified.principal);
    return next(req);
  };
}

export function requireScopes(...required: string[]): Middleware {
  return async (req, next) => {
    const p = Auth.require();
    const hasAll = required.every((s) => p.scopes.includes(s) || p.scopes.includes("*"));
    if (!hasAll) {
      throw HttpException.forbidden(`Missing required scope(s): ${required.join(", ")}.`);
    }
    return next(req);
  };
}
