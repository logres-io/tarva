import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Config,
  Context,
  corsForOrigins,
  corsFromConfig,
  Current,
  Datastar,
  Env,
  handleCors,
  healthCheck,
  HttpException,
  MaintenanceMode,
  MutableClock,
  securityHeaders,
  TarvaRequest,
  TarvaResponse,
  serveBytesWithRange,
  ServiceKey,
  trustHosts,
  TrustProxies,
} from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/core HTTP, scope, middleware, and Datastar 1.0.5", () => {
  it("isolates AsyncLocalStorage services & Context across concurrent requests and routes", async () => {
    const GREETER = ServiceKey.create<string>("greeter");
    const clock = new MutableClock("2026-06-01T12:00:00Z");

    const app = Application.configure(Env.of({ APP_ENV: "testing", APP_NAME: "TarvaTS" }))
      .withClock(clock)
      .withServices(GREETER, () => "Hello")
      .withMiddleware((m) => {
        m.parameterized("role", (required) => (req, next) => {
          if (req.header("x-role") !== required) throw HttpException.forbidden();
          return next(req);
        });
      })
      .withRouting((r) => {
        r.get("/greet/{name}", async (req) => {
          Context.add("user", req.param("name"));
          await new Promise((res) => setTimeout(res, 5));
          return TarvaResponse.json({
            greeting: `${GREETER.get()} ${req.param("name")}`,
            ctx: Context.get("user"),
            route: Current.request().routeName,
          });
        }).name("greet.show");

        r.get("/admin", () => TarvaResponse.text("secret")).middleware("role:admin");
        r.fallback(() => TarvaResponse.html("<h1>SPA Fallback</h1>"));
      })
      .build();

    const client = TestClient.of(app);
    const [a, b] = await Promise.all([client.get("/greet/ada"), client.get("/greet/grace")]);
    a.assertOk().assertJsonPath("greeting", "Hello ada").assertJsonPath("ctx", "ada");
    b.assertOk().assertJsonPath("greeting", "Hello grace").assertJsonPath("ctx", "grace");

    // app.swap replaces a service cleanly
    const restore = app.swap(GREETER, "Howdy");
    (await client.get("/greet/linus")).assertOk().assertJsonPath("greeting", "Howdy linus");
    restore();

    // Parameterized middleware
    (await client.get("/admin")).assertStatus(403);
    (await client.withHeader("X-Role", "admin").get("/admin")).assertOk().assertSee("secret");

    // Method Not Allowed (405)
    const mna = await client.post("/greet/ada");
    mna.assertStatus(405);
    assert.ok(mna.header("Allow")?.includes("GET"));

    // Root fallback handles web paths but leaves /api alone (returns JSON 404)
    (await client.get("/some-spa-page")).assertOk().assertSee("SPA Fallback");
    (await client.get("/api/nonexistent")).assertNotFound().assertJsonPath("message", "Not Found");

    // Named URL generation
    assert.equal(app.routes().url("greet.show", { name: "ada lovelace" }), "/greet/ada%20lovelace");

    await app.close();
  });

  it("supports CORS glob/regex origin patterns, path scoping, and corsFromConfig", async () => {
    const env = Env.of({
      APP_ENV: "testing",
      CORS_ALLOWED_PATTERNS: "*localhost*,*inhanceapps.com*,^https?://127\\.0\\.0\\.1(:\\d+)?$",
      CORS_ALLOWED_ORIGINS: "/^https:\\/\\/.*\\.example\\.org$/",
      CORS_PATHS: "api/*,sanctum/csrf-cookie",
      CORS_ALLOWED_METHODS: "*",
      CORS_SUPPORTS_CREDENTIALS: "true",
      CORS_MAX_AGE: "600",
    });
    const app = Application.configure(env)
      .withMiddleware((m) => {
        m.prepend(handleCors(corsFromConfig(new Config(env))));
      })
      .withRouting((r) => {
        r.get("/api/ping", () => TarvaResponse.text("pong"));
        r.get("/up", () => TarvaResponse.text("ok"));
      })
      .build();

    const client = TestClient.of(app);

    const preflight = await client
      .withHeaders({
        Origin: "http://localhost:5173",
        "Access-Control-Request-Method": "PATCH",
        "Access-Control-Request-Headers": "Authorization, Content-Type",
      })
      .options("/api/ping");
    preflight
      .assertStatus(204)
      .assertHeader("Access-Control-Allow-Origin", "http://localhost:5173")
      .assertHeader("Access-Control-Allow-Credentials", "true")
      .assertHeader("Access-Control-Allow-Headers", "Authorization, Content-Type")
      .assertHeader("Access-Control-Max-Age", "600");
    assert.match(preflight.header("access-control-allow-methods") ?? "", /PATCH/);

    (await client.withHeader("Origin", "https://portal.inhanceapps.com").get("/api/ping"))
      .assertOk()
      .assertHeader("Access-Control-Allow-Origin", "https://portal.inhanceapps.com");

    (await client.withHeader("Origin", "http://127.0.0.1:8080").get("/api/ping"))
      .assertOk()
      .assertHeader("Access-Control-Allow-Origin", "http://127.0.0.1:8080");

    (await client.withHeader("Origin", "https://app.example.org").get("/api/ping"))
      .assertOk()
      .assertHeader("Access-Control-Allow-Origin", "https://app.example.org");

    const excluded = await client.withHeader("Origin", "http://localhost:5173").get("/up");
    excluded.assertOk();
    assert.equal(excluded.header("access-control-allow-origin"), undefined);

    const blocked = await client.withHeader("Origin", "https://evil.example").get("/api/ping");
    blocked.assertOk();
    assert.equal(blocked.header("access-control-allow-origin"), undefined);

    await app.close();
  });

  it("enforces CORS, TrustProxies, TrustHosts, SecurityHeaders, HealthCheck, MaintenanceMode, and ByteRanges", async () => {
    let dbOk = true;
    const maintenance = new MaintenanceMode();
    const payload = new TextEncoder().encode("0123456789abcdefghij");

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => {
        m.append(handleCors(corsForOrigins("https://app.tarva.dev", "*.preview.tarva.dev")));
        m.append(TrustProxies.of("10.0.0.1"));
        m.append(trustHosts("tarva.dev", "*.tarva.dev"));
        m.append(maintenance.middleware());
        m.append(securityHeaders({ frameOptions: "DENY", hsts: "max-age=31536000" }));
      })
      .withRouting((r) => {
        r.get("/up", healthCheck({ db: () => { if (!dbOk) throw new Error("offline"); } }));
        r.get("/who", (req) =>
          TarvaResponse.text(`${TrustProxies.clientIp(req)}|${TrustProxies.scheme()}|${TrustProxies.host(req)}`),
        );
        r.get("/range", (req) => serveBytesWithRange(req, payload, "text/plain"));
      })
      .build();

    const client = TestClient.of(app).withHeader("Host", "tarva.dev");

    // CORS preflight
    const preflight = await client
      .withHeaders({ Origin: "https://app.tarva.dev", "Access-Control-Request-Method": "POST" })
      .options("/up");
    preflight.assertStatus(204).assertHeader("Access-Control-Allow-Origin", "https://app.tarva.dev");

    // Trusted proxy honored; untrusted client spoof ignored
    const viaProxy = await TestClient.of(app)
      .withIp("10.0.0.1")
      .withHeaders({
        Host: "internal.local",
        "X-Forwarded-For": "203.0.113.5, 10.0.0.1",
        "X-Forwarded-Proto": "https",
        "X-Forwarded-Host": "api.tarva.dev",
      })
      .get("/who");
    viaProxy.assertOk().assertSee("203.0.113.5|https|api.tarva.dev");

    const spoofed = await TestClient.of(app)
      .withIp("198.51.100.77")
      .withHeaders({ Host: "tarva.dev", "X-Forwarded-For": "1.2.3.4", "X-Forwarded-Proto": "https" })
      .get("/who");
    spoofed.assertOk().assertSee("198.51.100.77|http|tarva.dev");

    // Untrusted host -> 400
    (await TestClient.of(app).withHeader("Host", "evil.example").get("/up")).assertStatus(400);

    // HealthCheck & SecurityHeaders
    const healthy = await client.get("/up");
    healthy.assertOk().assertJsonPath("status", "ok").assertHeader("X-Frame-Options", "DENY");
    dbOk = false;
    (await client.get("/up")).assertStatus(503).assertJsonPath("status", "degraded");
    dbOk = true;

    // MaintenanceMode with bypass cookie
    maintenance.down(60, "secret-bypass", "/up");
    (await client.get("/who")).assertStatus(503).assertHeader("Retry-After", "60");
    (await client.get("/up")).assertOk();
    (await client.get("/secret-bypass")).assertStatus(302);
    (await client.get("/who")).assertOk();
    maintenance.up();

    // ByteRanges: 206 bounded, open, suffix, and 416 out-of-bounds
    (await client.withHeader("Range", "bytes=0-4").get("/range"))
      .assertStatus(206)
      .assertHeader("Content-Range", "bytes 0-4/20")
      .assertSee("01234");
    (await client.withHeader("Range", "bytes=-4").get("/range"))
      .assertStatus(206)
      .assertHeader("Content-Range", "bytes 16-19/20")
      .assertSee("ghij");
    (await client.withHeader("Range", "bytes=99-120").get("/range"))
      .assertStatus(416)
      .assertHeader("Content-Range", "bytes */20");

    await app.close();
  });

  it("reads Datastar signals and emits Datastar 1.0.5 SSE patches with ambient scope", async () => {
    const LABEL = ServiceKey.create<string>("label");
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withServices(LABEL, () => "Tarva Live")
      .withRouting((r) => {
        r.get("/stream", (req) => {
          const sig = Datastar.signals<{ q: string }>(req);
          return Datastar.stream(req, async (sse) => {
            await sse.patchElements(`<div id="out">${LABEL.get()}: ${sig.q}</div>`);
            await sse.patchSignals({ done: true }, { onlyIfMissing: true });
            await sse.remove("#stale");
            await sse.redirect("/done");
            await sse.ping();
          });
        });
      })
      .build();

    const client = TestClient.of(app);
    const res = await client
      .withHeader("Datastar-Request", "true")
      .get('/stream?datastar={"q":"hello"}');
    res.assertOk();
    assert.ok(res.header("Content-Type")?.includes("text/event-stream"));
    res
      .assertSee("event: datastar-patch-elements\ndata: elements <div id=\"out\">Tarva Live: hello</div>\n\n")
      .assertSee("event: datastar-patch-signals\ndata: onlyIfMissing true\ndata: signals {\"done\":true}\n\n")
      .assertSee("event: datastar-patch-elements\ndata: selector #stale\ndata: mode remove\n\n")
      .assertSee("window.location.assign(&quot;/done&quot;); el.remove()")
      .assertSee(": ping\n\n");

    // Oversized POST signals rejected with 413
    const huge = TarvaRequest.of("POST", "/stream", { body: new Uint8Array(Datastar.MAX_SIGNAL_BYTES + 1) });
    assert.throws(() => Datastar.signals(huge), (err: unknown) => err instanceof HttpException && err.status === 413);

    await app.close();
  });
});
