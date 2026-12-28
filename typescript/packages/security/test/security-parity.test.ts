import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import {
  Application,
  Config,
  Cookie,
  Env,
  FakeResponse,
  HttpFake,
  MutableClock,
  TarvaRequest,
  TarvaResponse,
  UploadedFile,
  ValidationException,
  encodeMultipartFormData,
} from "@tarvajs/core";
import { openSqlite } from "@tarvajs/runtime";
import {
  AuthSession,
  CookieCipher,
  CookieSessionStore,
  DatabasePasswordTokenStore,
  DatabaseSessionStore,
  EmailVerification,
  Encrypter,
  FileRules,
  FileSessionStore,
  GenericOAuthProvider,
  GitHubProvider,
  GoogleProvider,
  MemoryPasswordTokenStore,
  MemorySessionStore,
  OAuthException,
  OAuthFake,
  OAuthManager,
  PasswordBroker,
  Rules,
  Session,
  defineFormRequest,
  encryptCookies,
  requireVerifiedEmail,
  startSession,
  validate,
  validateAsync,
  type CustomerPrincipal,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/security — Cookies, Sessions, Auth, Password Reset, Email Verification, Social OAuth & Validation Parity", () => {
  describe("encryptCookies & CookieCipher (anti-cookie-swapping)", () => {
    it("encrypts outgoing cookies, decrypts incoming cookies, honors except, and blocks cookie swapping & tampering", async () => {
      const oldKey = Encrypter.generateKey();
      const newKey = Encrypter.generateKey();
      const enc = new Encrypter(newKey, [oldKey]);
      const oldEnc = new Encrypter(oldKey);

      // Direct CookieCipher anti-swapping + key rotation
      const ctA = CookieCipher.encrypt(oldEnc, "cookie_a", "secret-val");
      assert.equal(CookieCipher.decrypt(enc, "cookie_a", ctA), "secret-val");
      assert.equal(CookieCipher.decrypt(enc, "cookie_b", ctA), undefined);
      assert.equal(CookieCipher.decrypt(enc, "cookie_a", `${ctA}tampered`), undefined);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => m.append(encryptCookies(enc, { except: ["theme"] })))
        .withRouting((r) => {
          r.get("/set", () =>
            TarvaResponse.text("ok")
              .withCookie(Cookie.of("a", "alice", 3600))
              .withCookie(Cookie.of("b", "bob", 3600))
              .withCookie(Cookie.of("theme", "dark", 3600))
              .withCookie(Cookie.forget("expired_one")),
          );
          r.get("/read", (req) =>
            TarvaResponse.json({
              a: req.cookie("a") ?? null,
              b: req.cookie("b") ?? null,
              theme: req.cookie("theme") ?? null,
            }),
          );
        })
        .build();

      const client = TestClient.of(app);
      const setRes = await client.get("/set");
      const setCookies = setRes.headersAll("set-cookie");
      const rawA = setCookies.find((c) => c.startsWith("a="))!.split(";")[0]!.slice(2);
      const rawTheme = setCookies.find((c) => c.startsWith("theme="))!.split(";")[0]!.slice(6);
      const rawExpired = setCookies.find((c) => c.startsWith("expired_one="))!;

      assert.notEqual(rawA, "alice");
      assert.equal(rawTheme, "dark");
      assert.match(rawExpired, /^expired_one=;/);

      // Normal browser round-trip decrypts a & b and preserves plaintext theme
      (await client.getJson("/read")).assertExactJson({ a: "alice", b: "bob", theme: "dark" });

      // Cookie swapping attack: replay cookie `a`'s valid ciphertext under cookie name `b`
      (
        await client.newBrowser().withCookie("b", rawA).withCookie("theme", "light").getJson("/read")
      ).assertExactJson({ a: null, b: null, theme: "light" });
    });
  });

  describe("FileSessionStore, CookieSessionStore, Session enhancements, encryption & lottery GC", () => {
    it("supports FileSessionStore atomic writes, TTL expiry, destroyOthers, and lottery GC", async () => {
      const dir = await mkdtemp(path.join(os.tmpdir(), "tarva-sess-"));
      try {
        const clock = new MutableClock(new Date("2026-12-16T00:00:00.000Z"));
        const store = new FileSessionStore(dir);
        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withClock(clock)
          .withMiddleware((m) =>
            m.append(startSession({ store, ttlSeconds: 60, lottery: [1, 1] })),
          )
          .withRouting((r) => {
            r.post("/login/{uid}", (req) => {
              const s = Session.current();
              s.put("_user_id", req.param("uid"));
              s.put("profile.name", "Ada");
              s.put("profile.role", "admin");
              return TarvaResponse.json({ sid: s.id });
            });
            r.get("/me", () => {
              const s = Session.current();
              return TarvaResponse.json({
                uid: s.get("_user_id") ?? null,
                name: s.get("profile.name") ?? null,
                hasRole: s.has("profile.role"),
              });
            });
            r.post("/destroy-others", async () => {
              const removed = await Session.current().destroyOthers();
              return TarvaResponse.json({ removed });
            });
            r.post("/dot-ops", () => {
              const s = Session.current();
              s.put("nested.a.b", 42);
              const pulled = s.pull<number>("nested.a.b");
              const afterPull = s.get("nested.a.b", "gone");
              s.put("nested.keep", "yes");
              s.forget("nested.keep");
              return TarvaResponse.json({
                pulled,
                afterPull,
                forgotten: s.get("nested.keep") ?? null,
              });
            });
          })
          .build();

        const browser1 = TestClient.of(app);
        const browser2 = TestClient.of(app);
        const otherUser = TestClient.of(app);

        await browser1.post("/login/u1");
        await browser2.post("/login/u1");
        await otherUser.post("/login/u2");

        (await browser1.getJson("/me")).assertExactJson({
          uid: "u1",
          name: "Ada",
          hasRole: true,
        });

        // Dot notation pull & forget
        (await browser1.postJson("/dot-ops", {})).assertExactJson({
          pulled: 42,
          afterPull: "gone",
          forgotten: null,
        });

        // destroyOthers removes browser2 for u1, leaves browser1 & otherUser intact
        (await browser1.postJson("/destroy-others", {})).assertExactJson({ removed: 1 });
        (await browser2.getJson("/me")).assertExactJson({ uid: null, name: null, hasRole: false });
        (await otherUser.getJson("/me")).assertExactJson({ uid: "u2", name: "Ada", hasRole: true });

        // TTL expiry + lottery GC [1, 1]
        clock.travel(120_000);
        const fresh = TestClient.of(app);
        (await fresh.getJson("/me")).assertExactJson({ uid: null, name: null, hasRole: false });
        (await browser1.getJson("/me")).assertExactJson({ uid: null, name: null, hasRole: false });
      } finally {
        await rm(dir, { recursive: true, force: true });
      }
    });

    it("supports CookieSessionStore with encrypted cookie payload and strict 4 KB limit check", async () => {
      const enc = new Encrypter(Encrypter.generateKey());
      const store = new CookieSessionStore(enc);

      // Direct 4 KB overflow check
      assert.throws(
        () =>
          store.encode(
            "sid-big",
            { values: { blob: "x".repeat(4500) }, flash: {}, csrfToken: "tok" },
            3600,
          ),
        /exceeds maximum size of 4096 bytes/,
      );

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => m.append(startSession({ store })))
        .withRouting((r) => {
          r.post("/set", () => {
            Session.current().put("cart.count", 3);
            return TarvaResponse.text("ok");
          });
          r.get("/get", () =>
            TarvaResponse.json({ count: Session.current().get("cart.count") ?? 0 }),
          );
        })
        .build();

      const client = TestClient.of(app);
      await client.post("/set");
      (await client.getJson("/get")).assertExactJson({ count: 3 });

      // Tampered cookie is ignored -> fresh session
      (
        await client.newBrowser().withCookie("tarva_session", "not-valid-cipher").getJson("/get")
      ).assertExactJson({ count: 0 });
    });

    it("supports reflash(), keep(...keys), SESSION_ENCRYPT at rest, and DatabaseSessionStore destroyOthers", async () => {
      const enc = new Encrypter(Encrypter.generateKey());
      const memStore = new MemorySessionStore();
      let capturedSid = "";

      const app = Application.configure(Env.of({ APP_ENV: "testing", SESSION_ENCRYPT: "true" }))
        .withMiddleware((m) => m.append(startSession({ store: memStore, encrypter: enc })))
        .withRouting((r) => {
          r.post("/flash", () => {
            const s = Session.current();
            capturedSid = s.id;
            s.put("secret", "classified-value");
            s.flash("notice", "Saved!");
            s.flash("extra", "KeepMeNot");
            return TarvaResponse.text("ok");
          });
          r.get("/reflash", () => {
            const s = Session.current();
            const notice = s.get("notice") ?? null;
            const extra = s.get("extra") ?? null;
            s.reflash();
            return TarvaResponse.json({ notice, extra });
          });
          r.get("/keep-only-notice", () => {
            const s = Session.current();
            const notice = s.get("notice") ?? null;
            const extra = s.get("extra") ?? null;
            s.keep("notice");
            return TarvaResponse.json({ notice, extra });
          });
          r.get("/read", () => {
            const s = Session.current();
            return TarvaResponse.json({
              secret: s.get("secret") ?? null,
              notice: s.get("notice") ?? null,
              extra: s.get("extra") ?? null,
            });
          });
        })
        .build();

      const client = TestClient.of(app);
      await client.post("/flash");

      // Inspect raw store: plaintext "classified-value" MUST NOT appear at rest!
      const rawStored = await memStore.read(capturedSid);
      assert.ok(rawStored);
      assert.equal(JSON.stringify(rawStored).includes("classified-value"), false);

      // Reflash keeps both flash keys for one more request
      (await client.getJson("/reflash")).assertExactJson({ notice: "Saved!", extra: "KeepMeNot" });
      // keep("notice") retains only "notice"
      (await client.getJson("/keep-only-notice")).assertExactJson({
        notice: "Saved!",
        extra: "KeepMeNot",
      });
      (await client.getJson("/read")).assertExactJson({
        secret: "classified-value",
        notice: "Saved!",
        extra: null,
      });

      // DatabaseSessionStore destroyOthers & gc
      const db = await openSqlite(":memory:");
      try {
        const dbStore = new DatabaseSessionStore(db);
        await dbStore.ensureTable();
        await dbStore.write("s1", { values: { _user_id: "u1" }, flash: {}, csrfToken: "c1" }, 3600);
        await dbStore.write("s2", { values: { _user_id: "u1" }, flash: {}, csrfToken: "c2" }, 3600);
        await dbStore.write("s3", { values: { _user_id: "u2" }, flash: {}, csrfToken: "c3" }, 3600);
        const removed = await dbStore.destroyOthers("s1", "u1");
        assert.equal(removed, 1);
        assert.ok(await dbStore.read("s1"));
        assert.equal(await dbStore.read("s2"), undefined);
        assert.ok(await dbStore.read("s3"));
      } finally {
        await db.close();
      }
    });
  });

  describe("AuthSession remember_web cookie support", () => {
    it("sets remember_web cookie on login({ remember: true }), auto-logs in across sessions, and rotates/invalidates on logout", async () => {
      const store = new MemorySessionStore();
      const user: CustomerPrincipal = {
        kind: "customer",
        id: "cust_42",
        email: "ada@tarva.dev",
        name: "Ada",
        scopes: ["read"],
      };
      const auth = new AuthSession<CustomerPrincipal>({
        retrieveById: (id) => (id === user.id ? user : undefined),
      });

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => m.append(startSession({ store })))
        .withRouting((r) => {
          r.post("/login", async () => {
            await auth.login(user, { remember: true });
            return TarvaResponse.json({ ok: true });
          });
          r.get("/me", async () => {
            const u = await auth.user();
            return TarvaResponse.json({
              id: u?.id ?? null,
              viaRemember: auth.viaRemember(),
            });
          });
          r.post("/logout", async () => {
            await auth.logout();
            return TarvaResponse.json({ ok: true });
          });
        })
        .build();

      const browser1 = TestClient.of(app);
      const loginRes = await browser1.postJson("/login", {});
      loginRes.assertCookie("remember_web");

      const rememberHeader = loginRes
        .headersAll("set-cookie")
        .find((c) => c.startsWith("remember_web="))!;
      const rememberValue = rememberHeader.split(";")[0]!.slice("remember_web=".length);

      // Fresh browser with ONLY remember_web cookie (no tarva_session) auto-logs in!
      const browser2 = TestClient.of(app).withCookie("remember_web", rememberValue);
      (await browser2.getJson("/me")).assertExactJson({ id: "cust_42", viaRemember: true });

      // Logout rotates/revokes remember token & expires remember_web cookie
      const logoutRes = await browser1.postJson("/logout", {});
      logoutRes.assertCookieMissing("remember_web");

      // Replaying the old remember_web cookie now fails!
      const replayBrowser = TestClient.of(app).withCookie("remember_web", rememberValue);
      (await replayBrowser.getJson("/me")).assertExactJson({ id: null, viaRemember: false });
    });
  });

  describe("PasswordBroker (MemoryPasswordTokenStore & DatabasePasswordTokenStore)", () => {
    it("creates, expires, and consumes single-use reset tokens on memory and SQLite stores", async () => {
      const clock = new MutableClock(new Date("2026-12-16T10:00:00.000Z"));
      const app = Application.configure(Env.of({ APP_ENV: "testing" })).withClock(clock).build();

      const users = new Map<string, { email: string; password: string }>([
        ["ada@tarva.dev", { email: "ada@tarva.dev", password: "old" }],
      ]);
      const sent: Array<{ email: string; token: string }> = [];

      await app.call(async () => {
        const memStore = new MemoryPasswordTokenStore();
        const broker = new PasswordBroker({
          store: memStore,
          ttlSeconds: 300,
          findUserByEmail: (email) => users.get(email),
          sendResetLink: (_user, token, email) => {
            sent.push({ email, token });
          },
          resetPassword: (user, newPw) => {
            user.password = newPw;
          },
        });

        const unknown = await broker.sendResetLink("nobody@tarva.dev");
        assert.equal(unknown.status, PasswordBroker.INVALID_USER);

        const link = await broker.sendResetLink("ADA@tarva.dev");
        assert.equal(link.status, PasswordBroker.RESET_LINK_SENT);
        assert.ok(link.token);
        assert.equal(sent.length, 1);
        assert.equal(await broker.tokenExists("ada@tarva.dev", link.token), true);

        // Wrong token fails
        assert.equal(
          await broker.reset({ email: "ada@tarva.dev", token: "wrong", password: "new" }),
          PasswordBroker.INVALID_TOKEN,
        );

        // Valid token resets password and is single-use
        assert.equal(
          await broker.reset({ email: "ada@tarva.dev", token: link.token, password: "new-secret" }),
          PasswordBroker.PASSWORD_RESET,
        );
        assert.equal(users.get("ada@tarva.dev")!.password, "new-secret");
        assert.equal(
          await broker.reset({ email: "ada@tarva.dev", token: link.token, password: "again" }),
          PasswordBroker.INVALID_TOKEN,
        );

        // Expiry check
        const expiring = await broker.sendResetLink("ada@tarva.dev");
        clock.travel(301_000);
        assert.equal(
          await broker.reset({
            email: "ada@tarva.dev",
            token: expiring.token!,
            password: "too-late",
          }),
          PasswordBroker.INVALID_TOKEN,
        );

        // SQLite DatabasePasswordTokenStore with PasswordBroker
        const db = await openSqlite(":memory:");
        try {
          const dbStore = new DatabasePasswordTokenStore(db);
          await dbStore.ensureTable();
          const dbBroker = new PasswordBroker({
            store: dbStore,
            findUserByEmail: (email) => users.get(email),
            resetPassword: (user, newPw) => {
              user.password = newPw;
            },
          });
          const res = await dbBroker.sendResetLink("ada@tarva.dev");
          assert.equal(await dbBroker.tokenExists("ada@tarva.dev", res.token!), true);
          assert.equal(
            await dbBroker.reset({ email: "ada@tarva.dev", token: res.token!, password: "db-pw" }),
            PasswordBroker.PASSWORD_RESET,
          );
          assert.equal(users.get("ada@tarva.dev")!.password, "db-pw");
        } finally {
          await db.close();
        }
      });
    });
  });

  describe("EmailVerification & requireVerifiedEmail", () => {
    it("generates & verifies signed verification URLs with expiry and enforces requireVerifiedEmail middleware", async () => {
      const clock = new MutableClock(new Date("2026-12-16T12:00:00.000Z"));
      const verifier = new EmailVerification({ secret: "verify-secret-key", ttlSeconds: 600 });

      const verifiedUser = {
        kind: "customer" as const,
        id: "u_1",
        email: "verified@tarva.dev",
        scopes: [],
        emailVerified: true,
      };
      const unverifiedUser = {
        kind: "customer" as const,
        id: "u_2",
        email: "unverified@tarva.dev",
        scopes: [],
        emailVerified: false,
      };

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withRouting((r) => {
          r.get("/email/verify/{id}/{hash}", (req) => {
            verifier.assertValidRequest(req, "u_2", "unverified@tarva.dev");
            return TarvaResponse.json({ verified: true });
          });
          r.get("/secret", () => TarvaResponse.json({ ok: true })).middleware(
            requireVerifiedEmail({ redirectTo: "/verify-notice" }),
          );
        })
        .build();

      let signedUrl = "";
      app.call(() => {
        signedUrl = verifier.generateUrl("u_2", "UNVERIFIED@tarva.dev");
        assert.equal(verifier.verifyUrl(signedUrl, "u_2", "unverified@tarva.dev"), true);
        assert.equal(verifier.verifyUrl(signedUrl, "u_2", "other@tarva.dev"), false);
        assert.equal(verifier.verifyUrl(signedUrl, "u_999", "unverified@tarva.dev"), false);
      });

      const client = TestClient.of(app);
      (await client.getJson(signedUrl)).assertOk().assertExactJson({ verified: true });

      // Tampered link -> 403
      (await client.getJson(`${signedUrl}x`)).assertForbidden();

      // Expired link -> 403
      clock.travel(601_000);
      (await client.getJson(signedUrl)).assertForbidden();

      // requireVerifiedEmail middleware
      (await client.getJson("/secret")).assertUnauthorized();
      (await client.actingAs(unverifiedUser).getJson("/secret")).assertForbidden();
      (await client.actingAs(unverifiedUser).get("/secret")).assertRedirect("/verify-notice");
      (await client.actingAs(verifiedUser).getJson("/secret"))
        .assertOk()
        .assertExactJson({ ok: true });
    });
  });

  describe("Social OAuth email addresses", () => {
    const config = { clientId: "a", clientSecret: "b", redirectUri: "https://x/cb" };
    const listed = (email: string, primary: boolean, verified: boolean) => ({ email, primary, verified });

    async function emailOf(provider: GitHubProvider | GoogleProvider | GenericOAuthProvider, replies: Record<string, FakeResponse>) {
      const app = Application.configure(Env.of({ APP_ENV: "testing" })).build();
      const fake = HttpFake.on(app);
      for (const [url, reply] of Object.entries(replies)) fake.respond(url, reply);
      return await app.call(() => provider.userFromToken("t"));
    }

    it("gives Google's and a generic provider's address only when it is verified", async () => {
      const generic = new GenericOAuthProvider({
        name: "idp",
        config,
        authorizationEndpoint: "https://idp.test/a",
        tokenEndpoint: "https://idp.test/t",
        userInfoEndpoint: "https://idp.test/me",
      });
      for (const [provider, url] of [
        [new GoogleProvider(config), "https://openidconnect.googleapis.com/v1/userinfo"],
        [generic, "https://idp.test/me"],
      ] as const) {
        for (const [claim, expected] of [
          [{ email_verified: true }, "ada@example.com"],
          [{ email_verified: "true" }, "ada@example.com"],
          [{ email_verified: false }, undefined],
          [{ email_verified: "false" }, undefined],
          [{}, undefined],
        ] as const) {
          const user = await emailOf(provider, {
            [url]: FakeResponse.json({ sub: "1", email: "ada@example.com", ...claim }),
          });
          assert.equal(user.email, expected);
          assert.equal(user.raw["email"], "ada@example.com");
        }
      }
    });

    it("gives GitHub's address only when GitHub lists it as verified", async () => {
      for (const [shown, emails, expected] of [
        ["public@example.com", [listed("main@example.com", true, true), listed("public@example.com", false, true)], "public@example.com"],
        ["public@example.com", [listed("main@example.com", true, true), listed("public@example.com", false, false)], "main@example.com"],
        [null, [listed("old@example.com", false, true), listed("main@example.com", true, true)], "main@example.com"],
        [null, [listed("claimed@example.com", true, false)], undefined],
        [null, [listed("claimed@example.com", true, false), listed("old@example.com", false, true)], undefined],
        ["public@example.com", { message: "Not Found" }, undefined],
      ] as const) {
        const user = await emailOf(new GitHubProvider(config), {
          "https://api.github.com/user": FakeResponse.json({ id: 7, login: "ada", email: shown }),
          "https://api.github.com/user/emails": FakeResponse.json(emails),
        });
        assert.equal(user.email, expected);
        assert.equal(user.raw["email"], shown);
      }
    });
  });

  describe("Social OAuth (OAuthManager, GitHubProvider, GoogleProvider, GenericOAuthProvider, OAuthFake)", () => {
    it("enforces state + PKCE S256 in session, supports stateless() and provider HTTP exchange via HttpFake, and zero-network OAuthFake", async () => {
      const store = new MemorySessionStore();
      const clock = new MutableClock(new Date("2026-12-16T15:00:00.000Z"));
      const oauth = OAuthManager.fromConfig(
        new Config(
          Env.of({
            GITHUB_CLIENT_ID: "gh-id",
            GITHUB_CLIENT_SECRET: "gh-secret",
            GITHUB_REDIRECT_URI: "https://app.test/auth/github/callback",
            GOOGLE_CLIENT_ID: "g-id",
            GOOGLE_CLIENT_SECRET: "g-secret",
            GOOGLE_REDIRECT_URI: "https://app.test/auth/google/callback",
          }),
        ),
      );
      oauth.register(
        new GenericOAuthProvider({
          name: "gitlab",
          config: {
            clientId: "gl-id",
            clientSecret: "gl-secret",
            redirectUri: "https://app.test/auth/gitlab/callback",
          },
          authorizationEndpoint: "https://gitlab.example/oauth/authorize",
          tokenEndpoint: "https://gitlab.example/oauth/token",
          userInfoEndpoint: "https://gitlab.example/oauth/userinfo",
          defaultScopes: ["read_user"],
        }),
      );

      // Verify GitHub & Google provider classes directly
      assert.equal(
        new GitHubProvider({ clientId: "a", clientSecret: "b", redirectUri: "https://x/cb" }).name,
        "github",
      );
      assert.equal(
        new GoogleProvider({ clientId: "a", clientSecret: "b", redirectUri: "https://x/cb" }).name,
        "google",
      );

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withServices(OAuthManager.KEY, () => oauth)
        .withMiddleware((m) => m.append(startSession({ store })))
        .withRouting((r) => {
          r.get("/auth/{provider}/redirect", (req) =>
            oauth.driver(req.param("provider")).scopes("repo").with({ prompt: "consent" }).redirect(),
          );
          r.get("/auth/{provider}/callback", async (req) => {
            const u = await oauth.driver(req.param("provider")).user(req);
            return TarvaResponse.json(u);
          });
          r.get("/auth/{provider}/stateless", async (req) => {
            const u = await oauth.driver(req.param("provider")).stateless().user(req);
            return TarvaResponse.json(u);
          });
        })
        .build();

      let seenCodeVerifier = "";
      HttpFake.on(app)
        .respond(
          "https://github.com/login/oauth/access_token",
          HttpFake.callback((req) => {
            const params = new URLSearchParams(req.text());
            seenCodeVerifier = params.get("code_verifier") ?? "";
            return FakeResponse.json({
              access_token: "gho_123",
              refresh_token: "ghr_456",
              expires_in: 3600,
            });
          }),
        )
        .respond(
          "https://api.github.com/user",
          FakeResponse.json({
            id: 77,
            login: "octocat",
            name: "The Octocat",
            email: "octo@github.com",
            avatar_url: "https://avatars.test/octo.png",
          }),
        )
        .respond(
          "https://api.github.com/user/emails",
          FakeResponse.json([{ email: "octo@github.com", primary: true, verified: true }]),
        )
        .respond(
          "https://oauth2.googleapis.com/token",
          FakeResponse.json({ access_token: "ya29.abc" }),
        )
        .respond(
          "https://openidconnect.googleapis.com/v1/userinfo",
          FakeResponse.json({
            sub: "google-99",
            name: "Ada Lovelace",
            email: "ada@gmail.com",
            email_verified: true,
            picture: "https://lh3.test/ada.png",
          }),
        );

      const client = TestClient.of(app);

      // 1. Redirect generates state + PKCE S256 challenge and stores state + verifier in session
      const redir = await client.get("/auth/github/redirect");
      redir.assertRedirect();
      const authUrl = new URL(redir.header("location")!);
      assert.equal(authUrl.origin, "https://github.com");
      const state = authUrl.searchParams.get("state")!;
      assert.ok(state.length >= 20);
      assert.equal(authUrl.searchParams.get("code_challenge_method"), "S256");
      assert.ok(authUrl.searchParams.get("code_challenge"));
      assert.equal(authUrl.searchParams.get("prompt"), "consent");
      assert.ok(authUrl.searchParams.get("scope")!.includes("repo"));

      // 2. Callback with wrong state is rejected
      (await client.getJson(`/auth/github/callback?code=abc&state=wrong-state`)).assertStatus(400);

      // 3. Callback with valid state exchanges code + PKCE verifier
      const cb = await client.getJson(`/auth/github/callback?code=good-code&state=${state}`);
      cb.assertOk();
      assert.ok(seenCodeVerifier.length >= 32);
      cb.assertJson((j) =>
        j
          .where("id", "77")
          .where("nickname", "octocat")
          .where("email", "octo@github.com")
          .where("token", "gho_123")
          .where("refreshToken", "ghr_456")
          .etc(),
      );

      // 4. Replaying the same state fails (single-use)
      (await client.getJson(`/auth/github/callback?code=good-code&state=${state}`)).assertStatus(400);

      // 5. Stateless callback works without session state
      const stateless = await client
        .newBrowser()
        .getJson("/auth/google/stateless?code=google-code");
      stateless.assertOk();
      stateless.assertJson((j) =>
        j.where("id", "google-99").where("email", "ada@gmail.com").where("token", "ya29.abc").etc(),
      );

      // 6. OAuthFake zero-network testing (even for an unconfigured provider!)
      const fake = OAuthFake.on(app).user("discord", {
        id: "disc_1",
        nickname: "ada",
        name: "Ada",
        email: "ada@discord.test",
        token: "fake-tok",
        raw: { id: "disc_1" },
      });
      try {
        const fakedCb = await client.getJson("/auth/discord/callback");
        fakedCb.assertOk();
        fakedCb.assertJsonPath("id", "disc_1");
        fakedCb.assertJsonPath("email", "ada@discord.test");
      } finally {
        fake.close();
      }
      assert.throws(() => oauth.driver("discord"), OAuthException);
    });
  });

  describe("Validation rules & FileRules parity", () => {
    it("enforces prohibitedIf/Unless, excludeIf/Unless, requiredKeys, allowedKeys, dateFormat, urlSchemes, sometimes, and FileRules", async () => {
      // prohibitedIf & prohibitedUnless
      assert.throws(
        () =>
          validate(
            { type: "free", coupon: "SAVE10" },
            {
              type: Rules.string(),
              coupon: Rules.prohibitedIf("type", "free", Rules.string()),
            },
          ),
        ValidationException,
      );
      const okProhIf = validate(
        { type: "paid", coupon: "SAVE10" },
        {
          type: Rules.string(),
          coupon: Rules.prohibitedIf("type", "free", Rules.string()),
        },
      );
      assert.equal(okProhIf.coupon, "SAVE10");

      assert.throws(
        () =>
          validate(
            { role: "guest", adminCode: "1234" },
            {
              role: Rules.string(),
              adminCode: Rules.prohibitedUnless("role", "admin", Rules.string()),
            },
          ),
        ValidationException,
      );

      // excludeIf & excludeUnless omit excluded keys from output and skip inner rule
      const exIf = validate(
        { isDraft: true, publishedAt: "not-a-date" },
        {
          isDraft: Rules.boolean(),
          publishedAt: Rules.excludeIf("isDraft", true, Rules.dateFormat("YYYY-MM-DD")),
        },
      );
      assert.deepEqual(exIf, { isDraft: true });
      assert.equal("publishedAt" in exIf, false);

      const exUnless = validate(
        { mode: "basic", advanced: "ignored" },
        {
          mode: Rules.string(),
          advanced: Rules.excludeUnless("mode", "pro", Rules.string({ min: 20 })),
        },
      );
      assert.deepEqual(exUnless, { mode: "basic" });
      assert.equal("advanced" in exUnless, false);

      // requiredKeys & allowedKeys
      const objOk = validate(
        { meta: { id: 1, name: "a" } },
        {
          meta: Rules.requiredKeys(["id", "name"]),
        },
      );
      assert.deepEqual(objOk.meta, { id: 1, name: "a" });
      assert.throws(
        () => validate({ meta: { id: 1 } }, { meta: Rules.requiredKeys(["id", "name"]) }),
        ValidationException,
      );
      assert.throws(
        () =>
          validate(
            { meta: { id: 1, evil: true } },
            { meta: Rules.allowedKeys(["id", "name"]) },
          ),
        ValidationException,
      );

      // dateFormat (calendar-accurate + ISO and PHP tokens)
      assert.equal(
        validate({ d: "2024-02-29" }, { d: Rules.dateFormat("YYYY-MM-DD") }).d,
        "2024-02-29",
      );
      assert.equal(
        validate({ d: "2026-12-16 09:30:00" }, { d: Rules.dateFormat("Y-m-d H:i:s") }).d,
        "2026-12-16 09:30:00",
      );
      assert.throws(
        () => validate({ d: "2026-02-29" }, { d: Rules.dateFormat("YYYY-MM-DD") }),
        ValidationException,
      );
      assert.throws(
        () => validate({ d: "2026-13-01" }, { d: Rules.dateFormat("YYYY-MM-DD") }),
        ValidationException,
      );

      // urlSchemes
      assert.equal(
        validate({ link: "https://tarva.dev" }, { link: Rules.urlSchemes(["https"]) }).link,
        "https://tarva.dev",
      );
      assert.throws(
        () => validate({ link: "http://tarva.dev" }, { link: Rules.urlSchemes(["https"]) }),
        ValidationException,
      );

      // sometimes: absent key is skipped & omitted; present invalid key fails
      const absentSometimes = validate(
        { name: "Ada" },
        { name: Rules.string(), nickname: Rules.sometimes(Rules.string({ min: 3 })) },
      );
      assert.deepEqual(absentSometimes, { name: "Ada" });
      assert.equal("nickname" in absentSometimes, false);
      assert.throws(
        () =>
          validate(
            { name: "Ada", nickname: "x" },
            { name: Rules.string(), nickname: Rules.sometimes(Rules.string({ min: 3 })) },
          ),
        ValidationException,
      );

      // FileRules + defineFormRequest multipart integration
      const img = UploadedFile.fakeImage("pic.png", 32, 32);
      const pdf = UploadedFile.fake("doc.pdf", 2048);
      const fakeImg = UploadedFile.fake("fake.png", "plain text", "image/png");

      const validatedFiles = await validateAsync(
        { avatar: img, doc: pdf },
        {
          avatar: Rules.pipe<UploadedFile>(
            FileRules.file(),
            FileRules.image(),
            FileRules.mimes(["png", "jpeg"]),
            FileRules.maxKb(50),
            FileRules.minBytes(16),
          ),
          doc: Rules.pipe<UploadedFile>(
            FileRules.mimes(["application/pdf"]),
            FileRules.minKb(1),
            FileRules.maxBytes(4096),
          ),
        },
      );
      assert.equal(validatedFiles.avatar.originalName, "pic.png");
      assert.equal(validatedFiles.doc.size, 2048);

      // Spoofed image fails FileRules.image() and FileRules.mimes(["png"])
      assert.throws(() => validate({ avatar: fakeImg }, { avatar: FileRules.image() }), ValidationException);
      assert.throws(
        () => validate({ avatar: fakeImg }, { avatar: FileRules.mimes(["png"]) }),
        ValidationException,
      );
      assert.throws(
        () => validate({ doc: pdf }, { doc: FileRules.maxKb(1) }),
        ValidationException,
      );

      // defineFormRequest automatically extracts multipart files
      const UploadForm = defineFormRequest({
        authorize: () => true,
        rules: {
          title: Rules.string(),
          avatar: FileRules.image(),
        },
      });
      const multipart = encodeMultipartFormData({ title: "Profile" }, { avatar: img });
      const mpReq = TarvaRequest.of("POST", "/profile", {
        headers: { "Content-Type": multipart.contentType },
        body: multipart.body,
      });
      const formResult = await UploadForm.validate(mpReq);
      assert.equal(formResult.title, "Profile");
      assert.equal(formResult.avatar.mimeType, "image/png");
    });
  });
});
