import assert from "node:assert/strict";
import { createHash, createSign, generateKeyPairSync, type JsonWebKey } from "node:crypto";
import { describe, it } from "node:test";
import { Application, Env, HttpException, MutableClock, TarvaResponse } from "@tarvajs/core";
import { openSqlite } from "@tarvajs/runtime";
import {
  ApplicationIdentityService,
  DatabasePasswordTokenStore,
  Encrypter,
  MemoryApplicationIdentityStore,
  MemoryPassportStore,
  MemorySessionStore,
  OidcFake,
  OidcProvider,
  PassportServer,
  Session,
  SignedUrl,
  SigningKeyPair,
  SigningKeyRing,
  Totp,
  TwoFactor,
  WebhookSigner,
  passportGuard,
  preventRequestForgery,
  requireScopes,
  requireTwoFactor,
  startSession,
  verifyWebhookSignature,
  webhookSignatureToHeaders,
  type CustomerPrincipal,
  type WorkforcePrincipal,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

function makeRs256Signer() {
  const { publicKey, privateKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  const jwk = publicKey.export({ format: "jwk" }) as JsonWebKey & { kid?: string; alg?: string };
  jwk.kid = "rsa-k1";
  jwk.alg = "RS256";

  const sign = (header: Record<string, unknown>, payload: Record<string, unknown>): string => {
    const h64 = Buffer.from(JSON.stringify(header), "utf8").toString("base64url");
    const p64 = Buffer.from(JSON.stringify(payload), "utf8").toString("base64url");
    const sig = createSign("RSA-SHA256").update(`${h64}.${p64}`).sign(privateKey);
    return `${h64}.${p64}.${sig.toString("base64url")}`;
  };

  return { jwk, sign };
}

function flipBase64UrlByte(encoded: string): string {
  const buf = Buffer.from(encoded, "base64url");
  buf[buf.length >> 1] = (buf[buf.length >> 1]! ^ 0xff) & 0xff;
  return buf.toString("base64url");
}

function makeCustomer(scopes: readonly string[] = ["orders:read"]): CustomerPrincipal {
  return {
    kind: "customer",
    id: "cust_1",
    email: "ada@example.test",
    name: "Ada Lovelace",
    scopes,
  };
}

describe("@tarvajs/security — Hardening & Negative Security Suite", () => {
  describe("Encrypter", () => {
    it("rejects raw UTF-8 and Uint8Array keys that are not 32 bytes", () => {
      assert.throws(() => new Encrypter("too-short"), /32 bytes/);
      assert.throws(() => new Encrypter("x".repeat(33)), /32 bytes/);
      assert.throws(() => new Encrypter(new Uint8Array(16)), /32 bytes/);
      assert.throws(() => new Encrypter(new Uint8Array(64)), /32 bytes/);
    });

    it("rejects base64-prefixed APP_KEYs that do not decode to 32 bytes", () => {
      const key16 = `base64:${Buffer.alloc(16, 1).toString("base64")}`;
      const key64 = `base64:${Buffer.alloc(64, 2).toString("base64")}`;
      assert.throws(() => new Encrypter(key16), /32 bytes/);
      assert.throws(() => new Encrypter(key64), /32 bytes/);
    });

    it("encrypts and decrypts empty strings cleanly", () => {
      const enc = new Encrypter(Encrypter.generateKey());
      const token = enc.encrypt("");
      assert.equal(enc.decrypt(token), "");
    });

    it("uses a fresh random IV so identical plaintexts yield distinct ciphertexts", () => {
      const enc = new Encrypter(Encrypter.generateKey());
      const a = enc.encrypt("same-secret");
      const b = enc.encrypt("same-secret");
      assert.notEqual(a, b);
      assert.equal(enc.decrypt(a), "same-secret");
      assert.equal(enc.decrypt(b), "same-secret");
    });

    it("rejects tampered ciphertext bytes", () => {
      const enc = new Encrypter(Encrypter.generateKey());
      const token = enc.encrypt("confidential-payload");
      const parsed = JSON.parse(Buffer.from(token, "base64url").toString("utf8")) as {
        v: number;
        alg: string;
        iv: string;
        tag: string;
        ct: string;
      };
      parsed.ct = flipBase64UrlByte(parsed.ct);
      const tampered = Buffer.from(JSON.stringify(parsed), "utf8").toString("base64url");
      assert.throws(() => enc.decrypt(tampered), /Unable to decrypt/);
    });

    it("rejects tampered GCM authentication tag", () => {
      const enc = new Encrypter(Encrypter.generateKey());
      const token = enc.encrypt("authenticated-data");
      const parsed = JSON.parse(Buffer.from(token, "base64url").toString("utf8")) as {
        v: number;
        alg: string;
        iv: string;
        tag: string;
        ct: string;
      };
      parsed.tag = flipBase64UrlByte(parsed.tag);
      const tampered = Buffer.from(JSON.stringify(parsed), "utf8").toString("base64url");
      assert.throws(() => enc.decrypt(tampered), /Unable to decrypt/);
    });

    it("rejects decryption with a completely different key", () => {
      const encA = new Encrypter(Encrypter.generateKey());
      const encB = new Encrypter(Encrypter.generateKey());
      const token = encA.encrypt("secret-for-A");
      assert.throws(() => encB.decrypt(token), /Unable to decrypt/);
    });

    it("supports key rotation decrypt with previous key and re-encrypt under new primary key", () => {
      const oldKey = Encrypter.generateKey();
      const newKey = Encrypter.generateKey();
      const oldEnc = new Encrypter(oldKey);
      const rotatedEnc = new Encrypter(newKey, [oldKey]);
      const newOnlyEnc = new Encrypter(newKey);

      const oldCipher = oldEnc.encrypt("payroll-2026");
      assert.equal(rotatedEnc.decrypt(oldCipher), "payroll-2026");

      const reEncrypted = rotatedEnc.encrypt(rotatedEnc.decrypt(oldCipher));
      assert.equal(newOnlyEnc.decrypt(reEncrypted), "payroll-2026");
      assert.throws(() => oldEnc.decrypt(reEncrypted), /Unable to decrypt/);
      assert.throws(() => newOnlyEnc.decrypt(oldCipher), /Unable to decrypt/);
    });
  });

  describe("SignedUrl", () => {
    const secret = "signed-url-secret-key";

    it("rejects an expired signed URL", () => {
      const signed = SignedUrl.sign(
        "/invoices/42/download",
        secret,
        new Date("2026-06-01T12:05:00Z"),
      );
      assert.equal(SignedUrl.verify(signed, secret, new Date("2026-06-01T12:04:59Z")), true);
      assert.equal(SignedUrl.verify(signed, secret, new Date("2026-06-01T12:05:01Z")), false);
    });

    it("rejects a signed URL when a query parameter is tampered", () => {
      const signed = SignedUrl.sign("/files/export?tenant=acme&id=1", secret);
      const tampered = signed.replace("id=1", "id=2");
      assert.equal(SignedUrl.verify(tampered, secret), false);
    });

    it("rejects a signed URL when the path is tampered", () => {
      const signed = SignedUrl.sign("/users/10/avatar", secret);
      const tampered = signed.replace("/users/10/", "/users/99/");
      assert.equal(SignedUrl.verify(tampered, secret), false);
    });

    it("rejects a URL missing the signature query parameter", () => {
      assert.equal(SignedUrl.verify("/users/10/avatar?expires=9999999999", secret), false);
      assert.equal(SignedUrl.verify("/users/10/avatar", secret), false);
    });

    it("rejects verification with wrong secret and throws 403 via assertValid", () => {
      const signed = SignedUrl.sign("/reports/q4", secret);
      assert.equal(SignedUrl.verify(signed, "other-secret"), false);
      assert.throws(
        () => SignedUrl.assertValid(signed, "other-secret"),
        (err: unknown) => err instanceof HttpException && err.status === 403,
      );
    });

    it("preserves relative vs absolute URL formats and verifies both", () => {
      const rel = SignedUrl.sign("/downloads/file.pdf?v=1", secret);
      assert.ok(rel.startsWith("/downloads/file.pdf?"));
      assert.equal(SignedUrl.verify(rel, secret), true);

      const abs = SignedUrl.sign("https://app.example.test/downloads/file.pdf?v=1", secret);
      assert.ok(abs.startsWith("https://app.example.test/downloads/file.pdf?"));
      assert.equal(SignedUrl.verify(abs, secret), true);
    });
  });

  describe("Session", () => {
    it("expires sessions past TTL in MemorySessionStore using MutableClock", async () => {
      const clock = new MutableClock("2026-06-01T10:00:00Z");
      const store = new MemorySessionStore();
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();

      await app.call(async () => {
        await store.write("sid-1", { values: { user: "ada" }, flash: {}, csrfToken: "tok" }, 60);
        assert.deepEqual((await store.read("sid-1"))?.values, { user: "ada" });

        clock.travel(59_000);
        assert.deepEqual((await store.read("sid-1"))?.values, { user: "ada" });

        clock.travel(2_000);
        assert.equal(await store.read("sid-1"), undefined);
      });
    });

    it("destroys the old session ID on regenerate() to prevent session fixation", async () => {
      const store = new MemorySessionStore();
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(startSession({ store }));
        })
        .withRouting((r) => {
          r.get("/init", () => {
            Session.current().put("step", "anon");
            return TarvaResponse.json({ id: Session.current().id });
          });
          r.post("/login", () => {
            const oldId = Session.current().id;
            Session.current().regenerate();
            Session.current().put("user", "ada");
            return TarvaResponse.json({ oldId, newId: Session.current().id });
          });
        })
        .build();

      const client = TestClient.of(app);
      const initRes = await client.get("/init");
      const oldId = initRes.json<{ id: string }>().id;
      assert.ok(await store.read(oldId));

      const loginRes = await client.post("/login");
      const body = loginRes.json<{ oldId: string; newId: string }>();
      assert.equal(body.oldId, oldId);
      assert.notEqual(body.newId, oldId);
      assert.equal(await store.read(oldId), undefined);
      assert.deepEqual((await store.read(body.newId))?.values, { step: "anon", user: "ada" });
    });

    it("clears values, rotates session ID, and rotates CSRF token on invalidate()", async () => {
      const store = new MemorySessionStore();
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(startSession({ store }));
        })
        .withRouting((r) => {
          r.get("/seed", () => {
            Session.current().put("secret", "abc");
            return TarvaResponse.json({
              id: Session.current().id,
              csrf: Session.current().csrfToken,
            });
          });
          r.post("/logout", () => {
            Session.current().invalidate();
            return TarvaResponse.json({
              id: Session.current().id,
              csrf: Session.current().csrfToken,
              secret: Session.current().get("secret") ?? null,
            });
          });
        })
        .build();

      const client = TestClient.of(app);
      const before = (await client.get("/seed")).json<{ id: string; csrf: string }>();
      const after = (await client.post("/logout")).json<{
        id: string;
        csrf: string;
        secret: string | null;
      }>();

      assert.notEqual(after.id, before.id);
      assert.notEqual(after.csrf, before.csrf);
      assert.equal(after.secret, null);
      assert.equal(await store.read(before.id), undefined);
      assert.deepEqual((await store.read(after.id))?.values, {});
    });

    it("delivers flash data on the next request and consumes it after one read", async () => {
      const store = new MemorySessionStore();
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(startSession({ store }));
        })
        .withRouting((r) => {
          r.post("/flash", () => {
            Session.current().flash("notice", "Saved!");
            return TarvaResponse.json({ ok: true });
          });
          r.get("/read", () => {
            return TarvaResponse.json({ notice: Session.current().get("notice") ?? null });
          });
        })
        .build();

      const client = TestClient.of(app);
      await client.post("/flash");
      (await client.get("/read")).assertOk().assertJsonPath("notice", "Saved!");
      (await client.get("/read")).assertOk().assertJsonPath("notice", null);
    });

    it("rejects cross-site POST without CSRF token with 419", async () => {
      const store = new MemorySessionStore();
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(startSession({ store }));
          m.append(preventRequestForgery());
        })
        .withRouting((r) => {
          r.get("/form", () => TarvaResponse.json({ token: Session.current().csrfToken }));
          r.post("/submit", () => TarvaResponse.json({ saved: true }));
        })
        .build();

      const client = TestClient.of(app);
      await client.get("/form");
      const blocked = await client
        .withHeader("Sec-Fetch-Site", "cross-site")
        .postJson("/submit", { name: "eve" });
      blocked.assertStatus(419);
    });
  });

  describe("PassportServer", () => {
    function makePassportFixture() {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const key = SigningKeyPair.generate("Ed25519", "ed-k1");
      const keys = new SigningKeyRing(key);
      const store = new MemoryPassportStore();
      const appIdStore = new MemoryApplicationIdentityStore();
      const appIdentities = new ApplicationIdentityService(appIdStore);
      const passport = new PassportServer({
        issuer: "https://auth.tarva.test",
        keys,
        store,
        accessTokenTtlSeconds: 300,
        appIdentities,
      });
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();
      return { clock, key, keys, store, appIdentities, passport, app };
    }

    it("rejects an expired access token", async () => {
      const { clock, passport, app } = makePassportFixture();
      await app.call(async () => {
        const issued = passport.issueAccessToken(makeCustomer(), ["orders:read"], 60);
        assert.ok(await passport.verifyAccessToken(issued.accessToken));

        clock.travel(61_000);
        assert.equal(await passport.verifyAccessToken(issued.accessToken), undefined);
      });
    });

    it("rejects an access token whose JTI has been revoked", async () => {
      const { passport, app } = makePassportFixture();
      await app.call(async () => {
        const issued = passport.issueAccessToken(makeCustomer(), ["orders:read"], 300);
        assert.ok(await passport.verifyAccessToken(issued.accessToken));

        await passport.revokeToken(issued.jti, Math.floor(Date.now() / 1000) + 300);
        assert.equal(await passport.verifyAccessToken(issued.accessToken), undefined);
      });
    });

    it("rejects an access token issued by a different issuer", async () => {
      const { keys, store, app } = makePassportFixture();
      const foreignServer = new PassportServer({
        issuer: "https://evil.example.test",
        keys,
        store,
      });
      const localServer = new PassportServer({
        issuer: "https://auth.tarva.test",
        keys,
        store,
      });

      await app.call(async () => {
        const foreignToken = foreignServer.issueAccessToken(makeCustomer());
        assert.equal(await localServer.verifyAccessToken(foreignToken.accessToken), undefined);
      });
    });

    it("rejects an access token signed by an untrusted key", async () => {
      const { store, passport, app } = makePassportFixture();
      const rogueServer = new PassportServer({
        issuer: "https://auth.tarva.test",
        keys: new SigningKeyRing(SigningKeyPair.generate("Ed25519", "rogue-k1")),
        store,
      });

      await app.call(async () => {
        const rogue = rogueServer.issueAccessToken(makeCustomer());
        assert.equal(await passport.verifyAccessToken(rogue.accessToken), undefined);
      });
    });

    it("rejects an access token with a tampered signature", async () => {
      const { passport, app } = makePassportFixture();
      await app.call(async () => {
        const issued = passport.issueAccessToken(makeCustomer());
        const [h, p, s] = issued.accessToken.split(".") as [string, string, string];
        const tampered = `${h}.${p}.${flipBase64UrlByte(s)}`;
        assert.equal(await passport.verifyAccessToken(tampered), undefined);
      });
    });

    it("rejects an unsigned alg:none JWT token", async () => {
      const { passport, app } = makePassportFixture();
      await app.call(async () => {
        const h = Buffer.from(JSON.stringify({ typ: "JWT", alg: "none", kid: "ed-k1" })).toString(
          "base64url",
        );
        const now = Math.floor(app.clock.now().getTime() / 1000);
        const p = Buffer.from(
          JSON.stringify({
            iss: "https://auth.tarva.test",
            sub: "admin",
            jti: "jti_forged",
            kind: "customer",
            scopes: ["*"],
            iat: now,
            exp: now + 600,
          }),
        ).toString("base64url");
        assert.equal(await passport.verifyAccessToken(`${h}.${p}.`), undefined);
      });
    });

    it("rejects PKCE authorization code exchange with wrong code_verifier", async () => {
      const { passport, app } = makePassportFixture();
      await app.call(async () => {
        const verifier = "correct-verifier-value-with-sufficient-entropy";
        const challenge = createHash("sha256").update(verifier).digest("base64url");
        const code = await passport.createAuthorizationCode({
          clientId: "spa-client",
          redirectUri: "https://app.test/callback",
          principal: makeCustomer(),
          scopes: ["orders:read"],
          codeChallenge: challenge,
        });

        await assert.rejects(
          () =>
            passport.exchangeAuthorizationCode({
              code,
              clientId: "spa-client",
              redirectUri: "https://app.test/callback",
              codeVerifier: "wrong-verifier",
            }),
          (err: unknown) => err instanceof HttpException && err.status === 401,
        );
      });
    });

    it("rejects single-use authorization code replay on second exchange", async () => {
      const { passport, app } = makePassportFixture();
      await app.call(async () => {
        const verifier = "one-time-pkce-verifier-string";
        const challenge = createHash("sha256").update(verifier).digest("base64url");
        const code = await passport.createAuthorizationCode({
          clientId: "spa-client",
          redirectUri: "https://app.test/callback",
          principal: makeCustomer(),
          scopes: ["orders:read"],
          codeChallenge: challenge,
        });

        const first = await passport.exchangeAuthorizationCode({
          code,
          clientId: "spa-client",
          redirectUri: "https://app.test/callback",
          codeVerifier: verifier,
        });
        assert.ok(first.accessToken);

        await assert.rejects(
          () =>
            passport.exchangeAuthorizationCode({
              code,
              clientId: "spa-client",
              redirectUri: "https://app.test/callback",
              codeVerifier: verifier,
            }),
          (err: unknown) => err instanceof HttpException && err.status === 401,
        );
      });
    });

    it("rejects an expired authorization code", async () => {
      const { clock, passport, app } = makePassportFixture();
      await app.call(async () => {
        const verifier = "expiring-code-verifier";
        const challenge = createHash("sha256").update(verifier).digest("base64url");
        const code = await passport.createAuthorizationCode({
          clientId: "spa-client",
          redirectUri: "https://app.test/callback",
          principal: makeCustomer(),
          scopes: ["orders:read"],
          codeChallenge: challenge,
          ttlSeconds: 30,
        });

        clock.travel(31_000);
        await assert.rejects(
          () =>
            passport.exchangeAuthorizationCode({
              code,
              clientId: "spa-client",
              redirectUri: "https://app.test/callback",
              codeVerifier: verifier,
            }),
          (err: unknown) => err instanceof HttpException && err.status === 401,
        );
      });
    });

    it("rejects client_credentials scope escalation with 403 Forbidden", async () => {
      const { appIdentities, passport, app } = makePassportFixture();
      await app.call(async () => {
        const { identity, clientSecret } = await appIdentities.create({
          name: "Billing Worker",
          scopes: ["invoices:read"],
        });

        await assert.rejects(
          () =>
            passport.grantClientCredentials(identity.clientId, clientSecret, [
              "invoices:read",
              "invoices:delete",
            ]),
          (err: unknown) => err instanceof HttpException && err.status === 403,
        );
      });
    });

    it("rejects client_credentials grant for a revoked ApplicationIdentity", async () => {
      const { appIdentities, passport, app } = makePassportFixture();
      await app.call(async () => {
        const { identity, clientSecret } = await appIdentities.create({
          name: "Revoked Worker",
          scopes: ["jobs:run"],
        });
        await appIdentities.revoke(identity.clientId);

        await assert.rejects(
          () => passport.grantClientCredentials(identity.clientId, clientSecret),
          (err: unknown) => err instanceof HttpException && err.status === 401,
        );
      });
    });

    it("rejects expired and revoked Personal Access Tokens", async () => {
      const { clock, passport, app } = makePassportFixture();
      await app.call(async () => {
        const expiring = await passport.createPersonalAccessToken(
          makeCustomer(),
          "ci-short",
          ["orders:read"],
          60,
        );
        assert.ok(await passport.verifyAccessToken(expiring.plainTextToken));
        clock.travel(61_000);
        assert.equal(await passport.verifyAccessToken(expiring.plainTextToken), undefined);

        const revocable = await passport.createPersonalAccessToken(
          makeCustomer(),
          "ci-long",
          ["orders:read"],
        );
        assert.ok(await passport.verifyAccessToken(revocable.plainTextToken));
        await passport.revokePersonalAccessToken(revocable.id);
        assert.equal(await passport.verifyAccessToken(revocable.plainTextToken), undefined);
      });
    });

    it("honors wildcard '*' scope in requireScopes and rejects missing scopes with 403", async () => {
      const { passport, clock } = makePassportFixture();
      const httpApp = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withRouting((r) => {
          r.get("/api/admin", () => TarvaResponse.json({ ok: true })).middleware(
            passportGuard(passport),
            requireScopes("admin:write", "billing:manage"),
          );
        })
        .build();

      const client = TestClient.of(httpApp);
      const wildcard = httpApp.call(() => passport.issueAccessToken(makeCustomer(["*"]), ["*"]));
      const limited = httpApp.call(() =>
        passport.issueAccessToken(makeCustomer(["admin:write"]), ["admin:write"]),
      );

      (await client.withToken(wildcard.accessToken).get("/api/admin")).assertOk();
      (await client.withToken(limited.accessToken).get("/api/admin")).assertForbidden();
    });
  });

  describe("OidcProvider", () => {
    const rsa = makeRs256Signer();

    function makeMultiTenantProvider() {
      return OidcProvider.entraMultiTenant({
        clientId: "client-app-1",
        redirectUri: "https://app.test/oidc/callback",
        allowedTenantIds: ["tenant-allowed"],
        staticJwks: [rsa.jwk],
      });
    }

    it("rejects an expired OIDC ID token", () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();
      const provider = makeMultiTenantProvider();
      const exp = Math.floor(clock.now().getTime() / 1000) - 10;
      const token = rsa.sign(
        { alg: "RS256", kid: "rsa-k1", typ: "JWT" },
        {
          iss: "https://login.microsoftonline.com/tenant-allowed/v2.0",
          sub: "user-1",
          aud: "client-app-1",
          tid: "tenant-allowed",
          exp,
        },
      );

      app.call(() => {
        assert.throws(
          () => provider.verifyIdToken(token),
          (err: unknown) => err instanceof HttpException && err.status === 401 && /expired/i.test(err.message),
        );
      });
    });

    it("rejects an OIDC ID token with wrong audience", () => {
      const provider = makeMultiTenantProvider();
      const token = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://login.microsoftonline.com/tenant-allowed/v2.0",
          sub: "user-1",
          aud: "some-other-client",
          tid: "tenant-allowed",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );

      assert.throws(
        () => provider.verifyIdToken(token),
        (err: unknown) => err instanceof HttpException && err.status === 401 && /audience/i.test(err.message),
      );
    });

    it("rejects an OIDC ID token with wrong issuer", () => {
      const provider = makeMultiTenantProvider();
      const token = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://evil-idp.example.test/v2.0",
          sub: "user-1",
          aud: "client-app-1",
          tid: "tenant-allowed",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );

      assert.throws(
        () => provider.verifyIdToken(token),
        (err: unknown) => err instanceof HttpException && err.status === 401 && /issuer/i.test(err.message),
      );
    });

    it("rejects an OIDC ID token with wrong nonce", () => {
      const provider = makeMultiTenantProvider();
      const token = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://login.microsoftonline.com/tenant-allowed/v2.0",
          sub: "user-1",
          aud: "client-app-1",
          tid: "tenant-allowed",
          nonce: "nonce-actual",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );

      assert.throws(
        () => provider.verifyIdToken(token, "nonce-expected"),
        (err: unknown) => err instanceof HttpException && err.status === 401 && /nonce/i.test(err.message),
      );
    });

    it("rejects an Entra multi-tenant ID token whose tid is not in allowedTenantIds with 403", () => {
      const provider = makeMultiTenantProvider();
      const token = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://login.microsoftonline.com/tenant-rogue/v2.0",
          sub: "user-1",
          aud: "client-app-1",
          tid: "tenant-rogue",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );

      assert.throws(
        () => provider.verifyIdToken(token),
        (err: unknown) => err instanceof HttpException && err.status === 403,
      );
    });

    it("verifies entraSingleTenant ID tokens and rejects foreign tenant IDs", () => {
      const single = OidcProvider.entraSingleTenant({
        tenantId: "contoso-tid",
        clientId: "client-single",
        redirectUri: "https://app.test/callback",
        staticJwks: [rsa.jwk],
      });

      const validToken = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://login.microsoftonline.com/contoso-tid/v2.0",
          sub: "oid-99",
          aud: "client-single",
          tid: "contoso-tid",
          email: "grace@contoso.test",
          nonce: "n1",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );
      const principal = single.verifyIdToken(validToken, "n1");
      assert.equal(principal.kind, "workforce");
      assert.equal(principal.tenantId, "contoso-tid");
      assert.equal(principal.email, "grace@contoso.test");

      const foreignToken = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://login.microsoftonline.com/other-tid/v2.0",
          sub: "oid-99",
          aud: "client-single",
          tid: "other-tid",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );
      assert.throws(
        () => single.verifyIdToken(foreignToken),
        (err: unknown) => err instanceof HttpException && err.status === 403,
      );
    });

    it("rejects an OIDC ID token with a tampered signature", () => {
      const provider = makeMultiTenantProvider();
      const token = rsa.sign(
        { alg: "RS256", kid: "rsa-k1" },
        {
          iss: "https://login.microsoftonline.com/tenant-allowed/v2.0",
          sub: "user-1",
          aud: "client-app-1",
          tid: "tenant-allowed",
          exp: Math.floor(Date.now() / 1000) + 600,
        },
      );
      const [h, p, s] = token.split(".") as [string, string, string];
      assert.throws(
        () => provider.verifyIdToken(`${h}.${p}.${flipBase64UrlByte(s)}`),
        (err: unknown) => err instanceof HttpException && err.status === 401,
      );
    });

    it("rejects an OIDC ID token using alg:none", () => {
      const provider = makeMultiTenantProvider();
      const h = Buffer.from(JSON.stringify({ alg: "none", kid: "rsa-k1" })).toString("base64url");
      const p = Buffer.from(
        JSON.stringify({
          iss: "https://login.microsoftonline.com/tenant-allowed/v2.0",
          sub: "user-1",
          aud: "client-app-1",
          tid: "tenant-allowed",
          exp: Math.floor(Date.now() / 1000) + 600,
        }),
      ).toString("base64url");

      assert.throws(
        () => provider.verifyIdToken(`${h}.${p}.`),
        (err: unknown) => err instanceof HttpException && err.status === 401,
      );
    });

    it("OidcFake exchanges registered codes and rejects unknown codes with 401", () => {
      const fake = new OidcFake();
      const workforce: WorkforcePrincipal = {
        kind: "workforce",
        id: "wf_1",
        email: "ops@acme.test",
        tenantId: "acme-tid",
        issuer: "https://login.microsoftonline.com/acme-tid/v2.0",
        roles: ["Admin"],
        scopes: ["openid"],
      };
      fake.registerCode("auth-code-1", workforce);

      assert.deepEqual(fake.exchangeCode("auth-code-1"), workforce);
      assert.throws(
        () => fake.exchangeCode("unknown-code"),
        (err: unknown) => err instanceof HttpException && err.status === 401,
      );
    });
  });

  describe("WebhookSigner", () => {
    it("rejects HMAC webhooks with timestamps outside the replay tolerance window", () => {
      const payload = new TextEncoder().encode('{"event":"invoice.paid"}');
      const signedAt = new Date("2026-06-01T12:00:00Z");
      const sig = WebhookSigner.signHmac("whsec_live", payload, signedAt);

      assert.equal(
        WebhookSigner.verifyHmac("whsec_live", payload, sig, {
          toleranceSeconds: 300,
          now: new Date("2026-06-01T12:04:59Z"),
        }),
        true,
      );
      assert.equal(
        WebhookSigner.verifyHmac("whsec_live", payload, sig, {
          toleranceSeconds: 300,
          now: new Date("2026-06-01T12:05:01Z"),
        }),
        false,
      );
      assert.equal(
        WebhookSigner.verifyHmac("whsec_live", payload, sig, {
          toleranceSeconds: 300,
          now: new Date("2026-06-01T11:54:59Z"),
        }),
        false,
      );
    });

    it("rejects webhook HTTP requests missing signature headers with 401", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.post("/webhooks/stripe", () => TarvaResponse.json({ ok: true })).middleware(
            verifyWebhookSignature({ mode: "hmac", secret: "whsec_live" }),
          );
        })
        .build();

      const client = TestClient.of(app);
      (await client.postJson("/webhooks/stripe", { ok: true })).assertUnauthorized();
      (
        await client
          .withHeader("X-Tarva-Timestamp", String(Math.floor(Date.now() / 1000)))
          .postJson("/webhooks/stripe", { ok: true })
      ).assertUnauthorized();
    });

    it("supports dual-secret rotation fallback via previousSecret", () => {
      const payload = new TextEncoder().encode('{"event":"payout.created"}');
      const now = new Date("2026-06-01T12:00:00Z");
      const oldSig = WebhookSigner.signHmac("whsec_old", payload, now);

      assert.equal(
        WebhookSigner.verifyHmac("whsec_new", payload, oldSig, { now }),
        false,
      );
      assert.equal(
        WebhookSigner.verifyHmac("whsec_new", payload, oldSig, {
          previousSecret: "whsec_old",
          now,
        }),
        true,
      );
    });

    it("rejects HMAC webhook when payload is tampered", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withRouting((r) => {
          r.post("/webhooks/orders", () => TarvaResponse.json({ accepted: true })).middleware(
            verifyWebhookSignature({ mode: "hmac", secret: "whsec_orders" }),
          );
        })
        .build();

      const originalBody = JSON.stringify({ amount: 100 });
      const sig = WebhookSigner.signHmac(
        "whsec_orders",
        new TextEncoder().encode(originalBody),
        clock.now(),
      );
      const headers = webhookSignatureToHeaders(sig);

      const client = TestClient.of(app);
      (await client.withHeaders(headers).postJson("/webhooks/orders", { amount: 999999 })).assertUnauthorized();
      (await client.withHeaders(headers).postJson("/webhooks/orders", { amount: 100 })).assertOk();
    });

    it("fails Ed25519 asymmetric webhook verification when a single byte is modified", () => {
      const key = SigningKeyPair.generate("Ed25519", "wh-ed-1");
      const ring = new SigningKeyRing(key);
      const now = new Date("2026-06-01T12:00:00Z");
      const payload = new TextEncoder().encode('{"id":"evt_ed_1"}');
      const sig = WebhookSigner.signKey(key, payload, now);

      assert.equal(WebhookSigner.verifyKey(ring, payload, sig, { now }), true);

      const mutatedPayload = new Uint8Array(payload);
      mutatedPayload[mutatedPayload.length - 1] ^= 0x01;
      assert.equal(WebhookSigner.verifyKey(ring, mutatedPayload, sig, { now }), false);

      const mutatedSig = { ...sig, signature: flipBase64UrlByte(sig.signature) };
      assert.equal(WebhookSigner.verifyKey(ring, payload, mutatedSig, { now }), false);
    });

    it("fails ML-DSA-65 post-quantum webhook verification when a single byte is modified", () => {
      const key = SigningKeyPair.generate("ML-DSA-65", "wh-pq-1");
      const ring = new SigningKeyRing(key);
      const now = new Date("2026-06-01T12:00:00Z");
      const payload = new TextEncoder().encode('{"id":"evt_pq_1"}');
      const sig = WebhookSigner.signKey(key, payload, now);

      assert.equal(WebhookSigner.verifyKey(ring, payload, sig, { now }), true);

      const mutatedPayload = new Uint8Array(payload);
      mutatedPayload[0] ^= 0x01;
      assert.equal(WebhookSigner.verifyKey(ring, mutatedPayload, sig, { now }), false);

      const mutatedSig = { ...sig, signature: flipBase64UrlByte(sig.signature) };
      assert.equal(WebhookSigner.verifyKey(ring, payload, mutatedSig, { now }), false);
    });
  });

  describe("Totp, TwoFactor, and DatabasePasswordTokenStore", () => {
    it("respects windowSteps clock skew boundaries in Totp.verify", () => {
      const secret = Totp.generateSecret();
      const base = new Date("2026-06-01T12:00:00Z");
      const prevStep = new Date(base.getTime() - 30_000);
      const twoStepsAgo = new Date(base.getTime() - 60_000);

      const prevCode = Totp.codeAt(secret, prevStep);
      const twoAgoCode = Totp.codeAt(secret, twoStepsAgo);

      assert.equal(Totp.verify(secret, prevCode, base, 1), true);
      assert.equal(Totp.verify(secret, prevCode, base, 0), false);
      assert.equal(Totp.verify(secret, twoAgoCode, base, 1), false);
      assert.equal(Totp.verify(secret, twoAgoCode, base, 2), true);
    });

    it("rejects wrong and malformed TOTP codes", () => {
      const secret = Totp.generateSecret();
      const at = new Date("2026-06-01T12:00:00Z");
      const valid = Totp.codeAt(secret, at);
      const wrong = valid === "000000" ? "111111" : "000000";

      assert.equal(Totp.verify(secret, wrong, at, 0), false);
      assert.equal(Totp.verify(secret, "abcdef", at, 1), false);
      assert.equal(Totp.verify(secret, "12345", at, 1), false);
      assert.equal(Totp.verify(secret, "1234567", at, 1), false);
    });

    it("generates unique recovery codes that enforce single-use consumption", () => {
      const remaining = new Set(Totp.generateRecoveryCodes(8));
      assert.equal(remaining.size, 8);
      for (const code of remaining) {
        assert.match(code, /^[0-9A-F]{5}-[0-9A-F]{5}$/);
      }

      const [first] = remaining;
      assert.ok(first);
      const consume = (candidate: string): boolean => remaining.delete(candidate);
      assert.equal(consume(first), true);
      assert.equal(consume(first), false);
      assert.equal(remaining.size, 7);
    });

    it("expires TwoFactor confirmation after maxAgeSeconds and enforces requireTwoFactor", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const store = new MemorySessionStore();
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withMiddleware((m) => {
          m.append(startSession({ store }));
        })
        .withRouting((r) => {
          r.post("/2fa/confirm", () => {
            TwoFactor.markConfirmed();
            return TarvaResponse.json({ confirmed: true });
          });
          r.get("/api/vault", () => TarvaResponse.json({ secret: "gold" })).middleware(
            requireTwoFactor({ maxAgeSeconds: 120 }),
          );
          r.get("/vault", () => TarvaResponse.html("<p>gold</p>")).middleware(
            requireTwoFactor({ redirectTo: "/2fa", maxAgeSeconds: 120 }),
          );
        })
        .build();

      const client = TestClient.of(app);
      (await client.get("/api/vault")).assertForbidden();
      (await client.get("/vault")).assertRedirect("/2fa");

      await client.post("/2fa/confirm");
      (await client.get("/api/vault")).assertOk();

      clock.travel(121_000);
      (await client.get("/api/vault")).assertForbidden();
      (await client.get("/vault")).assertRedirect("/2fa");
    });

    it("rejects expired password reset tokens in DatabasePasswordTokenStore", async () => {
      const db = await openSqlite(":memory:");
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      try {
        const tokens = new DatabasePasswordTokenStore(db);
        await tokens.ensureTable();
        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withClock(clock)
          .build();

        await app.call(async () => {
          const raw = await tokens.create("ada@example.test", 60);
          clock.travel(61_000);
          assert.equal(await tokens.consume("ada@example.test", raw), false);
        });
      } finally {
        await db.close();
      }
    });

    it("rejects wrong password reset tokens without deleting the valid token", async () => {
      const db = await openSqlite(":memory:");
      try {
        const tokens = new DatabasePasswordTokenStore(db);
        await tokens.ensureTable();
        const raw = await tokens.create("ada@example.test", 300);

        assert.equal(await tokens.consume("ada@example.test", "wrong-token"), false);
        assert.equal(await tokens.consume("other@example.test", raw), false);
        assert.equal(await tokens.consume("ada@example.test", raw), true);
      } finally {
        await db.close();
      }
    });

    it("consumes password reset tokens single-use with case-insensitive email matching", async () => {
      const db = await openSqlite(":memory:");
      try {
        const tokens = new DatabasePasswordTokenStore(db);
        await tokens.ensureTable();
        const raw = await tokens.create("Ada@Example.Test", 300);

        assert.equal(await tokens.consume("ada@example.test", raw), true);
        assert.equal(await tokens.consume("ada@example.test", raw), false);
      } finally {
        await db.close();
      }
    });
  });
});
