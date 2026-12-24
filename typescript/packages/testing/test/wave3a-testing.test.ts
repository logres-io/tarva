import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Cookie,
  Current,
  Env,
  Redirect,
  TarvaResponse,
  ValidationException,
} from "@tarvajs/core";
import { AssertableJson, TestClient } from "@tarvajs/testing";

describe("@tarvajs/testing — Wave 3A: AssertableJson, TestResponse, and TestClient", () => {
  it("enforces strict unasserted keys in AssertableJson and supports all fluent assertion methods", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/profile", () =>
          TarvaResponse.json({
            id: 42,
            score: 9.5,
            name: "Ada",
            active: true,
            nickname: null,
            roles: ["admin", "editor"],
            meta: { team: "core", level: 3 },
            items: [
              { id: 1, title: "First" },
              { id: 2, title: "Second" },
            ],
          }),
        );
        r.get("/list", () =>
          TarvaResponse.json([
            { id: 10, ok: true },
            { id: 20, ok: true },
          ]),
        );
      })
      .build();

    const client = TestClient.of(app);
    const res = await client.getJson("/profile");

    // Strict mode throws if top-level keys remain unasserted
    assert.throws(
      () => res.assertJson((json) => json.where("id", 42)),
      /Unexpected properties/,
    );

    // Passes when .etc() is called
    res.assertJson((json) =>
      json
        .where("id", 42)
        .where("name", (v) => v === "Ada")
        .whereNot("name", "Grace")
        .whereType("id", "integer")
        .whereType("score", "double")
        .whereType("score", "number")
        .whereType("name", "string")
        .whereType("active", "boolean")
        .whereType("nickname", ["string", "null"])
        .whereType("roles", "array")
        .whereType("meta", "object")
        .whereContains("roles", "admin")
        .has("meta", (m) => m.where("team", "core").where("level", 3))
        .has("items", 2, (firstItem) => firstItem.where("id", 1).where("title", "First"))
        .hasAll(["id", "name"])
        .hasAny(["missing_key", "active"])
        .missing("password")
        .missingAll(["secret", "meta.hidden"])
        .count("roles", 2)
        .etc(),
    );

    // Fails on wrong predicate, wrong type, missing key, or present key in .missing()
    assert.throws(() =>
      res.assertJson((j) => j.where("id", (v) => Number(v) > 100).etc()),
    );
    assert.throws(() => res.assertJson((j) => j.whereNot("name", "Ada").etc()));
    assert.throws(() => res.assertJson((j) => j.whereType("score", "integer").etc()));
    assert.throws(() => res.assertJson((j) => j.whereContains("roles", "owner").etc()));
    assert.throws(() => res.assertJson((j) => j.missing("name").etc()));
    assert.throws(() => res.assertJson((j) => j.hasAny(["nope1", "nope2"]).etc()));
    assert.throws(() =>
      res.assertJson((j) => j.has("meta", (m) => m.where("team", "core")).etc()),
    );

    // Root array: .count(expected), .first(fn), .each(fn)
    const listRes = await client.getJson("/list");
    listRes.assertJson((j) =>
      j.count(2).first((item) => item.where("id", 10).where("ok", true)),
    );
    listRes.assertJson((j) =>
      j.each((item) => item.whereType("id", "integer").where("ok", true)),
    );

    // Direct AssertableJson usage + explicit .interacted()
    const direct = new AssertableJson({ a: 1, b: 2 });
    direct.where("a", 1);
    assert.throws(() => direct.interacted(), /b/);
    direct.where("b", 2).interacted();

    await app.close();
  });

  it("supports TestResponse exact/fragment/missing/structure/validation/text/header/cookie assertions", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/payload", () =>
          TarvaResponse.json({
            user: { id: 1, name: "Ada" },
            posts: [
              { id: 10, title: "Hello" },
              { id: 11, title: "World" },
            ],
          })
            .withHeader("X-Custom", "yes")
            .withCookie(Cookie.of("prefs", "dark", 3600)),
        );
        r.post("/validate", () => {
          throw new ValidationException({
            email: ["The email field is required."],
            age: ["The age must be at least 18."],
          });
        });
        r.get("/html", () =>
          TarvaResponse.html(
            "<h1>Welcome <strong>Ada</strong></h1><p>Step 1</p><p>Step 2 &amp; Done</p>",
          ),
        );
      })
      .build();

    const client = TestClient.of(app);

    const payload = await client.getJson("/payload");
    payload
      .assertExactJson({
        posts: [
          { title: "Hello", id: 10 },
          { id: 11, title: "World" },
        ],
        user: { name: "Ada", id: 1 },
      })
      .assertJsonFragment({ title: "World" })
      .assertJsonMissing({ title: "Nonexistent" })
      .assertJsonStructure(["user", { user: ["id", "name"], posts: { "*": ["id", "title"] } }])
      .assertJsonMissingValidationErrors()
      .assertHeader("X-Custom", "yes")
      .assertHeaderMissing("X-Absent")
      .assertCookie("prefs", "dark")
      .assertCookie("prefs")
      .assertCookieMissing("other_cookie");

    assert.throws(() => payload.assertExactJson({ user: { id: 1, name: "Ada" } }));
    assert.throws(() => payload.assertJsonFragment({ title: "Missing" }));
    assert.throws(() => payload.assertJsonMissing({ id: 10, title: "Hello" }));
    assert.throws(() => payload.assertJsonStructure({ posts: { "*": ["id", "missing_col"] } }));
    assert.throws(() => payload.assertHeaderMissing("X-Custom"));
    assert.throws(() => payload.assertCookie("prefs", "light"));
    assert.throws(() => payload.assertCookieMissing("prefs"));

    const invalid = await client.postJson("/validate", {});
    invalid
      .assertUnprocessable()
      .assertJsonValidationErrors("email")
      .assertJsonValidationErrors(["email", "age"])
      .assertJsonValidationErrors({ email: "required", age: "at least 18" })
      .assertJsonMissingValidationErrors("password")
      .assertJsonMissingValidationErrors(["password", "name"]);

    assert.throws(() => invalid.assertJsonValidationErrors("password"));
    assert.throws(() => invalid.assertJsonMissingValidationErrors());
    assert.throws(() => invalid.assertJsonMissingValidationErrors("email"));

    const html = await client.get("/html");
    html
      .assertSeeInOrder(["Welcome", "Step 1", "Step 2"])
      .assertSeeText("Welcome Ada")
      .assertSeeText("Step 2 & Done");
    assert.throws(() => html.assertSeeInOrder(["Step 2", "Step 1"]));
    assert.throws(() => html.assertSeeText("<strong>"));

    await app.close();
  });

  it("supports TestClient actingAs, newBrowser, followingRedirects, withCookie, from, putForm, and patchForm", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/whoami", () =>
          TarvaResponse.json({
            principal: Current.requestAttribute("tarva.principal") ?? null,
          }),
        );
        r.get("/set-cookie", () =>
          TarvaResponse.text("ok").withCookie(Cookie.of("sid", "browser-1", 3600)),
        );
        r.get("/read-cookie", (req) =>
          TarvaResponse.json({
            sid: req.cookie("sid") ?? null,
            theme: req.cookie("theme") ?? null,
          }),
        );
        r.post("/start-redirect", () => Redirect.to("/hop-2"));
        r.get("/hop-2", () => Redirect.to("/final"));
        r.get("/final", () => TarvaResponse.json({ landed: true }));
        r.get("/loop", () => Redirect.to("/loop"));
        r.post("/go-back", (req) => Redirect.back(req, "/default"));
        r.put("/items/1", (req) => TarvaResponse.json({ method: req.method, form: req.form() }));
        r.patch("/items/1", (req) => TarvaResponse.json({ method: req.method, form: req.form() }));
      })
      .build();

    const client = TestClient.of(app);

    // actingAs injects principal into request scope
    (
      await client
        .actingAs({ kind: "customer", id: "u1", email: "ada@tarva.dev", scopes: [] })
        .getJson("/whoami")
    )
      .assertOk()
      .assertJsonPath("principal.email", "ada@tarva.dev");
    (await client.getJson("/whoami")).assertJsonPath("principal", null);

    // Cookie jar persistence + withCookie + newBrowser isolation
    await client.get("/set-cookie");
    (await client.withCookie("theme", "dark").getJson("/read-cookie"))
      .assertJsonPath("sid", "browser-1")
      .assertJsonPath("theme", "dark");
    (await client.getJson("/read-cookie"))
      .assertJsonPath("sid", "browser-1")
      .assertJsonPath("theme", null);

    const browser2 = client.newBrowser();
    (await browser2.getJson("/read-cookie")).assertJsonPath("sid", null);

    // followingRedirects
    (await client.followingRedirects().post("/start-redirect"))
      .assertOk()
      .assertJsonPath("landed", true);
    await assert.rejects(
      client.followingRedirects(2).get("/loop"),
      /Exceeded maximum redirects/,
    );

    // from(url) sets Referer for Redirect.back
    (await client.from("/settings").post("/go-back")).assertRedirect("/settings");
    (await client.post("/go-back")).assertRedirect("/default");

    // putForm & patchForm
    (await client.putForm("/items/1", { name: "Updated", active: true }))
      .assertOk()
      .assertJsonPath("method", "PUT")
      .assertJsonPath("form.name", "Updated")
      .assertJsonPath("form.active", "true");

    (await client.patchForm("/items/1", { name: "Patched" }))
      .assertOk()
      .assertJsonPath("method", "PATCH")
      .assertJsonPath("form.name", "Patched");

    await app.close();
  });
});
