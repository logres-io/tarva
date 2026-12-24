import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { Application, Env, MutableClock, TarvaResponse } from "@tarvajs/core";
import { openSqlite } from "@tarvajs/runtime";
import {
  AuthSession,
  CookieSessionStore,
  DatabaseSessionStore,
  Encrypter,
  EncryptedSessionStore,
  FileSessionStore,
  MemorySessionStore,
  Rules,
  Session,
  startSession,
  type CustomerPrincipal,
  type SessionData,
  type SessionStore,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

const user: CustomerPrincipal = {
  kind: "customer",
  id: "cust_1",
  email: "ada@example.com",
} as CustomerPrincipal;

function appWith(store: SessionStore, clock: MutableClock): Application {
  return Application.configure(Env.of({ APP_ENV: "testing" }))
    .withClock(clock)
    .withMiddleware((m) => m.append(startSession({ store, ttlSeconds: 600 })))
    .withRouting((r) => {
      r.post("/start", () => {
        Session.current().put("name", "Ada");
        return TarvaResponse.text("ok");
      });
      r.get("/read", () => TarvaResponse.json({ name: Session.current().get("name") ?? null }));
    })
    .build();
}

/** A store of an app's own, from before `touch` existed. */
class PlainStore implements SessionStore {
  private readonly inner = new MemorySessionStore();
  read(id: string): Promise<SessionData | undefined> {
    return this.inner.read(id);
  }
  write(id: string, data: SessionData, ttlSeconds: number): Promise<void> {
    return this.inner.write(id, data, ttlSeconds);
  }
  destroy(id: string): Promise<void> {
    return this.inner.destroy(id);
  }
}

describe("session lifetime", () => {
  const encrypter = new Encrypter(Encrypter.generateKey());

  async function staysWhileInUse(store: SessionStore): Promise<void> {
    const clock = new MutableClock(new Date("2026-12-24T00:00:00.000Z"));
    const client = TestClient.of(appWith(store, clock));
    await client.post("/start");
    for (let i = 0; i < 4; i++) {
      clock.travelSeconds(400);
      (await client.getJson("/read")).assertExactJson({ name: "Ada" });
    }
    clock.travelSeconds(601);
    (await client.getJson("/read")).assertExactJson({ name: null });
  }

  it("counts from the last request, not the last change, in every store", async () => {
    const dir = await mkdtemp(path.join(os.tmpdir(), "tarva-touch-"));
    const db = await openSqlite(":memory:");
    try {
      const database = new DatabaseSessionStore(db);
      await database.ensureTable();
      await staysWhileInUse(new MemorySessionStore());
      await staysWhileInUse(new FileSessionStore(dir));
      await staysWhileInUse(database);
      await staysWhileInUse(new CookieSessionStore(encrypter));
      await staysWhileInUse(new EncryptedSessionStore(new MemorySessionStore(), encrypter));
      await staysWhileInUse(new PlainStore());
    } finally {
      await db.close();
      await rm(dir, { recursive: true, force: true });
    }
  });

  it("does not bring back a session that ended during the request", async () => {
    const store = new MemorySessionStore();
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(startSession({ store })))
      .withRouting((r) => {
        r.post("/start", () => {
          Session.current().put("name", "Ada");
          return TarvaResponse.text("ok");
        });
        r.get("/slow", async () => {
          await store.destroy(Session.current().id);
          return TarvaResponse.text("ok");
        });
        r.get("/read", () => TarvaResponse.json({ name: Session.current().get("name") ?? null }));
      })
      .build();
    const client = TestClient.of(app);
    await client.post("/start");
    const slow = await client.get("/slow");
    assert.deepEqual(
      slow.headersAll("set-cookie").filter((c: string) => c.startsWith("tarva_session=")),
      [],
    );
    (await client.getJson("/read")).assertExactJson({ name: null });
  });

  it("ends the old session when the id changes twice in one request", async () => {
    const store = new MemorySessionStore();
    const auth = new AuthSession<CustomerPrincipal>();
    let loggedInId = "";
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(startSession({ store })))
      .withRouting((r) => {
        r.post("/login", async () => {
          await auth.login(user);
          loggedInId = Session.current().id;
          return TarvaResponse.text("ok");
        });
        r.post("/logout", async () => {
          await auth.logout();
          Session.current().regenerate();
          return TarvaResponse.text("ok");
        });
      })
      .build();
    const client = TestClient.of(app);
    await client.post("/login");
    assert.ok(await store.read(loggedInId));
    await client.post("/logout");
    assert.equal(await store.read(loggedInId), undefined);
  });
});

describe("remember-me on several devices", () => {
  it("keeps the first device's cookie when a second device logs in, and ends both on logout", async () => {
    const auth = new AuthSession<CustomerPrincipal>();
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(startSession({ store: new MemorySessionStore() })))
      .withRouting((r) => {
        r.post("/login", async () => {
          await auth.login(user, { remember: true });
          return TarvaResponse.text("ok");
        });
        r.get("/me", async () => TarvaResponse.json({ id: (await auth.user())?.id ?? null }));
        r.post("/logout", async () => {
          await auth.logout();
          return TarvaResponse.text("ok");
        });
      })
      .build();

    const remember = async (): Promise<string> => {
      const res = await TestClient.of(app).post("/login");
      const cookie = res
        .headersAll("set-cookie")
        .find((c: string) => c.startsWith("remember_web="))!;
      return cookie.split(";")[0]!.slice("remember_web=".length);
    };
    const laptop = await remember();
    const phone = await remember();
    const returning = (cookie: string) => TestClient.of(app).withCookie("remember_web", cookie);

    (await returning(laptop).getJson("/me")).assertExactJson({ id: "cust_1" });
    (await returning(phone).getJson("/me")).assertExactJson({ id: "cust_1" });

    await returning(phone).post("/logout");
    (await returning(laptop).getJson("/me")).assertExactJson({ id: null });
    (await returning(phone).getJson("/me")).assertExactJson({ id: null });
  });
});

describe("IP address rules", () => {
  it("accepts every written form of an IPv6 address", () => {
    for (const ok of ["2001:db8::1", "fe80::1", "::ffff:192.0.2.1", "::", "::1", "1:2:3:4:5:6:7:8"]) {
      assert.equal(Rules.ipv6()(ok, "ip", {}).ok, true, ok);
      assert.equal(Rules.ip()(ok, "ip", {}).ok, true, ok);
    }
    for (const bad of ["1::2::3", "12345::", "1:2:3:4:5:6:7", ":1", "fe80::1%eth0", "192.0.2.1", "g::"]) {
      assert.equal(Rules.ipv6()(bad, "ip", {}).ok, false, bad);
    }
  });
});
