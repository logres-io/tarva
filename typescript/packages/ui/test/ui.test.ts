import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, SeroniResponse } from "@seroni/core";
import { MemoryQueueDriver, Tracer } from "@seroni/async";
import { TestClient } from "@seroni/testing";
import {
  ClientTheme,
  Inertia,
  Kit,
  LocaleResolver,
  MessageBundle,
  SeroniDashboard,
  ThemeTokens,
  ThemeValues,
  UiAssets,
  html,
  inertiaMiddleware,
} from "@seroni/ui";

describe("@seroni/ui — Assets, Theme, i18n, XSS-safe Kit, SeroniDashboard, and Inertia v3", () => {
  it("auto-escapes untrusted values in html templates and validates ThemeValues against tokens.json", () => {
    const xss = '<script>alert("xss")</script>';
    const rendered = html`<div title="${xss}">${xss}</div>`.value;
    assert.ok(!rendered.includes("<script>"));
    assert.ok(rendered.includes("&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt;"));

    assert.ok(ThemeTokens.all().length > 50);
    assert.equal(ThemeTokens.isValid("--primary"), true);
    assert.equal(ThemeTokens.isValid("--made-up-token"), false);

    const theme = new ThemeValues({ "--primary": "#0f766e" }, { "--primary": "#2dd4bf" });
    assert.ok(theme.toCss().includes(":root { --primary: #0f766e; }"));
    assert.ok(theme.toCss().includes(".dark { --primary: #2dd4bf; }"));

    assert.throws(() => new ThemeValues({ "--not-a-token": "#fff" }), /Unknown Seroni design token/);
    assert.throws(() => new ThemeValues({ "--primary": "#fff; body{display:none}" }), /Unsafe CSS value/);
  });

  it("loads builtin en/af i18n bundles with interpolation and serves static UI assets with ETag + 304", async () => {
    const bundle = new MessageBundle();
    const en = bundle.forLocale("en");
    const af = bundle.forLocale("af");
    assert.equal(en.t("kit.dialog.cancel"), "Cancel");
    assert.equal(en.t("kit.diagram.source_label", { label: "Flow" }), "Flow source");
    assert.ok(af.t("kit.dialog.cancel").length > 0);
    assert.notEqual(af.t("kit.dialog.cancel"), "kit.dialog.cancel");

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        UiAssets.mount(r);
        r.get("/locale", (req) =>
          SeroniResponse.json({
            locale: LocaleResolver.resolve(req),
            theme: ClientTheme.resolve(req),
          }),
        );
      })
      .build();

    const client = TestClient.of(app);
    const css = await client.get("/_seroni/ui/kit.css");
    css.assertOk();
    assert.ok(css.text().length > 10_000);
    const etag = css.header("ETag")!;
    assert.ok(etag);
    assert.ok(css.header("Cache-Control")?.includes("immutable"));

    const notMod = await client.withHeader("If-None-Match", etag).get("/_seroni/ui/kit.css");
    notMod.assertStatus(304);

    const ds = await client.get("/_seroni/ui/datastar.js");
    ds.assertOk();
    assert.ok(ds.bytes().byteLength > 10_000);

    const loc = await client
      .withHeaders({ "Accept-Language": "af-ZA,af;q=0.9,en;q=0.8" })
      .getJson("/locale?theme=dark");
    loc.assertOk().assertJsonPath("locale", "af").assertJsonPath("theme", "dark");
  });

  it("renders SeroniDashboard with Datastar 1.0.5 SSE live metrics, routes, traces, and failed job retry/flush", async () => {
    const queue = new MemoryQueueDriver();
    await queue.recordFailure({
      id: "fail-1",
      queue: "default",
      jobName: "SendInvoiceJob",
      payload: { invoiceId: 99 },
      error: "SMTP timeout",
      failedAt: "2026-12-14T10:00:00Z",
    });
    const tracer = new Tracer();
    const dashboard = new SeroniDashboard({
      healthProbes: { db: () => {} },
      queue,
      tracer,
    });

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(tracer.middleware()))
      .withRouting((r) => {
        dashboard.mount(r);
        r.get("/hello", () => Kit.page({ title: "Hello", body: Kit.card({ title: "Hi", body: "World" }) }));
      })
      .build();

    const client = TestClient.of(app);

    const overview = await client.get("/_seroni");
    overview
      .assertOk()
      .assertSee("System Overview")
      .assertSee("healthy")
      .assertSee("datastar.js");
    assert.ok(overview.header("Content-Security-Policy")?.includes("default-src 'self'"));

    const routes = await client.get("/_seroni/routes");
    routes.assertOk().assertSee("/_seroni/live");

    // Datastar SSE live refresh
    const live = await client.withHeader("Datastar-Request", "true").get("/_seroni/live");
    live.assertOk().assertSee("event: datastar-patch-elements").assertSee("seroni-metrics");

    // Failed jobs panel & Datastar retry
    (await client.get("/_seroni/jobs")).assertOk().assertSee("SendInvoiceJob").assertSee("SMTP timeout");
    const retrySse = await client
      .withHeader("Datastar-Request", "true")
      .post("/_seroni/jobs/fail-1/retry");
    retrySse.assertOk().assertSee("No failed jobs recorded.");
    assert.equal((await queue.failedJobs()).length, 0);
    assert.equal(await queue.size("default"), 1);

    // Traces recorded from previous requests
    (await client.get("/_seroni/traces")).assertOk().assertSee("GET /_seroni");
  });

  it("implements Inertia v3 protocol (HTML initial load, X-Inertia JSON, defer/merge/optional/always, partial reloads, 409 version reload)", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) =>
        m.append(
          inertiaMiddleware({
            version: "v2026-12",
            share: () => ({
              auth: Inertia.always({ user: "Ada" }),
            }),
          }),
        ),
      )
      .withRouting((r) => {
        r.get("/projects", (req) =>
          Inertia.render(req, "Projects/Index", {
            title: "All Projects",
            items: Inertia.merge([{ id: 1 }]),
            stats: Inertia.defer(() => ({ revenue: 4200 }), "analytics"),
            secretAudit: Inertia.optional(() => "audit-log"),
          }),
        );
      })
      .build();

    const client = TestClient.of(app);

    // 1. Standard browser visit -> HTML shell with data-page JSON
    const initial = await client.get("/projects");
    initial.assertOk().assertSee('id="app"').assertSee("Projects/Index").assertHeader("Vary", "X-Inertia");

    // 2. X-Inertia JSON visit -> omits deferred & optional props, declares deferredProps & mergeProps
    const jsonVisit = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v2026-12" })
      .get("/projects");
    jsonVisit
      .assertOk()
      .assertHeader("X-Inertia", "true")
      .assertJsonPath("component", "Projects/Index")
      .assertJsonPath("props.auth.user", "Ada")
      .assertJsonPath("props.title", "All Projects")
      .assertJsonPath("deferredProps.analytics", ["stats"])
      .assertJsonPath("mergeProps", ["items"]);
    const p1 = jsonVisit.json<{ props: Record<string, unknown> }>();
    assert.equal("stats" in p1.props, false);
    assert.equal("secretAudit" in p1.props, false);

    // 3. Partial reload requests deferred + optional prop (always prop stays included!)
    const partial = await client
      .withHeaders({
        "X-Inertia": "true",
        "X-Inertia-Version": "v2026-12",
        "X-Inertia-Partial-Component": "Projects/Index",
        "X-Inertia-Partial-Data": "stats,secretAudit",
      })
      .get("/projects");
    partial
      .assertOk()
      .assertJsonPath("props.stats.revenue", 4200)
      .assertJsonPath("props.secretAudit", "audit-log")
      .assertJsonPath("props.auth.user", "Ada");
    const p2 = partial.json<{ props: Record<string, unknown> }>();
    assert.equal("title" in p2.props, false);

    // 4. Stale client asset version -> 409 with X-Inertia-Location
    const stale = await client
      .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": "v-old" })
      .get("/projects");
    stale.assertStatus(409).assertHeader("X-Inertia-Location", "/projects");
  });
});
