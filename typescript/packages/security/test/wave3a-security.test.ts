import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, Redirect, TarvaResponse } from "@tarvajs/core";
import {
  Auth,
  AuthSession,
  Gate,
  MemorySessionStore,
  Session,
  authenticate,
  redirectIfAuthenticated,
  startSession,
  type CustomerPrincipal,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/security — Wave 3A: AuthSession, authenticate/guest middleware, Gate parity, and Session testing", () => {
  it("handles AuthSession attempt/validate/login/logout/check/guest/user/id, open-redirect guard, and session assertions", async () => {
    const store = new MemorySessionStore();
    const users = new Map<string, CustomerPrincipal>([
      [
        "u_1",
        {
          kind: "customer",
          id: "u_1",
          email: "ada@tarva.dev",
          name: "Ada",
          scopes: ["orders:read"],
        },
      ],
    ]);

    const auth = new AuthSession<CustomerPrincipal, { email: string; password: string }>({
      verifyCredentials: ({ email, password }) => {
        if (email === "ada@tarva.dev" && password === "secret123") {
          return users.get("u_1");
        }
        return undefined;
      },
      retrieveById: (id) => users.get(id),
      loginUrl: "/login",
      homeUrl: "/dashboard",
    });

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(startSession({ store })))
      .withRouting((r) => {
        r.get("/login", () => TarvaResponse.html("<h1>Login Page</h1>")).middleware(
          redirectIfAuthenticated(auth, { redirectTo: "/dashboard" }),
        );

        r.post("/login", async (req) => {
          const { email = "", password = "" } = req.form();
          const ok = await auth.attempt({ email, password });
          if (!ok) {
            return Redirect.back(req, "/login")
              .withErrors({ email: "Invalid credentials." })
              .withInput({ email });
          }
          return auth.redirectIntended(req, "/dashboard").with("status", "Welcome back!");
        });

        r.post("/validate-only", async (req) => {
          const { email = "", password = "" } = req.form();
          const valid = await auth.validate({ email, password });
          return TarvaResponse.json({ valid, loggedIn: await auth.check() });
        });

        r.post("/logout", async () => {
          await auth.logout();
          return Redirect.to("/login").with("status", "Signed out");
        });

        r.get("/dashboard", async () =>
          TarvaResponse.json({
            user: await auth.user(),
            id: await auth.id(),
            guest: await auth.guest(),
            status: Session.current().get("status") ?? null,
          }),
        ).middleware(authenticate(auth));

        r.get("/settings/billing", async () =>
          TarvaResponse.json({ section: "billing", id: await auth.id() }),
        ).middleware(auth.authenticate());

        r.get("/api/profile", async () =>
          TarvaResponse.json({ id: await auth.id() }),
        ).middleware(authenticate(auth));

        r.post("/test-intended", (req) => {
          return auth.redirectIntended(req, "/safe-home");
        });
      })
      .build();

    const client = TestClient.of(app);

    // Unauthenticated API request gets 401 JSON
    (await client.getJson("/api/profile")).assertUnauthorized();

    // Unauthenticated HTML request redirects to /login and records url.intended
    (await client.get("/settings/billing?tab=cards"))
      .assertRedirect("/login")
      .assertSessionHas("url.intended", "/settings/billing?tab=cards");

    // validate() checks credentials WITHOUT logging in
    (await client.postForm("/validate-only", { email: "ada@tarva.dev", password: "secret123" }))
      .assertOk()
      .assertExactJson({ valid: true, loggedIn: false });

    // Failed attempt flashes errors & old input
    (
      await client
        .from("/login")
        .postForm("/login", { email: "ada@tarva.dev", password: "wrong" })
    )
      .assertRedirect("/login")
      .assertSessionHasErrors("email")
      .assertSessionHasErrors({ email: "Invalid credentials" })
      .assertSessionHas("_old_input", { email: "ada@tarva.dev" });

    // Successful attempt regenerates session ID, redirects to saved intended URL, flashes status
    const beforeCookie = (await client.get("/login")).header("set-cookie");
    const loginRes = await client.postForm("/login", {
      email: "ada@tarva.dev",
      password: "secret123",
    });
    loginRes
      .assertRedirect("/settings/billing?tab=cards")
      .assertSessionHas("status", "Welcome back!")
      .assertSessionHasNoErrors();
    const afterCookie = loginRes.header("set-cookie");
    assert.ok(afterCookie && afterCookie !== beforeCookie, "session ID must regenerate on login");

    // Subsequent authenticated request rehydrates principal via retrieveById
    (await client.getJson("/dashboard"))
      .assertOk()
      .assertJsonPath("id", "u_1")
      .assertJsonPath("guest", false)
      .assertJsonPath("status", "Welcome back!");

    // Guest-only middleware redirects authenticated user to /dashboard
    (await client.get("/login")).assertRedirect("/dashboard");

    // Logout invalidates session
    (await client.post("/logout")).assertRedirect("/login").assertSessionHas("status", "Signed out");
    (await client.getJson("/api/profile")).assertUnauthorized();

    // Open-redirect guard rejects absolute, protocol-relative, backslash, and control-char targets
    const evilTargets = [
      "https://evil.example/phish",
      "//evil.example/phish",
      "/\\evil.example/phish",
      "\\evil.example",
      "/ok\r\nX-Injected: 1",
      "/ok\tbad",
      "javascript:alert(1)",
    ];
    for (const bad of evilTargets) {
      const b = client.newBrowser();
      (await b.withSession({ "url.intended": bad }).post("/test-intended")).assertRedirect(
        "/safe-home",
      );
    }

    // Valid relative intended URL passes
    (
      await client
        .newBrowser()
        .withSession({ "url.intended": "/projects/9?view=board#top" })
        .post("/test-intended")
    ).assertRedirect("/projects/9?view=board#top");

    await app.close();
  });

  it("supports Gate.after, Gate.denies, Gate.cannot, Gate.any, and Gate.none", async () => {
    const auditLog: string[] = [];
    const gate = new Gate()
      .before((principal, ability) => {
        if (principal.scopes.includes("*")) return true;
        if (ability === "never") return false;
        return undefined;
      })
      .define("edit-post", (principal, ownerId) => principal.id === ownerId)
      .define("publish-post", (principal) => principal.scopes.includes("publish"))
      .after((principal, ability, result) => {
        auditLog.push(`${principal.id}:${ability}:${result}`);
        if (ability === "override-allow") return true;
        return undefined;
      });

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/check", async () => {
          return TarvaResponse.json({
            allowsOwn: await gate.allows("edit-post", "u1"),
            deniesOther: await gate.denies("edit-post", "u2"),
            cannotPublish: await gate.cannot("publish-post"),
            anyMatch: await gate.any(["publish-post", "edit-post"], "u1"),
            noneMatch: await gate.none(["publish-post", "never"]),
            afterOverride: await gate.allows("override-allow"),
          });
        });
      })
      .build();

    const user: CustomerPrincipal = {
      kind: "customer",
      id: "u1",
      email: "u1@tarva.dev",
      scopes: [],
    };
    const res = await TestClient.of(app).actingAs(user).getJson("/check");
    res.assertOk().assertExactJson({
      allowsOwn: true,
      deniesOther: true,
      cannotPublish: true,
      anyMatch: true,
      noneMatch: true,
      afterOverride: true,
    });

    assert.ok(auditLog.includes("u1:edit-post:true"));
    assert.ok(auditLog.includes("u1:edit-post:false"));
    assert.ok(auditLog.includes("u1:override-allow:false"));

    // Verify Auth.check() works inside actingAs
    const app2 = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/auth-check", () => TarvaResponse.json({ ok: Auth.check() }));
      })
      .build();
    (await TestClient.of(app2).actingAs(user).getJson("/auth-check")).assertJsonPath("ok", true);

    await app.close();
    await app2.close();
  });
});
