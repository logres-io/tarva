import { createHash, createPublicKey, createVerify, randomBytes, type JsonWebKey } from "node:crypto";
import { Current, HttpException } from "@tarvajs/core";
import type { SigningKeyRing } from "./pq.js";
import type { WorkforcePrincipal } from "./principal.js";

export interface OidcConfig {
  readonly name: string;
  readonly issuer: string;
  readonly clientId: string;
  readonly redirectUri: string;
  readonly authorizationEndpoint: string;
  readonly tokenEndpoint: string;
  readonly jwksUri?: string;
  readonly scopes?: readonly string[];
  /** For Entra multi-tenant: explicit allowlist of permitted Azure AD `tid` tenant IDs. */
  readonly allowedTenantIds?: readonly string[];
  /** Optional local PQ/Ed25519 SigningKeyRing for testing or PQ-capable IdPs. */
  readonly keyRing?: SigningKeyRing;
  /** Optional static JWKS for offline / unit testing. */
  readonly staticJwks?: readonly (JsonWebKey & { kid?: string; alg?: string })[];
}

export interface OidcIdTokenClaims {
  readonly iss: string;
  readonly sub: string;
  readonly aud: string | readonly string[];
  readonly exp: number;
  readonly iat?: number;
  readonly nonce?: string;
  readonly email?: string;
  readonly preferred_username?: string;
  readonly tid?: string;
  readonly roles?: readonly string[];
}

export interface OidcAuthStart {
  readonly url: string;
  readonly state: string;
  readonly nonce: string;
  readonly codeVerifier: string;
}

/**
 * Enterprise OpenID Connect provider (deliberately separate from consumer social login!).
 * First-class presets for Microsoft Entra ID single-tenant and multi-tenant (enforcing
 * `allowedTenantIds` against the ID token `tid` claim), plus generic enterprise IdPs.
 */
export class OidcProvider {
  constructor(readonly config: OidcConfig) {}

  static entraSingleTenant(opts: {
    tenantId: string;
    clientId: string;
    redirectUri: string;
    staticJwks?: OidcConfig["staticJwks"];
    keyRing?: SigningKeyRing;
  }): OidcProvider {
    const base = `https://login.microsoftonline.com/${opts.tenantId}`;
    return new OidcProvider({
      name: "entra",
      issuer: `${base}/v2.0`,
      clientId: opts.clientId,
      redirectUri: opts.redirectUri,
      authorizationEndpoint: `${base}/oauth2/v2.0/authorize`,
      tokenEndpoint: `${base}/oauth2/v2.0/token`,
      jwksUri: `${base}/discovery/v2.0/keys`,
      allowedTenantIds: [opts.tenantId],
      staticJwks: opts.staticJwks,
      keyRing: opts.keyRing,
    });
  }

  static entraMultiTenant(opts: {
    clientId: string;
    redirectUri: string;
    allowedTenantIds: readonly string[];
    staticJwks?: OidcConfig["staticJwks"];
    keyRing?: SigningKeyRing;
  }): OidcProvider {
    if (opts.allowedTenantIds.length === 0) {
      throw new Error("Entra multi-tenant OIDC requires at least one entry in allowedTenantIds.");
    }
    const base = "https://login.microsoftonline.com/organizations";
    return new OidcProvider({
      name: "entra-multi",
      issuer: "https://login.microsoftonline.com/{tenantid}/v2.0",
      clientId: opts.clientId,
      redirectUri: opts.redirectUri,
      authorizationEndpoint: `${base}/oauth2/v2.0/authorize`,
      tokenEndpoint: `${base}/oauth2/v2.0/token`,
      jwksUri: `${base}/discovery/v2.0/keys`,
      allowedTenantIds: [...opts.allowedTenantIds],
      staticJwks: opts.staticJwks,
      keyRing: opts.keyRing,
    });
  }

  static generic(config: OidcConfig): OidcProvider {
    return new OidcProvider(config);
  }

  beginAuthorization(): OidcAuthStart {
    const state = randomBytes(24).toString("base64url");
    const nonce = randomBytes(24).toString("base64url");
    const codeVerifier = randomBytes(32).toString("base64url");
    const codeChallenge = createHash("sha256").update(codeVerifier).digest("base64url");
    const u = new URL(this.config.authorizationEndpoint);
    u.searchParams.set("response_type", "code");
    u.searchParams.set("client_id", this.config.clientId);
    u.searchParams.set("redirect_uri", this.config.redirectUri);
    u.searchParams.set("scope", (this.config.scopes ?? ["openid", "profile", "email"]).join(" "));
    u.searchParams.set("state", state);
    u.searchParams.set("nonce", nonce);
    u.searchParams.set("code_challenge", codeChallenge);
    u.searchParams.set("code_challenge_method", "S256");
    return { url: u.toString(), state, nonce, codeVerifier };
  }

  /**
   * Verifies a signed OIDC ID Token (RS256, ES256, EdDSA, ML-DSA-*, or Hybrid) and maps it
   * into a strongly-typed B2B `WorkforcePrincipal`.
   */
  verifyIdToken(idToken: string, expectedNonce?: string): WorkforcePrincipal {
    const parts = idToken.split(".");
    if (parts.length !== 3) throw HttpException.unauthorized("Malformed OIDC ID token.");
    const [h64, p64, s64] = parts as [string, string, string];
    let header: { alg?: string; kid?: string };
    let claims: OidcIdTokenClaims;
    try {
      header = JSON.parse(Buffer.from(h64, "base64url").toString("utf8")) as {
        alg?: string;
        kid?: string;
      };
      claims = JSON.parse(Buffer.from(p64, "base64url").toString("utf8")) as OidcIdTokenClaims;
    } catch {
      throw HttpException.unauthorized("Unparseable OIDC ID token.");
    }

    const sigOk = this.verifySignature(
      `${h64}.${p64}`,
      Buffer.from(s64, "base64url"),
      header.alg ?? "",
      header.kid,
    );
    if (!sigOk) {
      throw HttpException.unauthorized("Invalid OIDC ID token signature.");
    }

    // Check expiry
    const nowSec = Math.floor(
      (Current.hasApp() ? Current.app().clock.now().getTime() : Date.now()) / 1000,
    );
    if (typeof claims.exp !== "number" || nowSec > claims.exp) {
      throw HttpException.unauthorized("OIDC ID token has expired.");
    }

    // Check audience
    const audList = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
    if (!audList.includes(this.config.clientId)) {
      throw HttpException.unauthorized("OIDC ID token audience mismatch.");
    }

    // Check nonce if provided
    if (expectedNonce && claims.nonce !== expectedNonce) {
      throw HttpException.unauthorized("OIDC ID token nonce mismatch.");
    }

    // Check tenant allowlist + issuer template
    const tenantId = claims.tid ?? "";
    if (this.config.allowedTenantIds && this.config.allowedTenantIds.length > 0) {
      if (!tenantId || !this.config.allowedTenantIds.includes(tenantId)) {
        throw HttpException.forbidden(`Tenant "${tenantId}" is not authorized for this application.`);
      }
    }
    const expectedIssuer = this.config.issuer.includes("{tenantid}")
      ? this.config.issuer.replace("{tenantid}", tenantId)
      : this.config.issuer;
    if (claims.iss !== expectedIssuer) {
      throw HttpException.unauthorized(`OIDC issuer mismatch: expected ${expectedIssuer}, got ${claims.iss}.`);
    }

    return {
      kind: "workforce",
      id: claims.sub,
      email: claims.email ?? claims.preferred_username ?? "",
      tenantId,
      issuer: claims.iss,
      roles: claims.roles ?? [],
      scopes: ["openid"],
    };
  }

  private verifySignature(signingInput: string, sig: Buffer, alg: string, kid?: string): boolean {
    if (this.config.keyRing && kid) {
      const kp = this.config.keyRing.find(kid);
      if (kp && (kp.algorithm === alg || (kp.algorithm === "Ed25519" && alg === "EdDSA"))) {
        return kp.verify(new TextEncoder().encode(signingInput), new Uint8Array(sig));
      }
    }
    if (this.config.staticJwks) {
      const jwk = kid
        ? this.config.staticJwks.find((k) => k.kid === kid)
        : this.config.staticJwks[0];
      if (!jwk) return false;
      const pubKey = createPublicKey({ key: jwk, format: "jwk" });
      if (alg === "RS256") {
        return createVerify("RSA-SHA256").update(signingInput).verify(pubKey, sig);
      }
      if (alg === "ES256") {
        return createVerify("SHA256")
          .update(signingInput)
          .verify({ key: pubKey, dsaEncoding: "ieee-p1363" }, sig);
      }
    }
    return false;
  }
}

/** Deterministic zero-network OIDC fake for testing Entra / enterprise SSO flows. */
export class OidcFake {
  private readonly usersByCode = new Map<string, WorkforcePrincipal>();

  registerCode(code: string, principal: WorkforcePrincipal): this {
    this.usersByCode.set(code, principal);
    return this;
  }

  exchangeCode(code: string): WorkforcePrincipal {
    const p = this.usersByCode.get(code);
    if (!p) throw HttpException.unauthorized("OidcFake: unknown authorization code.");
    return p;
  }
}
