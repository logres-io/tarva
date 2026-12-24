import assert from "node:assert/strict";
import http from "node:http";
import { describe, it } from "node:test";
import {
  Application,
  Current,
  Env,
  Redirect,
  ValidationException,
  fixedClock,
  type Middleware,
} from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";
import {
  DeepMergeProp,
  Head,
  Inertia,
  InertiaSsr,
  OnceProp,
  PrependProp,
  inertiaMiddleware,
} from "@tarvajs/ui";

/**
 * Minimal in-memory session middleware matching `@tarvajs/security`'s `Session` contract and
 * `@tarvajs/core`'s `tarva.session` request attribute, so multi-request redirect/flash/error-bag
 * flows can be tested in `@tarvajs/ui` without adding a dependency on `@tarvajs/security`.
 */
function createTestSessionMiddleware(): Middleware {
  const store = new Map<string, { values: Record<string, unknown>; flash: Record<string, unknown> }>();

  return async (req, next) => {
    const sid = req.header("x-test-session") ?? "default";
    const saved = store.get(sid);
    const values: Record<string, unknown> = saved ? structuredClone(saved.values) : {};
    const incomingFlash: Record<string, unknown> = saved ? structuredClone(saved.flash) : {};
    const nextFlash: Record<string, unknown> = {};

    const session = {
      get<T = unknown>(key: string): T | undefined {
        if (Object.prototype.hasOwnProperty.call(values, key)) return values[key] as T;
        if (Object.prototype.hasOwnProperty.call(incomingFlash, key)) return incomingFlash[key] as T;
        return undefined;
      },
      has(key: string): boolean {
        return session.get(key) !== undefined && session.get(key) !== null;
      },
      put(key: string, value: unknown): void {
        values[key] = value;
      },
      flash(key: string, value: unknown): void {
        nextFlash[key] = value;
      },
      forget(key: string): void {
        delete values[key];
        delete incomingFlash[key];
      },
      keep(...keys: (string | readonly string[])[]): void {
        for (const k of keys) {
          const list = Array.isArray(k) ? k : [k];
          for (const key of list) {
            if (Object.prototype.hasOwnProperty.call(incomingFlash, key)) {
              nextFlash[key] = structuredClone(incomingFlash[key]);
            }
          }
        }
      },
      reflash(): void {
        for (const [k, v] of Object.entries(incomingFlash)) {
          if (!Object.prototype.hasOwnProperty.call(nextFlash, k)) {
            nextFlash[k] = structuredClone(v);
          }
        }
      },
    };

    Current.setRequestAttribute("tarva.session", session);
    const res = await next(req);
    store.set(sid, { values, flash: nextFlash });
    return res;
  };
}

describe("@tarvajs/ui — Full Inertia v3 Parity", () => {
  it("supports prepend, deepMerge, matchOn, X-Inertia-Reset, and X-Inertia-Partial-Except", async () => {
    const p = Inertia.prepend([{ id: 3 }], { matchOn: "id" });
    const d = Inertia.deepMerge({ filters: { active: true } }, { matchOn: ["filters.key"] });
    assert.ok(p instanceof PrependProp);
    assert.ok(d instanceof DeepMergeProp);

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(inertiaMiddleware({ version: "v3" })))
      .withRouting((r) => {
        r.get("/board", (req) =>
          Inertia.render(req, "Board/Show", {
            messages: Inertia.prepend(() => [{ id: 10 }], { matchOn: "id" }),
            nested: Inertia.prepend({ items: [1, 2] }, { prependAt: "items" }),
            settings: Inertia.deepMerge({ theme: { dark: true } }, { matchOn: "key" }),
            keepMe: "kept",
            skipMe: "skipped",
          }),
        );
      })
      .build();

    const client = TestClient.of(app);

    const full = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/board");
    full
      .assertOk()
      .assertJsonPath("prependProps", ["messages", "nested.items"])
      .assertJsonPath("deepMergeProps", ["settings"])
      .assertJsonPath("matchPropsOn", ["messages.id", "settings.key"])
      .assertJsonPath("props.messages", [{ id: 10 }])
      .assertJsonPath("props.settings.theme.dark", true);

    // X-Inertia-Reset clears merge/prepend/deepMerge directives for named props
    const reset = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Reset": "messages,settings",
      })
      .get("/board");
    reset.assertOk().assertJsonPath("prependProps", ["nested.items"]);
    const resetJson = reset.json<Record<string, unknown>>();
    assert.equal("deepMergeProps" in resetJson, false);
    assert.equal("matchPropsOn" in resetJson, false);

    // X-Inertia-Partial-Except excludes named props while keeping others
    const partialExcept = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Partial-Component": "Board/Show",
        "X-Inertia-Partial-Except": "skipMe,nested",
      })
      .get("/board");
    partialExcept.assertOk().assertJsonPath("props.keepMe", "kept");
    const peProps = partialExcept.json<{ props: Record<string, unknown> }>().props;
    assert.equal("skipMe" in peProps, false);
    assert.equal("nested" in peProps, false);

    await app.close();
  });

  it("supports chainable OnceProp (.as, .expiresAfter, .until, .fresh) and X-Inertia-Except-Once-Props skipping", async () => {
    const fixedNow = new Date("2026-12-16T12:00:00.000Z");
    const fixedUntil = new Date("2026-12-17T00:00:00.000Z");
    let plansCalls = 0;
    let countriesCalls = 0;
    let freshCalls = 0;

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withClock(fixedClock(fixedNow))
      .withMiddleware((m) => m.append(inertiaMiddleware({ version: "v3" })))
      .withRouting((r) => {
        r.get("/billing", (req) => {
          const plansProp = Inertia.once(() => {
            plansCalls++;
            return ["free", "pro"];
          })
            .as("billing.plans")
            .expiresAfter(60_000);
          assert.ok(plansProp instanceof OnceProp);

          return Inertia.render(req, "Billing/Index", {
            plans: plansProp,
            countries: Inertia.once(() => {
              countriesCalls++;
              return ["ZA", "US"];
            }).until(fixedUntil),
            featureFlags: Inertia.once(() => {
              freshCalls++;
              return { beta: true };
            }).fresh(true),
          });
        });
      })
      .build();

    const client = TestClient.of(app);

    // First Inertia visit evaluates all once props and emits onceProps metadata
    const first = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/billing");
    first
      .assertOk()
      .assertJsonPath("props.plans", ["free", "pro"])
      .assertJsonPath("props.countries", ["ZA", "US"])
      .assertJsonPath("props.featureFlags.beta", true)
      .assertJsonPath("onceProps", {
        "billing.plans": { prop: "plans", expiresAt: fixedNow.getTime() + 60_000 },
        countries: { prop: "countries", expiresAt: fixedUntil.getTime() },
        featureFlags: { prop: "featureFlags", expiresAt: null },
      });
    assert.equal(plansCalls, 1);
    assert.equal(countriesCalls, 1);
    assert.equal(freshCalls, 1);

    // Second visit sends X-Inertia-Except-Once-Props: server skips cached non-fresh props!
    const second = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Except-Once-Props": "billing.plans, countries, featureFlags",
      })
      .get("/billing");
    second.assertOk().assertJsonPath("props.featureFlags.beta", true);
    const secondPayload = second.json<{
      props: Record<string, unknown>;
      onceProps: Record<string, unknown>;
    }>();
    assert.equal("plans" in secondPayload.props, false);
    assert.equal("countries" in secondPayload.props, false);
    assert.ok("billing.plans" in secondPayload.onceProps);
    assert.equal(plansCalls, 1, "cached once prop supplier must not run again");
    assert.equal(countriesCalls, 1, "cached once prop supplier must not run again");
    assert.equal(freshCalls, 2, "fresh(true) once prop must re-evaluate");

    await app.close();
  });

  it("supports .rescue(fallback) and Inertia.rescue(prop, fallback) on lazy, defer, once, and eager props", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(inertiaMiddleware({ version: "v3" })))
      .withRouting((r) => {
        r.get("/resilient", (req) =>
          Inertia.render(req, "Resilient/Show", {
            ok: "fine",
            eagerRescued: Inertia.rescue(() => {
              throw new Error("boom eager");
            }, { fallback: true }),
            onceRescued: Inertia.once(() => {
              throw new Error("boom once");
            }).rescue("cached-default"),
            onceOmitted: Inertia.once(() => {
              throw new Error("boom once omit");
            }).rescue(),
            deferredRescued: Inertia.defer(() => {
              throw new Error("boom defer");
            }, "slow").rescue((err) => ({ recovered: (err as Error).message })),
            lazyRescued: Inertia.rescue(
              Inertia.optional(() => {
                throw new Error("boom lazy");
              }),
              [],
            ),
          }),
        );
      })
      .build();

    const client = TestClient.of(app);

    // Full visit rescues eager & once props while deferring slow prop
    const initial = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/resilient");
    initial
      .assertOk()
      .assertJsonPath("props.ok", "fine")
      .assertJsonPath("props.eagerRescued.fallback", true)
      .assertJsonPath("props.onceRescued", "cached-default")
      .assertJsonPath("deferredProps.slow", ["deferredRescued"])
      .assertJsonPath("rescuedProps", ["eagerRescued", "onceRescued", "onceOmitted"]);
    const initProps = initial.json<{ props: Record<string, unknown> }>().props;
    assert.equal("onceOmitted" in initProps, false);

    // Partial reload rescues deferred & lazy props with their fallbacks
    const partial = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Partial-Component": "Resilient/Show",
        "X-Inertia-Partial-Data": "deferredRescued,lazyRescued",
      })
      .get("/resilient");
    partial
      .assertOk()
      .assertJsonPath("props.deferredRescued.recovered", "boom defer")
      .assertJsonPath("props.lazyRescued", [])
      .assertJsonPath("rescuedProps", ["deferredRescued", "lazyRescued"]);

    await app.close();
  });

  it("supports Inertia.location, encryptHistory, clearHistory, preserveFragment, flash propagation, and validation error bags", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) =>
        m
          .append(createTestSessionMiddleware())
          .append(inertiaMiddleware({ version: "v3", encryptHistory: true })),
      )
      .withRouting((r) => {
        r.get("/checkout", () => Inertia.location("https://stripe.example/pay"));

        r.get("/public-page", (req) => {
          Inertia.encryptHistory(false);
          Inertia.flash("notice", "Immediate toast");
          return Inertia.render(req, "Public/Page", { ok: true });
        });

        r.post("/logout", () => {
          Inertia.clearHistory();
          Inertia.preserveFragment();
          Inertia.flash("status", "Signed out");
          return Redirect.to("/login");
        });

        r.get("/login", (req) => Inertia.render(req, "Auth/Login", {}));

        r.post("/users", () => {
          throw new ValidationException({ email: ["Email is required", "Email must be valid"] });
        });

        r.post("/profile", () =>
          Redirect.to("/settings").withErrors({ name: ["Name is too short"] }, "updateProfile"),
        );

        r.get("/settings", (req) => Inertia.render(req, "Settings/Edit", {}));

        r.put("/items/1", () => Redirect.to("/items#saved"));
      })
      .build();

    const client = TestClient.of(app);

    // 1. Inertia.location -> 302 on normal visit, 409 X-Inertia-Location on Inertia visit
    const extBrowser = await client.get("/checkout");
    extBrowser.assertStatus(302).assertHeader("Location", "https://stripe.example/pay");

    const extInertia = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/checkout");
    extInertia.assertStatus(409).assertHeader("X-Inertia-Location", "https://stripe.example/pay");

    // 2. Same-request encryptHistory(false) override & same-request flash
    const pub = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/public-page");
    pub.assertOk().assertJsonPath("flash.notice", "Immediate toast");
    assert.equal("encryptHistory" in pub.json<Record<string, unknown>>(), false);

    // 3. POST -> clearHistory + preserveFragment + flash -> Redirect -> GET consumes once
    const logoutRes = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .post("/logout");
    logoutRes.assertStatus(302).assertHeader("Location", "/login");

    const loginRes = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/login");
    loginRes
      .assertOk()
      .assertJsonPath("encryptHistory", true)
      .assertJsonPath("clearHistory", true)
      .assertJsonPath("preserveFragment", true)
      .assertJsonPath("flash.status", "Signed out");

    // Subsequent GET no longer has clearHistory / preserveFragment / flash
    const loginAgain = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .get("/login");
    loginAgain.assertOk().assertJsonPath("encryptHistory", true);
    const againJson = loginAgain.json<Record<string, unknown>>();
    assert.equal("clearHistory" in againJson, false);
    assert.equal("preserveFragment" in againJson, false);
    assert.equal("flash" in againJson, false);

    // 4. ValidationException on Inertia POST flashes errors & redirects back; X-Inertia-Error-Bag scopes errors
    const invalidPost = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Error-Bag": "createUser",
        Referer: "/settings",
      })
      .post("/users");
    invalidPost.assertStatus(302).assertHeader("Location", "/settings");

    const settingsWithBag = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Error-Bag": "createUser",
      })
      .get("/settings");
    settingsWithBag.assertOk().assertJsonPath("props.errors", {
      createUser: { email: "Email is required" },
    });

    // Named error bag via Redirect.withErrors(errors, "updateProfile")
    const profilePost = await client.post("/profile");
    profilePost.assertStatus(302).assertHeader("Location", "/settings");

    const settingsProfile = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v3",
        "X-Inertia-Error-Bag": "updateProfile",
      })
      .get("/settings");
    settingsProfile.assertOk().assertJsonPath("props.errors", {
      updateProfile: { name: "Name is too short" },
    });

    // 5. PUT redirect with URL hash fragment turns into 409 X-Inertia-Redirect
    const putFragment = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v3" })
      .put("/items/1");
    putFragment.assertStatus(409).assertHeader("X-Inertia-Redirect", "/items#saved");

    await app.close();
  });

  it("integrates with @tarvajs/core Router.inertia(...) and renders <head> prop tags in root HTML shell", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) =>
        m
          .append(
            inertiaMiddleware({
              version: "v-router",
              share: () => ({
                appName: Inertia.always("Tarva"),
              }),
            }),
          )
          .append((req, next) => {
            if (req.path === "/about") {
              Head.merge(
                Head.create()
                  .title("About Us")
                  .description("Built with Tarva"),
              );
            }
            return next(req);
          }),
      )
      .withRouting((r) => {
        // Core Router.inertia(...) route
        r.inertia("/about", "Marketing/About", { teamSize: 12 });

        // Standard Inertia.render route using Head.merge
        r.get("/docs", (req) => {
          Head.merge(
            Head.create()
              .title("Documentation")
              .canonical("https://tarva.dev/docs"),
          );
          return Inertia.render(req, "Docs/Show", { section: "inertia" });
        });
      })
      .build();

    const client = TestClient.of(app);

    // Core Router.inertia HTML shell renders <head> tags and shared props
    const aboutHtml = await client.get("/about");
    aboutHtml
      .assertOk()
      .assertSee('<title data-inertia="title">About Us</title>')
      .assertSee('<meta data-inertia="description" name="description" content="Built with Tarva">')
      .assertInertia("Marketing/About", (props, page) => {
        assert.equal(page["version"], "v-router");
        assert.equal(props["appName"], "Tarva");
        assert.equal(props["teamSize"], 12);
        assert.ok(Array.isArray(props["head"]));
      });

    // Inertia.render HTML shell renders <head> tags and exposes head prop on X-Inertia JSON visit
    const docsHtml = await client.get("/docs");
    docsHtml
      .assertOk()
      .assertSee('<title data-inertia="title">Documentation</title>')
      .assertSee('<link data-inertia="canonical" rel="canonical" href="https://tarva.dev/docs">');

    const docsJson = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v-router" })
      .get("/docs");
    docsJson
      .assertOk()
      .assertJsonPath("props.section", "inertia")
      .assertJsonPath("props.head", [
        '<title data-inertia="title">Documentation</title>',
        '<link data-inertia="canonical" rel="canonical" href="https://tarva.dev/docs">',
      ]);

    await app.close();
  });

  it("renders SSR HTML via INERTIA_SSR / INERTIA_SSR_URL, respects withoutSsr(), and gracefully falls back to CSR on failure/timeout", async () => {
    let mode: "ok" | "error" | "timeout" = "ok";
    let lastReceivedComponent = "";

    const ssrServer = http.createServer((req, res) => {
      if (req.method !== "POST" || req.url !== "/render") {
        res.writeHead(404).end();
        return;
      }
      const chunks: Buffer[] = [];
      req.on("data", (chunk: Buffer) => chunks.push(chunk));
      req.on("end", () => {
        const body = JSON.parse(Buffer.concat(chunks).toString("utf8")) as {
          component: string;
        };
        lastReceivedComponent = body.component;

        if (mode === "error") {
          res.writeHead(500, { "Content-Type": "text/plain" }).end("SSR crash");
          return;
        }
        if (mode === "timeout") {
          const t = setTimeout(() => {
            if (!res.writableEnded) {
              res.writeHead(200, { "Content-Type": "application/json" }).end("{}");
            }
          }, 500);
          t.unref();
          return;
        }

        res.writeHead(200, { "Content-Type": "application/json" }).end(
          JSON.stringify({
            head: [
              '<title data-inertia="title">SSR Duplicate Title</title>',
              '<meta data-inertia="ssr-meta" name="generator" content="tarva-ssr">',
            ],
            body: `<div id="app" data-ssr="true"><h1>SSR:${body.component}</h1></div>`,
          }),
        );
      });
    });

    await new Promise<void>((resolve) => ssrServer.listen(0, "127.0.0.1", resolve));
    const addr = ssrServer.address();
    assert.ok(addr && typeof addr === "object");
    const ssrUrl = `http://127.0.0.1:${addr.port}`;

    try {
      const app = Application.configure(
        Env.of({
          APP_ENV: "testing",
          INERTIA_SSR: "true",
          INERTIA_SSR_URL: ssrUrl,
        }),
      )
        .withMiddleware((m) =>
          m.append(
            inertiaMiddleware({
              version: "v-ssr",
              ssr: InertiaSsr.fromEnv(
                {
                  bool: (k) => k === "INERTIA_SSR",
                  string: (_k, d = "") => ssrUrl || d,
                },
                { timeoutMs: 80 },
              ),
            }),
          ),
        )
        .withRouting((r) => {
          r.get("/ssr-page", (req) => {
            Head.setTitle("Server Title");
            return Inertia.render(req, "Marketing/Home", { hero: "Fast" });
          });
          r.get("/client-only", (req) => {
            Inertia.withoutSsr();
            return Inertia.render(req, "Canvas/Editor", { tools: 4 });
          });
        })
        .build();

      const client = TestClient.of(app);

      // 1. SSR succeeds: body comes from SSR server, server <title> wins dedupe, foreign SSR meta appended
      const ssrOk = await client.get("/ssr-page");
      ssrOk
        .assertOk()
        .assertSee('data-ssr="true"')
        .assertSee("<h1>SSR:Marketing/Home</h1>")
        .assertSee('<title data-inertia="title">Server Title</title>')
        .assertSee('<meta data-inertia="ssr-meta" name="generator" content="tarva-ssr">');
      assert.ok(!ssrOk.text().includes("SSR Duplicate Title"));
      assert.equal(lastReceivedComponent, "Marketing/Home");

      // 2. Inertia.withoutSsr() skips SSR and emits standard CSR data-page shell
      const noSsr = await client.get("/client-only");
      noSsr
        .assertOk()
        .assertSee('id="app"')
        .assertInertia("Canvas/Editor", (props) => {
          assert.equal(props["tools"], 4);
        });
      assert.ok(!noSsr.text().includes('data-ssr="true"'));

      // 3. SSR 500 error -> automatic graceful CSR fallback
      mode = "error";
      const ssrErrFallback = await client.get("/ssr-page");
      ssrErrFallback
        .assertOk()
        .assertInertia("Marketing/Home", (props) => {
          assert.equal(props["hero"], "Fast");
        });
      assert.ok(!ssrErrFallback.text().includes('data-ssr="true"'));

      // 4. SSR timeout -> automatic graceful CSR fallback
      mode = "timeout";
      const ssrTimeoutFallback = await client.get("/ssr-page");
      ssrTimeoutFallback
        .assertOk()
        .assertInertia("Marketing/Home", (props) => {
          assert.equal(props["hero"], "Fast");
        });

      await app.close();

      // 5. Auto-detection of INERTIA_SSR + INERTIA_SSR_URL from Application Env with zero ssr option
      mode = "ok";
      const envAutoApp = Application.configure(
        Env.of({
          APP_ENV: "testing",
          INERTIA_SSR: "true",
          INERTIA_SSR_URL: ssrUrl,
        }),
      )
        .withMiddleware((m) => m.append(inertiaMiddleware({ version: "v-auto" })))
        .withRouting((r) => {
          r.get("/auto-ssr", () => Inertia.render("Auto/Page", { ready: true }));
        })
        .build();

      const autoRes = await TestClient.of(envAutoApp).get("/auto-ssr");
      autoRes.assertOk().assertSee("<h1>SSR:Auto/Page</h1>");
      await envAutoApp.close();
    } finally {
      ssrServer.closeAllConnections?.();
      ssrServer.close();
    }
  });
});
