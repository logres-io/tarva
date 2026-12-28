import { createHash, randomBytes } from "node:crypto";
import {
  Current,
  Http,
  HttpException,
  ServiceKey,
  TarvaResponse,
  type Application,
  type Config,
  type TarvaRequest,
} from "@tarvajs/core";
import { constantTimeEquals } from "./crypto.js";
import { Session } from "./session.js";

const OAUTH_STATES_KEY = "_oauth_states";
const MAX_PENDING_STATES = 10;
const STATE_TTL_SECONDS = 900;

export class OAuthException extends HttpException {
  readonly code?: string;

  constructor(message: string, code?: string, status = 400) {
    super(status, message);
    this.name = "OAuthException";
    this.code = code;
  }

  static withCode(code: string, message: string, status = 400): OAuthException {
    return new OAuthException(message, code, status);
  }
}

export interface OAuthConfig {
  readonly clientId: string;
  readonly clientSecret: string;
  readonly redirectUri: string;
  readonly scopes?: readonly string[];
  /** Enable PKCE S256 (default `true`). */
  readonly pkce?: boolean;
}

export interface OAuthUser {
  readonly id: string;
  readonly nickname?: string;
  readonly name?: string;
  /**
   * Only an address that the provider says is verified: anyone could claim another one, so an app that
   * finds its users by address must never be given it. `raw` has everything the provider said.
   */
  readonly email?: string;
  readonly avatar?: string;
  readonly token: string;
  readonly refreshToken?: string;
  readonly expiresIn?: number;
  readonly raw: Readonly<Record<string, unknown>>;
}

export interface OAuthAuthorization {
  readonly url: string;
  readonly state: string;
  readonly codeVerifier?: string;
}

export interface OAuthProvider {
  readonly name: string;
  readonly redirectUri: string;
  buildAuthorization(
    extraScopes?: readonly string[],
    extraParams?: Readonly<Record<string, string>>,
  ): OAuthAuthorization;
  exchangeCode(code: string, codeVerifier?: string): Promise<OAuthUser>;
  userFromToken(accessToken: string): Promise<OAuthUser>;
}

function s256Challenge(verifier: string): string {
  return createHash("sha256").update(verifier, "ascii").digest("base64url");
}

function asString(v: unknown): string | undefined {
  if (v === undefined || v === null) return undefined;
  return String(v);
}

/** The profile's `email`, unless the provider does not say `email_verified`. */
function verifiedEmail(profile: Record<string, unknown>): string | undefined {
  return asString(profile["email_verified"])?.toLowerCase() === "true"
    ? asString(profile["email"])
    : undefined;
}

/** The public address if GitHub lists it as verified, or else the primary one if that is. */
function listedEmail(profile: Record<string, unknown>): string | undefined {
  const emails = profile["emails"];
  if (!Array.isArray(emails)) return undefined;
  const verified = (
    emails as Array<{ email?: unknown; primary?: unknown; verified?: unknown } | null>
  ).filter((e) => e?.verified === true && typeof e.email === "string");
  const shown = asString(profile["email"])?.toLowerCase();
  const best =
    verified.find((e) => (e!.email as string).toLowerCase() === shown) ??
    verified.find((e) => e!.primary === true);
  return best?.email as string | undefined;
}

function asNumber(v: unknown): number | undefined {
  if (typeof v === "number" && Number.isFinite(v)) return v;
  if (typeof v === "string" && v.trim() !== "") {
    const n = Number(v);
    if (Number.isFinite(n)) return n;
  }
  return undefined;
}

/**
 * Shared OAuth 2.0 authorization, PKCE S256, and token-exchange implementation used by
 * built-in (`GitHubProvider`, `GoogleProvider`) and custom (`GenericOAuthProvider`) providers.
 */
export abstract class AbstractOAuthProvider implements OAuthProvider {
  abstract readonly name: string;

  constructor(readonly config: OAuthConfig) {}

  get redirectUri(): string {
    return this.config.redirectUri;
  }

  protected abstract authorizationEndpoint(): string;
  protected abstract tokenEndpoint(): string;
  protected abstract defaultScopes(): readonly string[];
  protected abstract fetchUserProfile(accessToken: string): Promise<Record<string, unknown>>;
  protected abstract mapUser(
    profile: Record<string, unknown>,
    token: string,
    refreshToken?: string,
    expiresIn?: number,
  ): OAuthUser;

  protected scopeSeparator(): string {
    return " ";
  }

  buildAuthorization(
    extraScopes: readonly string[] = [],
    extraParams: Readonly<Record<string, string>> = {},
  ): OAuthAuthorization {
    const state = randomBytes(32).toString("base64url");
    const pkceEnabled = this.config.pkce !== false;
    const codeVerifier = pkceEnabled ? randomBytes(48).toString("base64url") : undefined;

    const mergedScopes = new Set<string>(
      this.config.scopes && this.config.scopes.length > 0
        ? this.config.scopes
        : this.defaultScopes(),
    );
    for (const s of extraScopes) mergedScopes.add(s);

    const url = new URL(this.authorizationEndpoint());
    url.searchParams.set("client_id", this.config.clientId);
    url.searchParams.set("redirect_uri", this.config.redirectUri);
    url.searchParams.set("response_type", "code");
    url.searchParams.set("state", state);
    if (mergedScopes.size > 0) {
      url.searchParams.set("scope", [...mergedScopes].join(this.scopeSeparator()));
    }
    if (codeVerifier) {
      url.searchParams.set("code_challenge", s256Challenge(codeVerifier));
      url.searchParams.set("code_challenge_method", "S256");
    }
    for (const [k, v] of Object.entries(extraParams)) {
      url.searchParams.set(k, v);
    }

    return {
      url: url.toString(),
      state,
      codeVerifier,
    };
  }

  async exchangeCode(code: string, codeVerifier?: string): Promise<OAuthUser> {
    const form: Record<string, string> = {
      grant_type: "authorization_code",
      client_id: this.config.clientId,
      client_secret: this.config.clientSecret,
      redirect_uri: this.config.redirectUri,
      code,
    };
    if (codeVerifier) {
      form["code_verifier"] = codeVerifier;
    }

    const res = await Http.acceptJson().form(form).post(this.tokenEndpoint());
    if (!res.successful()) {
      throw new OAuthException(
        `OAuth token exchange failed for provider '${this.name}' with HTTP ${res.status}`,
      );
    }

    let body: Record<string, unknown>;
    try {
      const parsed = res.json<unknown>();
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error("Expected JSON object");
      }
      body = parsed as Record<string, unknown>;
    } catch {
      throw new OAuthException(
        `OAuth token endpoint returned malformed JSON for '${this.name}'`,
      );
    }

    if (body["error"]) {
      throw OAuthException.withCode(
        "provider_error",
        `OAuth token error from '${this.name}': ${String(body["error"])}`,
      );
    }

    const token = asString(body["access_token"]);
    if (!token) {
      throw new OAuthException(`OAuth token response missing access_token for '${this.name}'`);
    }
    const refreshToken = asString(body["refresh_token"]);
    const expiresIn = asNumber(body["expires_in"]);
    const profile = await this.fetchUserProfile(token);
    return this.mapUser(profile, token, refreshToken, expiresIn);
  }

  async userFromToken(accessToken: string): Promise<OAuthUser> {
    const profile = await this.fetchUserProfile(accessToken);
    return this.mapUser(profile, accessToken);
  }
}

export class GitHubProvider extends AbstractOAuthProvider {
  readonly name = "github";

  protected authorizationEndpoint(): string {
    return "https://github.com/login/oauth/authorize";
  }

  protected tokenEndpoint(): string {
    return "https://github.com/login/oauth/access_token";
  }

  protected defaultScopes(): readonly string[] {
    return ["read:user", "user:email"];
  }

  protected async fetchUserProfile(accessToken: string): Promise<Record<string, unknown>> {
    const res = await Http.withToken(accessToken)
      .withHeader("Accept", "application/vnd.github+json")
      .get("https://api.github.com/user");
    if (!res.successful()) {
      throw new OAuthException(
        `GitHub user profile request failed with HTTP ${res.status}`,
      );
    }
    const profile = res.json<Record<string, unknown>>();
    try {
      const emails = await Http.withToken(accessToken)
        .withHeader("Accept", "application/vnd.github+json")
        .get("https://api.github.com/user/emails");
      if (emails.successful()) profile["emails"] = emails.json<unknown>();
    } catch {
      // Without the list no address is known to be verified, so there is none.
    }
    return profile;
  }

  protected mapUser(
    profile: Record<string, unknown>,
    token: string,
    refreshToken?: string,
    expiresIn?: number,
  ): OAuthUser {
    return {
      id: asString(profile["id"]) ?? "",
      nickname: asString(profile["login"]),
      name: asString(profile["name"]) ?? asString(profile["login"]),
      email: listedEmail(profile),
      avatar: asString(profile["avatar_url"]),
      token,
      refreshToken,
      expiresIn,
      raw: { ...profile },
    };
  }
}

export class GoogleProvider extends AbstractOAuthProvider {
  readonly name = "google";

  protected authorizationEndpoint(): string {
    return "https://accounts.google.com/o/oauth2/v2/auth";
  }

  protected tokenEndpoint(): string {
    return "https://oauth2.googleapis.com/token";
  }

  protected defaultScopes(): readonly string[] {
    return ["openid", "profile", "email"];
  }

  protected async fetchUserProfile(accessToken: string): Promise<Record<string, unknown>> {
    const res = await Http.withToken(accessToken)
      .acceptJson()
      .get("https://openidconnect.googleapis.com/v1/userinfo");
    if (!res.successful()) {
      throw new OAuthException(
        `Google userinfo request failed with HTTP ${res.status}`,
      );
    }
    return res.json<Record<string, unknown>>();
  }

  protected mapUser(
    profile: Record<string, unknown>,
    token: string,
    refreshToken?: string,
    expiresIn?: number,
  ): OAuthUser {
    return {
      id: asString(profile["sub"]) ?? asString(profile["id"]) ?? "",
      nickname: asString(profile["given_name"]),
      name: asString(profile["name"]),
      email: verifiedEmail(profile),
      avatar: asString(profile["picture"]),
      token,
      refreshToken,
      expiresIn,
      raw: { ...profile },
    };
  }
}

export interface GenericOAuthProviderOptions {
  readonly name: string;
  readonly config: OAuthConfig;
  readonly authorizationEndpoint: string;
  readonly tokenEndpoint: string;
  readonly userInfoEndpoint: string;
  readonly defaultScopes?: readonly string[];
  /** For a provider that says in another way whether an address is verified. */
  readonly mapUser?: (
    profile: Record<string, unknown>,
    token: string,
    refreshToken?: string,
    expiresIn?: number,
  ) => OAuthUser;
}

export class GenericOAuthProvider extends AbstractOAuthProvider {
  readonly name: string;
  private readonly authUrl: string;
  private readonly tokUrl: string;
  private readonly userUrl: string;
  private readonly scopesList: readonly string[];
  private readonly customMapper?: GenericOAuthProviderOptions["mapUser"];

  constructor(options: GenericOAuthProviderOptions) {
    super(options.config);
    this.name = options.name.toLowerCase();
    this.authUrl = options.authorizationEndpoint;
    this.tokUrl = options.tokenEndpoint;
    this.userUrl = options.userInfoEndpoint;
    this.scopesList = options.defaultScopes ?? [];
    this.customMapper = options.mapUser;
  }

  protected authorizationEndpoint(): string {
    return this.authUrl;
  }

  protected tokenEndpoint(): string {
    return this.tokUrl;
  }

  protected defaultScopes(): readonly string[] {
    return this.scopesList;
  }

  protected async fetchUserProfile(accessToken: string): Promise<Record<string, unknown>> {
    const res = await Http.withToken(accessToken).acceptJson().get(this.userUrl);
    if (!res.successful()) {
      throw new OAuthException(
        `OAuth userinfo request failed for '${this.name}' with HTTP ${res.status}`,
      );
    }
    return res.json<Record<string, unknown>>();
  }

  protected mapUser(
    profile: Record<string, unknown>,
    token: string,
    refreshToken?: string,
    expiresIn?: number,
  ): OAuthUser {
    if (this.customMapper) {
      return this.customMapper(profile, token, refreshToken, expiresIn);
    }
    return {
      id: asString(profile["sub"]) ?? asString(profile["id"]) ?? "",
      nickname: asString(profile["preferred_username"]) ?? asString(profile["nickname"]) ?? asString(profile["login"]),
      name: asString(profile["name"]),
      email: verifiedEmail(profile),
      avatar: asString(profile["picture"]) ?? asString(profile["avatar_url"]),
      token,
      refreshToken,
      expiresIn,
      raw: { ...profile },
    };
  }
}

interface PendingStateEntry {
  readonly provider: string;
  readonly createdAt: number;
  readonly verifier?: string;
}

function nowEpochSeconds(): number {
  return Math.floor((Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000);
}

function readPendingStates(session: Session): Record<string, PendingStateEntry> {
  const raw = session.get<unknown>(OAUTH_STATES_KEY);
  const out: Record<string, PendingStateEntry> = {};
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return out;
  for (const [stateKey, val] of Object.entries(raw as Record<string, unknown>)) {
    if (!val || typeof val !== "object" || Array.isArray(val)) continue;
    const rec = val as Record<string, unknown>;
    const provider = typeof rec["provider"] === "string" ? rec["provider"] : "";
    const createdAt = asNumber(rec["createdAt"]) ?? 0;
    const verifier = typeof rec["verifier"] === "string" ? rec["verifier"] : undefined;
    out[stateKey] = { provider, createdAt, verifier };
  }
  return out;
}

function pruneExpiredStates(states: Record<string, PendingStateEntry>, nowSec: number): void {
  for (const [k, entry] of Object.entries(states)) {
    if (entry.createdAt <= 0 || nowSec - entry.createdAt > STATE_TTL_SECONDS) {
      delete states[k];
    }
  }
}

function savePendingStates(session: Session, states: Record<string, PendingStateEntry>): void {
  const keys = Object.keys(states);
  if (keys.length === 0) {
    session.forget(OAUTH_STATES_KEY);
  } else {
    session.put(OAUTH_STATES_KEY, states);
  }
}

/**
 * Fluent per-request OAuth driver handle (matching Laravel Socialite's `Socialite::driver(...)`).
 * Manages CSRF `state` and PKCE S256 `code_verifier` storage in session unless `stateless()` is called.
 */
export class OAuthDriver {
  private readonly extraScopes: string[] = [];
  private readonly extraParams: Record<string, string> = {};
  private isStateless = false;

  constructor(
    private readonly provider: OAuthProvider,
    private readonly fakedUser?: OAuthUser,
  ) {}

  scopes(...scopes: string[]): this {
    this.extraScopes.push(...scopes);
    return this;
  }

  with(params: Readonly<Record<string, string>>): this {
    Object.assign(this.extraParams, params);
    return this;
  }

  stateless(): this {
    this.isStateless = true;
    return this;
  }

  /**
   * Generates the authorization redirect URL, stores CSRF `state` and PKCE S256 verifier
   * in the active session (unless `stateless()`), and returns a `302` redirect `TarvaResponse`.
   */
  redirect(): TarvaResponse {
    const auth = this.provider.buildAuthorization(this.extraScopes, this.extraParams);
    if (!this.isStateless) {
      const session = Session.maybeCurrent();
      if (session) {
        const now = nowEpochSeconds();
        const pending = readPendingStates(session);
        pruneExpiredStates(pending, now);
        pending[auth.state] = {
          provider: this.provider.name,
          createdAt: now,
          ...(auth.codeVerifier ? { verifier: auth.codeVerifier } : {}),
        };
        const keys = Object.keys(pending);
        while (keys.length > MAX_PENDING_STATES) {
          const oldest = keys.shift()!;
          delete pending[oldest];
        }
        savePendingStates(session, pending);
      }
    }
    return TarvaResponse.redirect(auth.url, 302);
  }

  /**
   * Handles the OAuth callback request, verifying CSRF `state` & PKCE verifier from session
   * (unless `stateless()`), exchanging the authorization code, and returning `OAuthUser`.
   */
  async user(request?: TarvaRequest): Promise<OAuthUser> {
    if (this.fakedUser) {
      return this.fakedUser;
    }

    const req = request ?? Current.request();
    const error = req.query("error");
    if (error) {
      const desc = req.query("error_description");
      throw OAuthException.withCode(
        "provider_error",
        `OAuth provider '${this.provider.name}' returned error: ${error}${desc ? ` (${desc})` : ""}`,
      );
    }

    let verifier: string | undefined;
    if (!this.isStateless) {
      const session = Session.maybeCurrent();
      if (!session) {
        throw new OAuthException(
          "OAuth state verification requires startSession middleware (or call stateless()).",
        );
      }
      const actualState = req.query("state")?.trim();
      if (!actualState) {
        throw OAuthException.withCode("state_mismatch", "Invalid OAuth state parameter.");
      }

      const now = nowEpochSeconds();
      const pending = readPendingStates(session);
      let matchedKey: string | undefined;
      for (const candidate of Object.keys(pending)) {
        if (constantTimeEquals(candidate, actualState)) {
          matchedKey = candidate;
        }
      }
      if (!matchedKey) {
        throw OAuthException.withCode("state_mismatch", "Invalid OAuth state parameter.");
      }
      const entry = pending[matchedKey]!;
      if (entry.provider && entry.provider !== this.provider.name) {
        throw OAuthException.withCode("state_mismatch", "Invalid OAuth state parameter.");
      }
      if (entry.createdAt <= 0 || now - entry.createdAt > STATE_TTL_SECONDS) {
        delete pending[matchedKey];
        savePendingStates(session, pending);
        throw OAuthException.withCode(
          "session_expired",
          "OAuth login session expired; please sign in again.",
        );
      }
      verifier = entry.verifier;
      delete pending[matchedKey];
      pruneExpiredStates(pending, now);
      savePendingStates(session, pending);
    }

    const code = req.query("code");
    if (!code) {
      throw new OAuthException("OAuth callback missing authorization code.");
    }
    return this.provider.exchangeCode(code, verifier);
  }

  async userFromToken(accessToken: string): Promise<OAuthUser> {
    if (this.fakedUser) {
      return this.fakedUser;
    }
    return this.provider.userFromToken(accessToken);
  }
}

/**
 * Manages registered social OAuth providers (`github`, `google`, custom `GenericOAuthProvider`),
 * auto-bootable from `GITHUB_*` / `GOOGLE_*` environment keys and testable offline via `OAuthFake`.
 */
export class OAuthManager {
  static readonly KEY = ServiceKey.create<OAuthManager>("oauth");

  private readonly providers = new Map<string, OAuthProvider>();
  private activeFake?: OAuthFake;

  static fromConfig(config: Config): OAuthManager {
    const manager = new OAuthManager();

    const ghId = config.string("GITHUB_CLIENT_ID", "");
    const ghSecret = config.string("GITHUB_CLIENT_SECRET", "");
    const ghRedirect = config.string("GITHUB_REDIRECT_URI", "");
    if (ghId && ghSecret && ghRedirect) {
      manager.register(
        new GitHubProvider({ clientId: ghId, clientSecret: ghSecret, redirectUri: ghRedirect }),
      );
    }

    const gId = config.string("GOOGLE_CLIENT_ID", "");
    const gSecret = config.string("GOOGLE_CLIENT_SECRET", "");
    const gRedirect = config.string("GOOGLE_REDIRECT_URI", "");
    if (gId && gSecret && gRedirect) {
      manager.register(
        new GoogleProvider({ clientId: gId, clientSecret: gSecret, redirectUri: gRedirect }),
      );
    }

    return manager;
  }

  register(provider: OAuthProvider): this {
    this.providers.set(provider.name.toLowerCase(), provider);
    return this;
  }

  driver(name: string): OAuthDriver {
    const key = name.toLowerCase();
    const faked = this.activeFake?.userFor(key);
    let provider = this.providers.get(key);
    if (!provider) {
      if (faked) {
        provider = new GenericOAuthProvider({
          name: key,
          config: {
            clientId: "fake-client-id",
            clientSecret: "fake-client-secret",
            redirectUri: "https://example.test/oauth/callback",
          },
          authorizationEndpoint: "https://example.test/oauth/authorize",
          tokenEndpoint: "https://example.test/oauth/token",
          userInfoEndpoint: "https://example.test/oauth/userinfo",
        });
      } else {
        throw new OAuthException(
          `OAuth provider '${name}' is not configured (available: [${[...this.providers.keys()].join(", ")}]).`,
        );
      }
    }
    return new OAuthDriver(provider, faked);
  }

  fake(fake?: OAuthFake): OAuthFake {
    const instance = fake ?? new OAuthFake(this);
    this.installFake(instance);
    return instance;
  }

  /** @internal */
  installFake(fake: OAuthFake | undefined): void {
    this.activeFake = fake;
  }
}

/**
 * Deterministic zero-network OAuth test double intercepting `OAuthManager.driver(name)` callbacks.
 */
export class OAuthFake {
  private readonly users = new Map<string, OAuthUser>();

  constructor(private readonly manager?: OAuthManager) {
    manager?.installFake(this);
  }

  static on(target: OAuthManager | Application): OAuthFake {
    if (target instanceof OAuthManager) {
      return new OAuthFake(target);
    }
    let mgr!: OAuthManager;
    target.call(() => {
      mgr = OAuthManager.KEY.get();
    });
    return new OAuthFake(mgr);
  }

  user(provider: string, user: OAuthUser): this {
    this.users.set(provider.toLowerCase(), user);
    return this;
  }

  userFor(provider: string): OAuthUser | undefined {
    return this.users.get(provider.toLowerCase());
  }

  restore(): void {
    this.manager?.installFake(undefined);
  }

  close(): void {
    this.restore();
  }
}
