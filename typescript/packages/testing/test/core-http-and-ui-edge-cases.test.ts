import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Config,
  ConfigError,
  Context,
  Datastar,
  Env,
  HttpException,
  Logger,
  MaintenanceMode,
  MutableClock,
  TarvaRequest,
  TarvaResponse,
  TrustProxies,
  ValidationException,
  corsForOrigins,
  handleCors,
  securityHeaders,
  serveBytesWithRange,
  trustHosts,
} from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";
import { Kit, UiAssets, ViewCsp } from "../../ui/dist/index.js";

const XSS_SCRIPT = "<script>alert(1)</script>";
const XSS_ATTR = '" onmouseover="alert(1)';

function assertNoRawXss(htmlStr: string, componentName: string): void {
  assert.ok(
    !htmlStr.includes("<script>alert(1)</script>"),
    `Raw <script> payload leaked in Kit.${componentName}: ${htmlStr}`,
  );
  assert.ok(
    !htmlStr.includes('" onmouseover="alert(1)'),
    `Unescaped attribute breakout leaked in Kit.${componentName}: ${htmlStr}`,
  );
}

describe("@tarvajs/core & @tarvajs/ui — HTTP, Config, Logging, Datastar & Kit XSS Edge Cases", () => {
  describe("Config & Env.parseDotEnv", () => {
    it("lets a quoted value run over several lines", () => {
      const env = Env.parseDotEnv(
        'KEY="-----BEGIN KEY-----\r\nabc=#1\r\n\r\n-----END KEY-----"\r\nONE=\'a\r\nb\'\r\nLAST=1\r\n',
      );
      assert.equal(env.get("KEY"), "-----BEGIN KEY-----\nabc=#1\n\n-----END KEY-----");
      assert.equal(env.get("ONE"), "a\nb");
      assert.equal(env.get("LAST"), "1");
    });

    it("parses comments, blank lines, export prefix, quotes, and embedded '=' signs", () => {
      const env = Env.parseDotEnv(`
        # Comment line
        APP_NAME="Tarva App"
        export APP_ENV='production'
        DATABASE_URL=postgres://user:p=ss@localhost/db?sslmode=require
        INVALID_LINE_WITHOUT_EQUALS
        =emptykey
        BLANK_VAL=
      `);

      assert.equal(env.get("APP_NAME"), "Tarva App");
      assert.equal(env.get("APP_ENV"), "production");
      assert.equal(env.get("DATABASE_URL"), "postgres://user:p=ss@localhost/db?sslmode=require");
      assert.equal(env.has("INVALID_LINE_WITHOUT_EQUALS"), false);
      assert.equal(env.get("BLANK_VAL"), "");
    });

    it("Config.require, Config.int, and Config.bool enforce types and throw ConfigError on invalid values", () => {
      const cfg = new Config(
        Env.of({
          EMPTY: "",
          BAD_INT: "not-a-number",
          BAD_BOOL: "maybe",
          YES_BOOL: "yes",
          NO_BOOL: "no",
          ONE_BOOL: "1",
          ZERO_BOOL: "0",
          PORT: "8080",
        }),
      );

      assert.throws(() => cfg.require("MISSING"), ConfigError);
      assert.throws(() => cfg.require("EMPTY"), ConfigError);
      assert.equal(cfg.int("PORT", 3000), 8080);
      assert.equal(cfg.int("MISSING_PORT", 3000), 3000);
      assert.throws(() => cfg.int("BAD_INT", 3000), ConfigError);

      assert.equal(cfg.bool("YES_BOOL", false), true);
      assert.equal(cfg.bool("NO_BOOL", true), false);
      assert.equal(cfg.bool("ONE_BOOL", false), true);
      assert.equal(cfg.bool("ZERO_BOOL", true), false);
      assert.throws(() => cfg.bool("BAD_BOOL", false), ConfigError);
    });
  });

  describe("Logger & Context", () => {
    it("filters log entries below configured minimum level including 'off'", () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const lines: string[] = [];
      const warnLogger = new Logger("warn", "text", clock, { write: (l) => lines.push(l) });

      warnLogger.debug("ignored-debug");
      warnLogger.info("ignored-info");
      warnLogger.warn("kept-warn");
      warnLogger.error("kept-error");

      assert.equal(lines.length, 2);
      assert.match(lines[0]!, /WARN\s+kept-warn/);
      assert.match(lines[1]!, /ERROR\s+kept-error/);

      const offLines: string[] = [];
      const offLogger = new Logger("off", "json", clock, { write: (l) => offLines.push(l) });
      offLogger.error("silenced");
      assert.equal(offLines.length, 0);
    });

    it("automatically emits visible ambient Context fields while omitting hidden Context fields", () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const lines: string[] = [];
      const logger = new Logger("info", "json", clock, { write: (l) => lines.push(l) });
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .build();

      app.call(() => {
        Context.add("tenant_id", "acme");
        Context.addHidden("api_secret", "super-secret");
        logger.info("order created", { order_id: 42 });
      });

      assert.equal(lines.length, 1);
      const parsed = JSON.parse(lines[0]!) as Record<string, unknown>;
      assert.equal(parsed["tenant_id"], "acme");
      assert.equal(parsed["order_id"], 42);
      assert.equal(parsed["api_secret"], undefined);
    });
  });

  describe("Router & Application HTTP Semantics", () => {
    it("excludes named group middleware on a route using withoutMiddleware()", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.alias("gate", (req, next) => {
            if (req.header("x-pass") !== "1") throw HttpException.unauthorized();
            return next(req);
          });
        })
        .withRouting((r) => {
          r.prefix("/api")
            .middleware("gate")
            .group((g) => {
              g.get("/private", () => TarvaResponse.json({ ok: true }));
              g.get("/health", () => TarvaResponse.json({ healthy: true })).withoutMiddleware("gate");
            });
        })
        .build();

      const client = TestClient.of(app);
      (await client.get("/api/private")).assertUnauthorized();
      (await client.withHeader("X-Pass", "1").get("/api/private")).assertOk();
      (await client.get("/api/health")).assertOk().assertJsonPath("healthy", true);
    });

    it("enforces maxBodyBytes returning 413 when exceeded and 200 at exact boundary", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.post("/upload", (req) => TarvaResponse.json({ size: req.body.byteLength })).maxBodyBytes(16);
        })
        .build();

      const exactReq = TarvaRequest.of("POST", "/upload", {
        body: new TextEncoder().encode("a".repeat(16)),
      });
      assert.equal((await app.handle(exactReq)).status, 200);

      const overReq = TarvaRequest.of("POST", "/upload", {
        body: new TextEncoder().encode("a".repeat(17)),
      });
      assert.equal((await app.handle(overReq)).status, 413);
    });

    it("composes nested route groups with prefixes and middleware in outer-to-inner order", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.prefix("/v1")
            .middleware(async (req, next) => {
              const res = await next(req);
              return res.withHeader("X-Trace", `outer>${res.header("x-trace") ?? ""}`);
            })
            .group((g1) => {
              g1.prefix("/billing")
                .middleware(async (req, next) => {
                  const res = await next(req);
                  return res.withHeader("X-Trace", `inner>${res.header("x-trace") ?? ""}`);
                })
                .group((g2) => {
                  g2.get("/invoices", () => TarvaResponse.text("ok").withHeader("X-Trace", "handler"));
                });
            });
        })
        .build();

      const client = TestClient.of(app);
      const res = await client.get("/v1/billing/invoices");
      res.assertOk().assertHeader("X-Trace", "outer>inner>handler");
    });

    it("strips response body on HEAD requests while keeping status and headers", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.get("/doc", () => TarvaResponse.text("hello world").withHeader("X-Custom", "yes"));
        })
        .build();

      const headRes = await app.handle(TarvaRequest.of("HEAD", "/doc"));
      assert.equal(headRes.status, 200);
      assert.equal(headRes.header("x-custom"), "yes");
      assert.equal((await headRes.bodyBytes()).byteLength, 0);
    });

    it("propagates caller-provided X-Request-Id and generates one when omitted", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.get("/ping", () => TarvaResponse.text("pong"));
        })
        .build();

      const client = TestClient.of(app);
      const echoed = await client.withHeader("X-Request-Id", "req-custom-123").get("/ping");
      echoed.assertOk().assertHeader("X-Request-Id", "req-custom-123");

      const generated = await client.get("/ping");
      generated.assertOk();
      assert.match(generated.header("x-request-id") ?? "", /^[0-9a-f-]{36}$/i);
    });

    it("redacts 500 error details when APP_DEBUG=false and exposes them when APP_DEBUG=true", async () => {
      const makeApp = (debug: string) =>
        Application.configure(Env.of({ APP_ENV: "production", APP_DEBUG: debug }))
          .withRouting((r) => {
            r.get("/api/boom", () => {
              throw new Error("db password leaked!");
            });
            r.get("/web/boom", () => {
              throw new Error("internal stack detail!");
            });
          })
          .build();

      const prod = TestClient.of(makeApp("false"));
      const prodJson = await prod.get("/api/boom");
      prodJson.assertStatus(500).assertJsonPath("message", "Server Error");
      assert.equal(prodJson.json<Record<string, unknown>>()["error"], undefined);
      const prodHtml = await prod.get("/web/boom");
      prodHtml.assertStatus(500);
      assert.ok(!prodHtml.text().includes("internal stack detail!"));

      const dev = TestClient.of(makeApp("true"));
      const devJson = await dev.get("/api/boom");
      devJson.assertStatus(500).assertJsonPath("error", "db password leaked!");
      const devHtml = await dev.get("/web/boom");
      devHtml.assertStatus(500);
      assert.ok(devHtml.text().includes("internal stack detail!"));
    });

    it("returns 405 Method Not Allowed with Allow header for mismatched HTTP methods", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.get("/only-get", () => TarvaResponse.text("ok"));
        })
        .build();

      const client = TestClient.of(app);
      const res = await client.delete("/only-get");
      res.assertStatus(405);
      assert.ok(res.header("allow")?.includes("GET"));
    });

    it("HttpException.abortIf and abortUnless throw with exact status and message when triggered", () => {
      assert.doesNotThrow(() => HttpException.abortIf(false, 403, "no"));
      assert.throws(
        () => HttpException.abortIf(true, 403, "denied"),
        (err: unknown) => err instanceof HttpException && err.status === 403 && err.message === "denied",
      );

      assert.doesNotThrow(() => HttpException.abortUnless(true, 404, "missing"));
      assert.throws(
        () => HttpException.abortUnless(false, 404, "missing"),
        (err: unknown) => err instanceof HttpException && err.status === 404 && err.message === "missing",
      );
    });
  });

  describe("Production Middleware (CORS, TrustProxies, TrustHosts, SecurityHeaders, MaintenanceMode, ByteRanges)", () => {
    it("CORS omits Access-Control-Allow-Origin for disallowed origins", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(handleCors(corsForOrigins("https://trusted.example.test")));
        })
        .withRouting((r) => {
          r.get("/api/data", () => TarvaResponse.json({ ok: true }));
        })
        .build();

      const client = TestClient.of(app);
      const denied = await client.withHeader("Origin", "https://evil.example.test").get("/api/data");
      denied.assertOk();
      assert.equal(denied.header("access-control-allow-origin"), undefined);

      const allowed = await client.withHeader("Origin", "https://trusted.example.test").get("/api/data");
      allowed.assertOk().assertHeader("Access-Control-Allow-Origin", "https://trusted.example.test");
    });

    it("TrustProxies ignores spoofed X-Forwarded-For and X-Forwarded-Proto from untrusted peers", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(TrustProxies.of("10.0.0.1"));
        })
        .withRouting((r) => {
          r.get("/whoami", (req) =>
            TarvaResponse.json({
              ip: TrustProxies.clientIp(req),
              scheme: TrustProxies.scheme(),
            }),
          );
        })
        .build();

      const spoofedReq = TarvaRequest.of("GET", "/whoami", {
        remoteAddress: "203.0.113.99",
        headers: { "X-Forwarded-For": "127.0.0.1", "X-Forwarded-Proto": "https" },
      });
      const spoofedRes = await app.handle(spoofedReq);
      assert.deepEqual(JSON.parse(await spoofedRes.bodyText()), {
        ip: "203.0.113.99",
        scheme: "http",
      });

      const proxiedReq = TarvaRequest.of("GET", "/whoami", {
        remoteAddress: "10.0.0.1",
        headers: { "X-Forwarded-For": "198.51.100.4, 10.0.0.1", "X-Forwarded-Proto": "https" },
      });
      const proxiedRes = await app.handle(proxiedReq);
      assert.deepEqual(JSON.parse(await proxiedRes.bodyText()), {
        ip: "198.51.100.4",
        scheme: "https",
      });
    });

    it("trustHosts rejects untrusted Host headers with 400 and securityHeaders attaches hardening headers", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(trustHosts("app.tarva.test", "*.tarva.test"));
          m.append(securityHeaders({ frameOptions: "DENY", hsts: "max-age=31536000" }));
        })
        .withRouting((r) => {
          r.get("/ok", () => TarvaResponse.text("ok"));
        })
        .build();

      const client = TestClient.of(app);
      (await client.withHeader("Host", "evil.attacker.test").get("/ok")).assertStatus(400);
      const ok = await client.withHeader("Host", "sub.tarva.test:8080").get("/ok");
      ok.assertOk()
        .assertHeader("X-Content-Type-Options", "nosniff")
        .assertHeader("X-Frame-Options", "DENY")
        .assertHeader("Strict-Transport-Security", "max-age=31536000");
    });

    it("MaintenanceMode rejects forged bypass cookies and emits JSON 503 with Retry-After", async () => {
      const maint = new MaintenanceMode();
      maint.down(120, "real-secret-token");

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(maint.middleware());
        })
        .withRouting((r) => {
          r.get("/api/orders", () => TarvaResponse.json({ orders: [] }));
        })
        .build();

      const client = TestClient.of(app);
      const forged = await client
        .withCookie(MaintenanceMode.BYPASS_COOKIE, "0".repeat(64))
        .get("/api/orders");
      forged
        .assertStatus(503)
        .assertHeader("Retry-After", "120")
        .assertJsonPath("message", "Service Unavailable");
    });

    it("ByteRanges serves open-ended 'bytes=5-' and suffix 'bytes=-4' ranges with 206", async () => {
      const payload = new TextEncoder().encode("0123456789");
      const openReq = TarvaRequest.of("GET", "/file", { headers: { Range: "bytes=5-" } });
      const openRes = serveBytesWithRange(openReq, payload, "text/plain");
      assert.equal(openRes.status, 206);
      assert.equal(openRes.header("content-range"), "bytes 5-9/10");
      assert.equal(await openRes.bodyText(), "56789");

      const suffixReq = TarvaRequest.of("GET", "/file", { headers: { Range: "bytes=-4" } });
      const suffixRes = serveBytesWithRange(suffixReq, payload, "text/plain");
      assert.equal(suffixRes.status, 206);
      assert.equal(suffixRes.header("content-range"), "bytes 6-9/10");
      assert.equal(await suffixRes.bodyText(), "6789");
    });

    it("ByteRanges returns 416 Range Not Satisfiable on invalid syntax or out-of-bounds range", () => {
      const payload = new TextEncoder().encode("0123456789");
      for (const badRange of ["bytes=abc", "bytes=50-60", "bytes=8-2", "bytes=-0"]) {
        const req = TarvaRequest.of("GET", "/file", { headers: { Range: badRange } });
        const res = serveBytesWithRange(req, payload, "text/plain");
        assert.equal(res.status, 416, `Expected 416 for Range: ${badRange}`);
        assert.equal(res.header("content-range"), "bytes */10");
      }
    });
  });

  describe("Datastar Hardening", () => {
    it("rejects open redirects (//evil.com, https://evil.com, CRLF) in SSE redirect and replaceUrl", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.get("/sse-redirect", (req) =>
            Datastar.stream(req, async (sse) => {
              const target = req.query("to") ?? "/";
              await sse.redirect(target);
            }),
          );
          r.get("/sse-replace", (req) =>
            Datastar.stream(req, async (sse) => {
              const target = req.query("to") ?? "/";
              await sse.replaceUrl(target);
            }),
          );
        })
        .build();

      for (const bad of ["//evil.com", "https://evil.com/phish", "javascript:alert(1)", "/ok\r\nevil"]) {
        const res1 = await app.handle(
          TarvaRequest.of("GET", `/sse-redirect?to=${encodeURIComponent(bad)}`),
        );
        await assert.rejects(() => res1.bodyText(), /must be local/);

        const res2 = await app.handle(
          TarvaRequest.of("GET", `/sse-replace?to=${encodeURIComponent(bad)}`),
        );
        await assert.rejects(() => res2.bodyText(), /must be local/);
      }
    });

    it("rejects invalid DOM IDs and XSS payloads in SSE focus() and closeDialog()", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.get("/sse-focus", (req) =>
            Datastar.stream(req, async (sse) => {
              await sse.focus(req.query("id") ?? "");
            }),
          );
          r.get("/sse-close", (req) =>
            Datastar.stream(req, async (sse) => {
              await sse.closeDialog(req.query("id") ?? "");
            }),
          );
        })
        .build();

      for (const badId of ["');alert(1)//", "1starts-with-digit", "<script>", "foo bar", ""]) {
        const res1 = await app.handle(
          TarvaRequest.of("GET", `/sse-focus?id=${encodeURIComponent(badId)}`),
        );
        await assert.rejects(() => res1.bodyText(), /invalid DOM element id/);

        const res2 = await app.handle(
          TarvaRequest.of("GET", `/sse-close?id=${encodeURIComponent(badId)}`),
        );
        await assert.rejects(() => res2.bodyText(), /invalid DOM element id/);
      }
    });

    it("Datastar.signals rejects malformed JSON with 422 and oversized payloads with 413", () => {
      const badJsonReq = TarvaRequest.of("POST", "/action", {
        body: new TextEncoder().encode("{not-json"),
      });
      assert.throws(() => Datastar.signals(badJsonReq), ValidationException);

      const missingQueryReq = TarvaRequest.of("GET", "/action");
      assert.throws(() => Datastar.signals(missingQueryReq), ValidationException);

      const hugeReq = TarvaRequest.of("POST", "/action", {
        body: new Uint8Array(Datastar.MAX_SIGNAL_BYTES + 1),
      });
      assert.throws(
        () => Datastar.signals(hugeReq),
        (err: unknown) => err instanceof HttpException && err.status === 413,
      );
    });
  });

  describe("UiAssets, ViewCsp & Kit Systematic XSS Sweep", () => {
    it("UiAssets returns 404 for missing assets and rejects path traversal attempts", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          UiAssets.mount(r);
        })
        .build();

      const client = TestClient.of(app);
      (await client.get("/_tarva/ui/nonexistent.js")).assertNotFound();
      (await client.get("/_tarva/ui/..%2Fpackage.json")).assertNotFound();
      assert.equal(UiAssets.get("../package.json"), undefined);
      assert.equal(UiAssets.get("..\\package.json"), undefined);
    });

    it("ViewCsp.generateNonce() produces distinct base64 nonces embedded in CSP headerValue()", () => {
      const n1 = ViewCsp.generateNonce();
      const n2 = ViewCsp.generateNonce();
      assert.notEqual(n1, n2);
      assert.ok(n1.length >= 20);

      const header = ViewCsp.headerValue(n1);
      assert.ok(header.includes(`'nonce-${n1}'`));
      assert.ok(header.includes("frame-ancestors 'none'"));
    });

    it("XSS sweep: layout and chrome Kit components escape <script> and attribute breakouts", async () => {
      const cases: Array<[string, string]> = [
        ["document", Kit.document({ title: XSS_SCRIPT, lang: XSS_ATTR, themeClass: XSS_ATTR, body: XSS_SCRIPT }).value],
        ["page", await Kit.page({ title: XSS_SCRIPT, body: XSS_ATTR }).bodyText()],
        ["icon", Kit.icon(XSS_ATTR, XSS_ATTR).value],
        ["container", Kit.container({ maxWidth: XSS_ATTR, signals: XSS_ATTR, body: XSS_SCRIPT }).value],
        ["stack", Kit.stack(XSS_ATTR, XSS_SCRIPT).value],
        ["row", Kit.row({ gap: XSS_ATTR, justify: XSS_ATTR, body: XSS_SCRIPT }).value],
        ["grid", Kit.grid(2, XSS_ATTR, XSS_SCRIPT).value],
        [
          "appShell",
          Kit.appShell({
            brand: XSS_SCRIPT,
            subtitle: XSS_ATTR,
            nav: [{ label: XSS_SCRIPT, href: XSS_ATTR, icon: XSS_ATTR, active: true }],
            content: XSS_SCRIPT,
            footer: XSS_ATTR,
          }).value,
        ],
        [
          "pageHeader",
          Kit.pageHeader({
            title: XSS_SCRIPT,
            subtitle: XSS_ATTR,
            badges: XSS_SCRIPT,
            actions: XSS_ATTR,
          }).value,
        ],
        [
          "card",
          Kit.card({
            id: XSS_ATTR,
            title: XSS_SCRIPT,
            subtitle: XSS_ATTR,
            body: XSS_SCRIPT,
            actions: XSS_ATTR,
          }).value,
        ],
        ["statCard", Kit.statCard({ label: XSS_SCRIPT, value: XSS_SCRIPT, hint: XSS_ATTR }).value],
      ];

      for (const [name, rendered] of cases) {
        assertNoRawXss(rendered, name);
      }
    });

    it("XSS sweep: form control Kit components escape <script> and attribute breakouts", () => {
      const cases: Array<[string, string]> = [
        ["button", Kit.button({ label: XSS_SCRIPT, datastarOnClick: XSS_ATTR }).value],
        [
          "input",
          Kit.input({
            name: XSS_ATTR,
            type: XSS_ATTR,
            value: XSS_ATTR,
            placeholder: XSS_ATTR,
            style: XSS_ATTR,
          }).value,
        ],
        [
          "textarea",
          Kit.textarea({
            name: XSS_ATTR,
            value: XSS_SCRIPT,
            placeholder: XSS_ATTR,
          }).value,
        ],
        [
          "select",
          Kit.select({
            name: XSS_ATTR,
            style: XSS_ATTR,
            options: [{ value: XSS_ATTR, label: XSS_SCRIPT, selected: true }],
          }).value,
        ],
        [
          "checkbox",
          Kit.checkbox({
            name: XSS_ATTR,
            label: XSS_SCRIPT,
            datastarOnChange: XSS_ATTR,
            checked: true,
          }).value,
        ],
        [
          "field",
          Kit.field({
            label: XSS_SCRIPT,
            hint: XSS_SCRIPT,
            error: XSS_SCRIPT,
            control: XSS_ATTR,
          }).value,
        ],
      ];

      for (const [name, rendered] of cases) {
        assertNoRawXss(rendered, name);
      }
    });

    it("XSS sweep: feedback and navigation Kit components escape <script> and attribute breakouts", () => {
      const cases: Array<[string, string]> = [
        ["badge", Kit.badge(`${XSS_SCRIPT}${XSS_ATTR}`).value],
        ["alert", Kit.alert({ title: XSS_SCRIPT, message: `${XSS_SCRIPT}${XSS_ATTR}` }).value],
        ["emptyState", Kit.emptyState({ title: XSS_SCRIPT, description: XSS_ATTR, action: XSS_SCRIPT }).value],
        [
          "breadcrumb",
          Kit.breadcrumb([
            { label: XSS_SCRIPT, href: XSS_ATTR },
            { label: XSS_ATTR },
          ]).value,
        ],
        [
          "tabs",
          Kit.tabs([
            { label: XSS_SCRIPT, href: XSS_ATTR, active: true },
            { label: XSS_SCRIPT, datastarOnClick: XSS_ATTR },
          ]).value,
        ],
        ["progress", Kit.progress(50, `${XSS_SCRIPT}${XSS_ATTR}`).value],
        ["spinner", Kit.spinner(`${XSS_SCRIPT}${XSS_ATTR}`).value],
        ["skeleton", Kit.skeleton(XSS_ATTR, XSS_ATTR).value],
      ];

      for (const [name, rendered] of cases) {
        assertNoRawXss(rendered, name);
      }
    });

    it("XSS sweep: overlay, code, pagination, and table Kit components escape <script> and attribute breakouts", () => {
      const cases: Array<[string, string]> = [
        ["codeBlock", Kit.codeBlock(XSS_SCRIPT, XSS_ATTR).value],
        [
          "dialog",
          Kit.dialog({
            id: XSS_ATTR,
            title: XSS_SCRIPT,
            body: XSS_SCRIPT,
            footer: XSS_ATTR,
          }).value,
        ],
        ["pagination", Kit.pagination({ currentPage: 2, lastPage: 5, basePath: XSS_ATTR }).value],
        ["table", Kit.table([XSS_SCRIPT, XSS_ATTR], [[XSS_SCRIPT, XSS_ATTR]]).value],
      ];

      for (const [name, rendered] of cases) {
        assertNoRawXss(rendered, name);
      }
    });

    it("covers every exported Kit.* component in the XSS sweep without omission", () => {
      const swept = new Set([
        "document",
        "page",
        "icon",
        "container",
        "stack",
        "row",
        "grid",
        "appShell",
        "pageHeader",
        "card",
        "statCard",
        "badge",
        "button",
        "input",
        "textarea",
        "select",
        "checkbox",
        "field",
        "alert",
        "emptyState",
        "breadcrumb",
        "tabs",
        "progress",
        "spinner",
        "skeleton",
        "codeBlock",
        "dialog",
        "pagination",
        "table",
      ]);
      const actualKeys = Object.keys(Kit).sort();
      assert.deepEqual(actualKeys, [...swept].sort());
      assert.ok(actualKeys.length >= 26);
    });
  });
});
