import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Env,
  Redirect,
  ServiceKey,
  TarvaResponse,
  type ServiceProvider,
} from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";

class DomainError extends Error {
  readonly code: string;

  constructor(message: string, code: string) {
    super(message);
    this.name = "DomainError";
    this.code = code;
  }
}

class SilentError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "SilentError";
  }
}

describe("@tarvajs/core — Wave 3A: Resource routes, Redirects, Exceptions, and ServiceProviders", () => {
  it("registers router.resource, router.apiResource, router.redirect, and router.permanentRedirect", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.resource("posts", {
          index: () => TarvaResponse.json({ action: "index" }),
          create: () => TarvaResponse.json({ action: "create" }),
          store: () => TarvaResponse.json({ action: "store" }, 201),
          show: (req) => TarvaResponse.json({ action: "show", post: req.param("post") }),
          edit: (req) => TarvaResponse.json({ action: "edit", post: req.param("post") }),
          update: (req) =>
            TarvaResponse.json({ action: "update", method: req.method, post: req.param("post") }),
          destroy: (req) => TarvaResponse.json({ action: "destroy", post: req.param("post") }),
        });

        r.apiResource("articles", {
          index: () => TarvaResponse.json({ api: "index" }),
          create: () => TarvaResponse.json({ api: "should-not-register" }),
          store: () => TarvaResponse.json({ api: "store" }, 201),
          show: (req) => TarvaResponse.json({ api: "show", article: req.param("article") }),
          edit: () => TarvaResponse.json({ api: "should-not-register" }),
          update: (req) => TarvaResponse.json({ api: "update", article: req.param("article") }),
          destroy: () => TarvaResponse.noContent(),
        });

        r.resource(
          "posts.comments",
          {
            index: (req) => TarvaResponse.json({ post: req.param("post"), nested: true }),
            show: (req) =>
              TarvaResponse.json({ post: req.param("post"), comment: req.param("comment") }),
          },
          { only: ["index", "show"] },
        );

        r.redirect("/legacy", "/modern");
        r.permanentRedirect("/v1", "/v2");
      })
      .build();

    const client = TestClient.of(app);

    // Full resource CRUD
    (await client.getJson("/posts")).assertOk().assertJsonPath("action", "index");
    (await client.getJson("/posts/create")).assertOk().assertJsonPath("action", "create");
    (await client.postJson("/posts", {})).assertCreated().assertJsonPath("action", "store");
    (await client.getJson("/posts/42"))
      .assertOk()
      .assertJsonPath("action", "show")
      .assertJsonPath("post", "42");
    (await client.getJson("/posts/42/edit"))
      .assertOk()
      .assertJsonPath("action", "edit")
      .assertJsonPath("post", "42");
    (await client.putJson("/posts/42", {}))
      .assertOk()
      .assertJsonPath("action", "update")
      .assertJsonPath("method", "PUT");
    (await client.patchJson("/posts/42", {}))
      .assertOk()
      .assertJsonPath("action", "update")
      .assertJsonPath("method", "PATCH");
    (await client.deleteJson("/posts/42"))
      .assertOk()
      .assertJsonPath("action", "destroy");

    // Named routes generated automatically
    assert.equal(app.routes().url("posts.show", { post: 7 }), "/posts/7");
    assert.equal(app.routes().url("posts.edit", { post: 7 }), "/posts/7/edit");
    assert.equal(
      app.routes().url("posts.comments.show", { post: 5, comment: 9 }),
      "/posts/5/comments/9",
    );

    // apiResource omits create & edit
    (await client.getJson("/articles")).assertOk().assertJsonPath("api", "index");
    (await client.getJson("/articles/create")).assertOk().assertJsonPath("article", "create");
    (await client.getJson("/articles/9/edit")).assertNotFound();
    (await client.deleteJson("/articles/9")).assertNoContent();

    // Nested resource
    (await client.getJson("/posts/5/comments/9"))
      .assertOk()
      .assertJsonPath("post", "5")
      .assertJsonPath("comment", "9");

    // Redirect & permanentRedirect
    (await client.get("/legacy")).assertStatus(302).assertRedirect("/modern");
    (await client.get("/v1")).assertStatus(301).assertRedirect("/v2");

    await app.close();
  });

  it("supports ApplicationBuilder.withExceptions (dontReport, reportable, renderable) and ServiceProvider lifecycle", async () => {
    const reported: string[] = [];
    const lifecycle: string[] = [];
    const GREETER_KEY = ServiceKey.create<{ greet(name: string): string }>("test.greeter");

    const greeterProvider: ServiceProvider = {
      register(builder) {
        lifecycle.push("register");
        builder
          .withServices(GREETER_KEY, () => ({
            greet: (name) => `Hello, ${name}!`,
          }))
          .withRouting((r) => {
            r.get("/greet/{name}", (req) =>
              TarvaResponse.json({ message: GREETER_KEY.get().greet(req.param("name")) }),
            );
          });
      },
      boot(app) {
        lifecycle.push(`boot:${app.env}`);
        assert.equal(GREETER_KEY.get().greet("Boot"), "Hello, Boot!");
      },
    };

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withProvider(greeterProvider)
      .withExceptions((ex) => {
        ex.dontReport(SilentError)
          .reportable(DomainError, (err) => {
            reported.push(`domain:${err.code}`);
            return false; // stop further reporters
          })
          .reportable((err) => {
            reported.push(`catchall:${err instanceof Error ? err.message : String(err)}`);
          })
          .renderable(DomainError, (err) =>
            TarvaResponse.json({ code: err.code, detail: err.message }, 418),
          );
      })
      .withRouting((r) => {
        r.get("/domain-err", () => {
          throw new DomainError("Out of stock", "E_STOCK");
        });
        r.get("/silent-err", () => {
          throw new SilentError("Ignore me");
        });
        r.get("/boom", () => {
          throw new Error("Unexpected boom");
        });
        r.get("/redirect-to", () => Redirect.to("/dest", 303));
      })
      .build();

    assert.deepEqual(lifecycle, ["register", "boot:testing"]);

    const client = TestClient.of(app);

    (await client.getJson("/greet/Ada")).assertOk().assertJsonPath("message", "Hello, Ada!");

    (await client.getJson("/domain-err"))
      .assertStatus(418)
      .assertExactJson({ code: "E_STOCK", detail: "Out of stock" });

    (await client.getJson("/silent-err")).assertStatus(500);
    (await client.getJson("/boom")).assertStatus(500);

    assert.deepEqual(reported, ["domain:E_STOCK", "catchall:Unexpected boom"]);

    (await client.get("/redirect-to")).assertStatus(303).assertRedirect("/dest");

    await app.close();
  });
});
