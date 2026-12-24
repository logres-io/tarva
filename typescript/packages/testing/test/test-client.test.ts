import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, HttpException, TarvaResponse, ValidationException } from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/testing — TestClient & TestResponse Laravel parity helpers", () => {
  it("supports withToken, withBasicAuth, postForm, status assertions, assertJson, assertJsonCount, and assertInertia", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/me", (req) => {
          const token = req.bearerToken();
          if (!token) throw HttpException.unauthorized();
          if (token === "viewer") throw HttpException.forbidden();
          return TarvaResponse.json({
            user: { id: 7, name: "Ada", role: "admin" },
            tags: ["core", "http", "ts"],
          });
        });

        r.get("/basic", (req) => {
          return TarvaResponse.json({ auth: req.header("authorization") ?? null });
        });

        r.post("/submit", (req) => {
          const fields = req.form();
          if (!fields["email"]) {
            throw new ValidationException({ email: ["The email field is required."] });
          }
          return TarvaResponse.json({ received: fields }, 201);
        });

        r.delete("/items/{id}", () => TarvaResponse.noContent());

        r.get("/old-path", () => TarvaResponse.redirect("/new-path", 302));

        r.get("/inertia-json", () =>
          TarvaResponse.json({
            component: "Dashboard/Home",
            props: { count: 42, user: { name: "Grace" } },
            url: "/inertia-json",
            version: "v1",
          }).withHeader("X-Inertia", "true"),
        );

        r.get("/inertia-html", () => {
          const page = JSON.stringify({
            component: "Users/Show",
            props: { title: 'Ada & "Friends"' },
            url: "/inertia-html",
            version: "v1",
          })
            .replaceAll("&", "&amp;")
            .replaceAll('"', "&quot;");
          return TarvaResponse.html(
            `<!doctype html><html><body><div id="app" data-page="${page}"></div></body></html>`,
          );
        });
      })
      .build();

    const client = TestClient.of(app);

    // Status helpers + withToken
    (await client.getJson("/me")).assertUnauthorized();
    (await client.withToken("viewer").getJson("/me")).assertForbidden();

    const me = await client.withToken("admin-token").getJson("/me");
    me.assertOk()
      .assertJson({ user: { name: "Ada" } })
      .assertJsonCount(2)
      .assertJsonCount(3, "tags");
    assert.throws(() => me.assertJson({ user: { name: "Bob" } }));
    assert.throws(() => me.assertJsonCount(2, "tags"));

    // withBasicAuth
    const basic = await client.withBasicAuth("user", "pass").getJson("/basic");
    basic
      .assertOk()
      .assertJsonPath("auth", `Basic ${Buffer.from("user:pass").toString("base64")}`);

    // postForm + assertCreated + assertUnprocessable
    (await client.withHeader("Accept", "application/json").postForm("/submit", {}))
      .assertUnprocessable()
      .assertJson({ errors: { email: ["The email field is required."] } });

    (await client.postForm("/submit", { email: "ada@tarva.dev", remember: true }))
      .assertCreated()
      .assertJson({ received: { email: "ada@tarva.dev", remember: "true" } });

    // assertNoContent & assertRedirect
    (await client.delete("/items/1")).assertNoContent();
    const redir = await client.get("/old-path");
    redir.assertRedirect().assertRedirect("/new-path");
    assert.throws(() => redir.assertRedirect("/wrong"));

    // assertInertia on X-Inertia JSON response
    const inertiaJson = await client.get("/inertia-json");
    inertiaJson.assertOk().assertInertia("Dashboard/Home", (props) => {
      assert.equal(props["count"], 42);
      assert.deepEqual(props["user"], { name: "Grace" });
    });
    assert.throws(() => inertiaJson.assertInertia("Wrong/Component"));

    // assertInertia on initial HTML shell with escaped data-page
    const inertiaHtml = await client.get("/inertia-html");
    inertiaHtml.assertOk().assertInertia("Users/Show", (props) => {
      assert.equal(props["title"], 'Ada & "Friends"');
    });

    await app.close();
  });
});
