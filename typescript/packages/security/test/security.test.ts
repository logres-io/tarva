import assert from "node:assert/strict";
import { createHash, createSign, generateKeyPairSync } from "node:crypto";
import { describe, it } from "node:test";
import { Application, Env, fixedClock, TarvaResponse } from "@tarvajs/core";
import { openSqlite } from "@tarvajs/runtime";
import {
  ApplicationIdentityService,
  Auth,
  DatabaseApplicationIdentityStore,
  DatabasePassportStore,
  DatabasePasswordTokenStore,
  DatabaseSessionStore,
  Encrypter,
  ExportSigner,
  Gate,
  Hasher,
  MemorySessionStore,
  OidcFake,
  OidcProvider,
  PassportServer,
  PqEnvelope,
  Rules,
  Session,
  SignedUrl,
  SigningKeyPair,
  SigningKeyRing,
  Totp,
  TwoFactor,
  WebhookSigner,
  canonicalExportSigningInput,
  defineFormRequest,
  passportGuard,
  preventRequestForgery,
  registerWebDefaults,
  requireScopes,
  requireTwoFactor,
  sha256Hex,
  startSession,
  verifyWebhookSignature,
  webhookSignatureToHeaders,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/security — Crypto, Sessions, Validation, PQ Passport, OIDC, Webhooks, TOTP", () => {
  it("encrypts with APP_KEY rotation, hashes passwords dual-target, and verifies signed URLs", async () => {
    const k1 = Encrypter.generateKey();
    const k2 = Encrypter.generateKey();
    const enc1 = new Encrypter(k1);
    const cipher = enc1.encrypt("top-secret-payroll");

    const enc2 = new Encrypter(k2, [k1]);
    const secret = enc2.decryptSecret(cipher);
    assert.equal(secret.reveal(), "top-secret-payroll");
    assert.equal(String(secret), "[REDACTED]");
    assert.equal(JSON.stringify({ s: secret }), '{"s":"[REDACTED]"}');

    const pwHash = await Hasher.hash("correct-horse-battery-staple");
    assert.equal(await Hasher.verify("correct-horse-battery-staple", pwHash), true);
    assert.equal(await Hasher.verify("wrong-password", pwHash), false);

    const now = new Date("2026-12-14T12:00:00Z");
    const signed = SignedUrl.sign("/downloads/report.pdf?id=9", "signing-secret", new Date("2026-12-14T12:05:00Z"));
    assert.equal(SignedUrl.verify(signed, "signing-secret", now), true);
    assert.equal(SignedUrl.verify(signed, "signing-secret", new Date("2026-12-14T12:06:00Z")), false);
    assert.equal(SignedUrl.verify(signed.replace("id=9", "id=10"), "signing-secret", now), false);

    assert.equal(
      sha256Hex("hello"),
      "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
    );
  });

  it("handles DatabaseSessionStore, flash, CSRF protection, and FormRequest mandatory authorize()", async () => {
    const db = await openSqlite(":memory:");
    try {
      const store = new DatabaseSessionStore(db);
      await store.ensureTable();

      const CreateProjectRequest = defineFormRequest({
        authorize: (req) => req.header("x-role") === "admin",
        rules: {
          name: Rules.string({ min: 3, max: 50, trim: true }),
          email: Rules.email(),
          seats: Rules.number({ integer: true, min: 1 }),
        },
      });

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.group("web", startSession({ store }), preventRequestForgery());
        })
        .withRouting((r) => {
          r.middleware("web").group((w) => {
            w.get("/csrf", () => {
              Session.current().flash("notice", "welcome");
              return TarvaResponse.json({ token: Session.current().csrfToken });
            });
            w.get("/flash", () =>
              TarvaResponse.json({ notice: Session.current().get("notice") ?? null }),
            );
            w.post("/projects", async (req) => {
              const data = await CreateProjectRequest.validate(req);
              return TarvaResponse.json({ created: data }, 201);
            });
          });
        })
        .build();

      const client = TestClient.of(app);
      const csrfRes = await client.getJson("/csrf");
      csrfRes.assertOk();
      const { token } = csrfRes.json<{ token: string }>();

      // Flash survives next request and then clears
      (await client.getJson("/flash")).assertOk().assertJsonPath("notice", "welcome");
      (await client.getJson("/flash")).assertOk().assertJsonPath("notice", null);

      // Missing CSRF -> 419
      (await client.postJson("/projects", { name: "Tarva" })).assertStatus(419);

      // Valid CSRF but authorize() fails -> 403
      (
        await client
          .withHeader("X-CSRF-Token", token)
          .postJson("/projects", { name: "Tarva", email: "a@b.com", seats: 5 })
      ).assertStatus(403);

      // Authorized but invalid payload -> 422 Laravel format
      const invalid = await client
        .withHeaders({ "X-CSRF-Token": token, "X-Role": "admin" })
        .postJson("/projects", { name: "ab", email: "bad", seats: 0 });
      invalid.assertStatus(422);
      const body = invalid.json<{ message: string; errors: Record<string, string[]> }>();
      assert.ok(body.errors["name"]);
      assert.ok(body.errors["email"]);
      assert.ok(body.errors["seats"]);

      // Authorized + valid payload -> 201
      const ok = await client
        .withHeaders({ "X-CSRF-Token": token, "X-Role": "admin" })
        .postJson("/projects", { name: "  Tarva TS  ", email: "Admin@Tarva.Dev", seats: 10 });
      ok.assertStatus(201).assertJsonPath("created.name", "Tarva TS").assertJsonPath("created.email", "admin@tarva.dev");
    } finally {
      await db.close();
    }
  });

  it("signs & verifies Ed25519, ML-DSA-44/65/87, Ed25519+ML-DSA-65 Hybrid, Signed Exports, and ML-KEM Envelopes", () => {
    const payload = new TextEncoder().encode("id,amount\n1,4200\n");

    for (const alg of ["Ed25519", "ML-DSA-44", "ML-DSA-65", "ML-DSA-87", "Ed25519+ML-DSA-65"] as const) {
      const kp = SigningKeyPair.generate(alg);
      const ring = new SigningKeyRing(kp);
      const manifest = ExportSigner.signBytes(
        kp,
        "ledger.csv",
        "text/csv",
        payload,
        { tenant: "acme", region: "za" },
        new Date("2026-12-14T00:00:00.000Z"),
      );
      assert.equal(manifest.format, "tarva-signed-export/v1");
      assert.equal(manifest.algorithm, alg);
      assert.equal(ExportSigner.verifyBytes(ring, payload, manifest), true);

      // Tampering with export bytes invalidates manifest
      const tampered = new Uint8Array(payload);
      tampered[0] ^= 0xff;
      assert.equal(ExportSigner.verifyBytes(ring, tampered, manifest), false);

      // Canonical signing input matches Tarva Java's sorted-metadata newline contract
      const canonicalText = new TextDecoder().decode(canonicalExportSigningInput(manifest));
      assert.ok(canonicalText.includes("region=za\ntenant=acme\n"));
    }

    // Key rotation retains verification of older manifests
    const oldKey = SigningKeyPair.generate("Ed25519+ML-DSA-65", "kid-1");
    const newKey = SigningKeyPair.generate("ML-DSA-65", "kid-2");
    const ring = new SigningKeyRing(oldKey).rotate(newKey);
    assert.equal(ring.toJwks().keys.length, 2);
    const oldManifest = ExportSigner.signBytes(oldKey, "old.csv", "text/csv", payload);
    assert.equal(ExportSigner.verifyBytes(ring, payload, oldManifest), true);

    // Post-Quantum ML-KEM-768 and ML-KEM-1024 envelope encryption
    for (const kemAlg of ["ML-KEM-768", "ML-KEM-1024"] as const) {
      const kemPair = PqEnvelope.generateKeyPair(kemAlg);
      const env = PqEnvelope.seal(kemPair, payload);
      assert.equal(env.format, "tarva-pq-envelope/v1");
      assert.equal(env.kem, kemAlg);
      const opened = PqEnvelope.open(kemPair, env);
      assert.deepEqual(opened, payload);
    }
  });

  it("enforces ApplicationIdentity dual-secret rotation and Post-Quantum Tarva Passport flows on SQLite", async () => {
    const db = await openSqlite(":memory:");
    try {
      const appIdStore = new DatabaseApplicationIdentityStore(db);
      await appIdStore.ensureTable();
      const passportStore = new DatabasePassportStore(db);
      await passportStore.ensureTables();

      const appIdSvc = new ApplicationIdentityService(appIdStore);
      const { identity, clientSecret: secret1 } = await appIdSvc.create({
        name: "Billing Sync Worker",
        scopes: ["invoices:read", "invoices:write"],
        tenantId: "tenant-acme",
      });

      // Rotate once: both secret1 and secret2 work during grace window
      const { newClientSecret: secret2 } = await appIdSvc.rotateSecret(identity.clientId, 3600);
      assert.ok(await appIdSvc.authenticate(identity.clientId, secret1));
      assert.ok(await appIdSvc.authenticate(identity.clientId, secret2));

      // Second rotation refused with 409 until previous secret is revoked!
      await assert.rejects(appIdSvc.rotateSecret(identity.clientId, 3600), /previous secret is still active/);

      await appIdSvc.revokePreviousSecret(identity.clientId);
      assert.equal(await appIdSvc.authenticate(identity.clientId, secret1), undefined);
      assert.ok(await appIdSvc.authenticate(identity.clientId, secret2));

      // Post-Quantum Hybrid Passport Server
      const keys = new SigningKeyRing(SigningKeyPair.generate("Ed25519+ML-DSA-65", "pq-active"));
      const passport = new PassportServer({
        issuer: "https://auth.tarva.dev",
        keys,
        store: passportStore,
        appIdentities: appIdSvc,
      });

      // 1. M2M client_credentials grant
      const m2m = await passport.grantClientCredentials(identity.clientId, secret2, ["invoices:read"]);
      const verifiedM2m = await passport.verifyAccessToken(m2m.accessToken);
      assert.equal(verifiedM2m?.principal.kind, "application");
      assert.deepEqual(verifiedM2m?.principal.scopes, ["invoices:read"]);

      // 2. Authorization code + PKCE S256 + rotating refresh token + reuse attack detection
      const verifier = "pkce-super-secret-verifier-string-1234567890";
      const challenge = createHash("sha256").update(verifier).digest("base64url");
      const customer = {
        kind: "customer" as const,
        id: "cust_42",
        email: "ada@tarva.dev",
        scopes: ["orders:read", "orders:write"],
      };
      const code = await passport.createAuthorizationCode({
        clientId: "web-spa",
        redirectUri: "https://app.tarva.dev/callback",
        principal: customer,
        scopes: ["orders:read"],
        codeChallenge: challenge,
      });

      const tokens1 = await passport.exchangeAuthorizationCode({
        code,
        clientId: "web-spa",
        redirectUri: "https://app.tarva.dev/callback",
        codeVerifier: verifier,
      });
      const tokens2 = await passport.rotateRefreshToken(tokens1.refreshToken);
      assert.notEqual(tokens2.refreshToken, tokens1.refreshToken);

      // Replaying already-rotated refresh token revokes the entire family!
      await assert.rejects(passport.rotateRefreshToken(tokens1.refreshToken), /reuse detected/);
      await assert.rejects(passport.rotateRefreshToken(tokens2.refreshToken), /revoked/);

      // 3. Personal Access Tokens + HTTP guard + scope enforcement + Gate
      const pat = await passport.createPersonalAccessToken(customer, "CLI token", ["orders:read"]);
      const gate = new Gate().define("view-orders", (p) => p.kind === "customer");

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.get("/api/orders", async () => {
            await gate.authorize("view-orders");
            return TarvaResponse.json({ principal: Auth.require().id });
          }).middleware(passportGuard(passport), requireScopes("orders:read"));

          r.post("/api/orders", () => TarvaResponse.json({ ok: true })).middleware(
            passportGuard(passport),
            requireScopes("orders:write"),
          );
        })
        .build();

      const client = TestClient.of(app);
      (await client.getJson("/api/orders")).assertStatus(401);
      (
        await client.withHeader("Authorization", `Bearer ${pat.plainTextToken}`).getJson("/api/orders")
      )
        .assertOk()
        .assertJsonPath("principal", "cust_42");
      (
        await client.withHeader("Authorization", `Bearer ${pat.plainTextToken}`).postJson("/api/orders", {})
      ).assertStatus(403);

      await passport.revokePersonalAccessToken(pat.id);
      (
        await client.withHeader("Authorization", `Bearer ${pat.plainTextToken}`).getJson("/api/orders")
      ).assertStatus(401);
    } finally {
      await db.close();
    }
  });

  it("verifies Enterprise OIDC (Entra multi-tenant allowlist, RS256, OidcFake), Signed Webhooks, and TOTP 2FA", async () => {
    const clock = fixedClock("2026-12-14T15:00:00Z");

    // 1. Entra Multi-Tenant OIDC with RS256 static JWKS
    const rsa = generateKeyPairSync("rsa", { modulusLength: 2048 });
    const pubJwk = { ...(rsa.publicKey.export({ format: "jwk" }) as Record<string, unknown>), kid: "entra-1", alg: "RS256" };
    const entra = OidcProvider.entraMultiTenant({
      clientId: "tarva-b2b-client",
      redirectUri: "https://app.tarva.dev/oidc/callback",
      allowedTenantIds: ["tenant-allowed-1"],
      staticJwks: [pubJwk],
    });

    const signRs256Jwt = (claims: Record<string, unknown>): string => {
      const h = Buffer.from(JSON.stringify({ alg: "RS256", kid: "entra-1", typ: "JWT" })).toString("base64url");
      const p = Buffer.from(JSON.stringify(claims)).toString("base64url");
      const sig = createSign("RSA-SHA256").update(`${h}.${p}`).sign(rsa.privateKey).toString("base64url");
      return `${h}.${p}.${sig}`;
    };

    const exp = Math.floor(clock.now().getTime() / 1000) + 600;
    const validIdToken = signRs256Jwt({
      iss: "https://login.microsoftonline.com/tenant-allowed-1/v2.0",
      sub: "entra-user-99",
      aud: "tarva-b2b-client",
      tid: "tenant-allowed-1",
      email: "cfo@acme.com",
      roles: ["Finance.Admin"],
      nonce: "n-123",
      exp,
    });

    const badTenantToken = signRs256Jwt({
      iss: "https://login.microsoftonline.com/evil-tenant/v2.0",
      sub: "attacker",
      aud: "tarva-b2b-client",
      tid: "evil-tenant",
      nonce: "n-123",
      exp,
    });

    // 2. Signed Webhooks (HMAC dual-secret + ML-DSA-65 PQ) & TOTP 2FA
    const pqKey = SigningKeyPair.generate("Ed25519+ML-DSA-65", "wh-pq-1");
    const whKeys = new SigningKeyRing(pqKey);
    const db = await openSqlite(":memory:");
    const sessions = new DatabaseSessionStore(db);
    await sessions.ensureTable();
    const pwTokens = new DatabasePasswordTokenStore(db);
    await pwTokens.ensureTable();

    try {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withMiddleware((m) => {
          m.group("web", startSession({ store: sessions }));
        })
        .withRouting((r) => {
          r.post("/webhooks/hmac", () => TarvaResponse.json({ ok: true })).middleware(
            verifyWebhookSignature({ mode: "hmac", secret: "sec-new", previousSecret: "sec-old" }),
          );
          r.post("/webhooks/pq", () => TarvaResponse.json({ ok: true })).middleware(
            verifyWebhookSignature({ mode: "key", keys: whKeys }),
          );
          r.middleware("web").group((w) => {
            w.post("/2fa/confirm", () => {
              TwoFactor.markConfirmed();
              return TarvaResponse.json({ confirmed: true });
            });
            w.get("/admin/vault", () => TarvaResponse.json({ secret: "gold" })).middleware(
              requireTwoFactor(),
            );
          });
        })
        .build();

      await app.call(async () => {
        // PKCE S256 code_challenge on OidcProvider.beginAuthorization()
        const authStart = entra.beginAuthorization();
        const authUrl = new URL(authStart.url);
        const expectedChallenge = createHash("sha256")
          .update(authStart.codeVerifier)
          .digest("base64url");
        assert.equal(authUrl.searchParams.get("code_challenge"), expectedChallenge);
        assert.equal(authUrl.searchParams.get("code_challenge_method"), "S256");
        assert.equal(authUrl.searchParams.get("state"), authStart.state);
        assert.equal(authUrl.searchParams.get("nonce"), authStart.nonce);

        const workforce = entra.verifyIdToken(validIdToken, "n-123");
        assert.equal(workforce.kind, "workforce");
        assert.equal(workforce.tenantId, "tenant-allowed-1");
        assert.deepEqual(workforce.roles, ["Finance.Admin"]);

        assert.throws(() => entra.verifyIdToken(badTenantToken, "n-123"), /not authorized/);

        const fake = new OidcFake().registerCode("fake-code", workforce);
        assert.equal(fake.exchangeCode("fake-code").email, "cfo@acme.com");

        // TOTP RFC 6238
        const totpSecret = Totp.generateSecret();
        const code = Totp.codeAt(totpSecret, clock.now());
        assert.equal(code.length, 6);
        assert.equal(Totp.verify(totpSecret, code, clock.now()), true);
        assert.equal(Totp.verify(totpSecret, "000000", clock.now()), false);
        assert.ok(Totp.otpauthUri("Tarva", "cfo@acme.com", totpSecret).startsWith("otpauth://totp/"));
        assert.equal(Totp.generateRecoveryCodes(8).length, 8);

        // Single-use password reset token
        const resetToken = await pwTokens.create("cfo@acme.com");
        assert.equal(await pwTokens.consume("cfo@acme.com", resetToken), true);
        assert.equal(await pwTokens.consume("cfo@acme.com", resetToken), false);
      });

      const client = TestClient.of(app);
      const rawBody = new TextEncoder().encode(JSON.stringify({ event: "invoice.paid" }));

      // Old HMAC secret works during dual-secret rotation
      const oldHmacSig = WebhookSigner.signHmac("sec-old", rawBody, clock.now());
      (
        await client
          .withHeaders({ ...webhookSignatureToHeaders(oldHmacSig), "Content-Type": "application/json" })
          .send("POST", "/webhooks/hmac", rawBody)
      ).assertOk();

      // PQ Hybrid webhook verification
      const pqSig = WebhookSigner.signKey(pqKey, rawBody, clock.now());
      (
        await client
          .withHeaders({ ...webhookSignatureToHeaders(pqSig), "Content-Type": "application/json" })
          .send("POST", "/webhooks/pq", rawBody)
      ).assertOk();

      // Tampered PQ webhook rejected with 401
      (
        await client
          .withHeaders({ ...webhookSignatureToHeaders(pqSig), "Content-Type": "application/json" })
          .send("POST", "/webhooks/pq", new TextEncoder().encode('{"event":"tampered"}'))
      ).assertStatus(401);

      // 2FA middleware blocks before confirmation and passes after confirmation
      (await client.getJson("/admin/vault")).assertStatus(403);
      (await client.postJson("/2fa/confirm", {})).assertOk();
      (await client.getJson("/admin/vault")).assertOk().assertJsonPath("secret", "gold");
    } finally {
      await db.close();
    }
  });

  it("enforces CSRF exceptPaths segment boundaries, Sec-Fetch-Site, XSRF-TOKEN cookie, and token sources", async () => {
    const db = await openSqlite(":memory:");
    try {
      const store = new DatabaseSessionStore(db);
      await store.ensureTable();

      const buildApp = (allowSameSite = false) =>
        Application.configure(Env.of({ APP_ENV: "testing" }))
          .withMiddleware((m) => {
            m.group(
              "web",
              startSession({ store }),
              preventRequestForgery({
                exceptPaths: ["/webhook", "callbacks/*"],
                allowSameSite,
              }),
            );
          })
          .withRouting((r) => {
            r.middleware("web").group((w) => {
              w.get("/token", () => TarvaResponse.json({ token: Session.current().csrfToken }));
              w.post("/submit", () => TarvaResponse.json({ ok: true }));
              w.post("/webhook", () => TarvaResponse.json({ hook: "root" }));
              w.post("/webhook/stripe", () => TarvaResponse.json({ hook: "stripe" }));
              w.post("/webhook-admin", () => TarvaResponse.json({ hook: "admin" }));
              w.post("/callbacks/oauth", () => TarvaResponse.json({ cb: "oauth" }));
              w.post("/callbacks-evil", () => TarvaResponse.json({ cb: "evil" }));
            });
          })
          .build();

      const client = TestClient.of(buildApp(false));
      const tokenRes = await client.getJson("/token");
      tokenRes.assertOk();
      const { token } = tokenRes.json<{ token: string }>();

      // Response emits XSRF-TOKEN cookie with HttpOnly=false
      const setCookies = tokenRes.headersAll("set-cookie");
      const xsrfHeader = setCookies.find((c) => c.startsWith("XSRF-TOKEN="));
      assert.ok(xsrfHeader, "Expected XSRF-TOKEN Set-Cookie header");
      assert.ok(xsrfHeader.includes(`XSRF-TOKEN=${token}`));
      assert.ok(!/;\s*HttpOnly/i.test(xsrfHeader), "XSRF-TOKEN cookie must have HttpOnly=false");

      // exceptPaths: /webhook and /webhook/stripe are exempted, /webhook-admin is NOT!
      (await client.postJson("/webhook", {})).assertOk();
      (await client.postJson("/webhook/stripe", {})).assertOk();
      (await client.postJson("/webhook-admin", {}))
        .assertStatus(419)
        .assertHeader("X-CSRF-Error", "token-mismatch");

      // Glob pattern callbacks/* exempts /callbacks/oauth but NOT /callbacks-evil
      (await client.postJson("/callbacks/oauth", {})).assertOk();
      (await client.postJson("/callbacks-evil", {})).assertStatus(419);

      // Token sources: _token form field, X-CSRF-TOKEN, and X-XSRF-TOKEN
      (
        await client
          .withHeader("Content-Type", "application/x-www-form-urlencoded")
          .send("POST", "/submit", new TextEncoder().encode(`_token=${encodeURIComponent(token)}`))
      ).assertOk();
      (await client.withHeader("X-CSRF-TOKEN", token).postJson("/submit", {})).assertOk();
      (await client.withHeader("X-XSRF-TOKEN", token).postJson("/submit", {})).assertOk();

      // Sec-Fetch-Site handling: same-origin accepted, cross-site & same-site rejected by default
      (await client.withHeader("Sec-Fetch-Site", "same-origin").postJson("/submit", {})).assertOk();
      (await client.withHeader("Sec-Fetch-Site", "cross-site").postJson("/submit", {}))
        .assertStatus(419)
        .assertHeader("X-CSRF-Error", "token-mismatch");
      (await client.withHeader("Sec-Fetch-Site", "same-site").postJson("/submit", {}))
        .assertStatus(419);

      // When allowSameSite: true, Sec-Fetch-Site: same-site is accepted
      const sameSiteClient = TestClient.of(buildApp(true));
      (await sameSiteClient.getJson("/token")).assertOk();
      (await sameSiteClient.withHeader("Sec-Fetch-Site", "same-site").postJson("/submit", {})).assertOk();
      (await sameSiteClient.withHeader("Sec-Fetch-Site", "cross-site").postJson("/submit", {}))
        .assertStatus(419);
    } finally {
      await db.close();
    }
  });

  it("registerWebDefaults wires start_session, csrf, and the 'web' group without circular deps", async () => {
    const store = new MemorySessionStore();
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => {
        registerWebDefaults(m, { session: { store } });
      })
      .withRouting((r) => {
        r.middleware("web").group((w) => {
          w.get("/form", () => TarvaResponse.json({ token: Session.current().csrfToken }));
          w.post("/form", () => TarvaResponse.json({ ok: true }));
          w.post("/hook", () => TarvaResponse.json({ ok: true })).withoutMiddleware("csrf");
        });
      })
      .build();

    const client = TestClient.of(app);
    const { token } = (await client.getJson("/form")).assertOk().json<{ token: string }>();
    (await client.postJson("/form", {})).assertStatus(419);
    (await client.withHeader("X-CSRF-TOKEN", token).postJson("/form", {})).assertOk();
    (await client.postJson("/hook", {})).assertOk();

    await app.close();
  });
});
