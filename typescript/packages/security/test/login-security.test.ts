import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, TarvaRequest, TarvaResponse } from "@tarvajs/core";
import { openSqlite } from "@tarvajs/runtime";
import {
  AuthSession,
  DatabasePasswordTokenStore,
  Encrypter,
  Hasher,
  MemorySessionStore,
  Session,
  TwoFactor,
  authenticate,
  encryptCookies,
  preventRequestForgery,
  requireTwoFactor,
  startSession,
  type CustomerPrincipal,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

const customer = (id: string): CustomerPrincipal => ({
  kind: "customer",
  id,
  email: `${id}@example.com`,
  name: id,
  scopes: [],
});

function app(auth: AuthSession<CustomerPrincipal>) {
  return Application.configure(Env.of({ APP_ENV: "testing" }))
    .withMiddleware((m) => m.group("web", startSession({ store: new MemorySessionStore() })))
    .withRouting((r) => {
      r.middleware("web").group((w) => {
        w.get("/login/{id}", async (req) => {
          await auth.login(customer(req.param("id")!));
          return TarvaResponse.text("in");
        });
        w.get("/pass", async () => {
          await auth.user();
          TwoFactor.markConfirmed();
          return TarvaResponse.text("passed");
        });
        w.get("/log-out-others", async () =>
          TarvaResponse.text(String(await Session.current().destroyOthers())),
        );
      });
      r.middleware("web", authenticate(auth), requireTwoFactor()).group((w) => {
        w.get("/vault", () => TarvaResponse.text("gold"));
      });
    })
    .build();
}

describe("Login security", () => {
  it("asks the next user in a session for their own two-factor code", async () => {
    for (const options of [{}, { sessionKey: "staff" }, { retrieveById: async (id: string) => customer(id) }]) {
      const client = TestClient.of(app(new AuthSession<CustomerPrincipal>(options)));
      await client.get("/login/mallory");
      await client.get("/pass");
      assert.equal((await client.get("/vault")).status, 200);

      await client.get("/login/mallory");
      assert.equal((await client.get("/vault")).status, 200, "the same user has passed already");

      await client.get("/login/alice");
      assert.equal((await client.get("/vault")).status, 302, JSON.stringify(options));
    }
  });

  it("keeps a code given just before the login", async () => {
    const client = TestClient.of(app(new AuthSession<CustomerPrincipal>()));
    await client.get("/pass");
    await client.get("/login/alice");
    assert.equal((await client.get("/vault")).status, 200);
    await client.get("/login/bob");
    assert.equal((await client.get("/vault")).status, 302);
  });

  it("logs out other devices when the login has a session key of its own", async () => {
    const shared = app(new AuthSession<CustomerPrincipal>({ sessionKey: "staff" }));
    const phone = TestClient.of(shared);
    const laptop = TestClient.of(shared);
    await phone.get("/login/alice");
    await laptop.get("/login/alice");
    (await laptop.get("/log-out-others")).assertSee("1");
  });

  it("lets only one of several requests use a reset link", async () => {
    const db = await openSqlite(":memory:");
    try {
      const store = new DatabasePasswordTokenStore(db);
      await store.ensureTable();
      const token = await store.create("ada@example.com");
      const results = await Promise.all(
        Array.from({ length: 5 }, () => store.consume("ada@example.com", token)),
      );
      assert.equal(results.filter(Boolean).length, 1);
    } finally {
      await db.close();
    }
  });

  it("verifies password hashes that Bun made, on either runtime", async () => {
    const made =
      "$argon2id$v=19$m=65536,t=2,p=1$DvsWPaAqU3V8tgmIbTLyczsNamcS/PvX5g9RargmTMA$K6xtMsrseLb9NT+yY4I3VZZhKQA1IiIeNur1HKTJR9U";
    assert.equal(await Hasher.verify("secret", made), true);
    assert.equal(await Hasher.verify("Secret", made), false);
  });

  it("leaves the XSRF-TOKEN cookie readable for scripts when cookies are encrypted", async () => {
    const encrypted = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) =>
        m.append(
          encryptCookies(new Encrypter(Encrypter.generateKey())),
          startSession({ store: new MemorySessionStore() }),
          preventRequestForgery(),
        ),
      )
      .withRouting((r) => {
        r.get("/", () => TarvaResponse.text(Session.current().csrfToken));
        r.post("/", () => TarvaResponse.text("saved"));
      })
      .build();
    const page = await encrypted.handle(TarvaRequest.of("GET", "/"));
    const token = await page.bodyText();
    const cookies = page.headersAll("set-cookie").map((c) => c.split(";")[0]!);
    assert.ok(cookies.includes(`XSRF-TOKEN=${token}`), cookies.join(" "));
    const saved = await encrypted.handle(
      TarvaRequest.of("POST", "/", { headers: { Cookie: cookies.join("; "), "X-XSRF-TOKEN": token } }),
    );
    assert.equal(saved.status, 200);
  });
});
