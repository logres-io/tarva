import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Context,
  corsForOrigins,
  Current,
  Datastar,
  Env,
  handleCors,
  healthCheck,
  HttpException,
  MaintenanceMode,
  MutableClock,
  securityHeaders,
  SeroniRequest,
  SeroniResponse,
  serveBytesWithRange,
  ServiceKey,
  trustHosts,
  TrustProxies,
} from "@seroni/core";
import { TestClient } from "@seroni/testing";

describe("@seroni/core HTTP, scope, middleware, and Datastar 1.0.5", () => {
  it("isolates AsyncLocalStorage services & Context across concurrent requests and routes", async () => {
    const GREETER = ServiceKey.create<string>("greeter");
    const clock = new MutableClock("2026-06-01T12:00:00Z");

    const app = Application.configure(Env.of({ APP_ENV: "testing", APP_NAME: "SeroniTS" }))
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
          return SeroniResponse.json({
            greeting: `${GREETER.get()} ${req.param("name")}`,
            ctx: Context.get("user"),
            route: Current.request().routeName,
          });
        }).name("greet.show");

        r.get("/admin", () => SeroniResponse.text("secret")).middleware("role:admin");
        r.fallback(() => SeroniResponse.html("<h1>SPA Fallback</h1>"));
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

  it("enforces CORS, TrustProxies, TrustHosts, SecurityHeaders, HealthCheck, MaintenanceMode, and ByteRanges", async () => {
    let dbOk = true;
    const maintenance = new MaintenanceMode();
    const payload = new TextEncoder().encode("0123456789abcdefghij");

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => {
        m.append(handleCors(corsForOrigins("https://app.seroni.dev", "*.preview.seroni.dev")));
        m.append(TrustProxies.of("10.0.0.1"));
        m.append(trustHosts("seroni.dev", "*.seroni.dev"));
        m.append(maintenance.middleware());
        m.append(securityHeaders({ frameOptions: "DENY", hsts: "max-age=31536000" }));
      })
      .withRouting((r) => {
        r.get("/up", healthCheck({ db: () => { if (!dbOk) throw new Error("offline"); } }));
        r.get("/who", (req) =>
          SeroniResponse.text(`${TrustProxies.clientIp(req)}|${TrustProxies.scheme()}|${TrustProxies.host(req)}`),
        );
        r.get("/range", (req) => serveBytesWithRange(req, payload, "text/plain"));
      })
      .build();

    const client = TestClient.of(app).withHeader("Host", "seroni.dev");

    // CORS preflight
    const preflight = await client
      .withHeaders({ Origin: "https://app.seroni.dev", "Access-Control-Request-Method": "POST" })
      .options("/up");
    preflight.assertStatus(204).assertHeader("Access-Control-Allow-Origin", "https://app.seroni.dev");

    // Trusted proxy honored; untrusted client spoof ignored
    const viaProxy = await TestClient.of(app)
      .withIp("10.0.0.1")
      .withHeaders({
        Host: "internal.local",
        "X-Forwarded-For": "203.0.113.5, 10.0.0.1",
        "X-Forwarded-Proto": "https",
        "X-Forwarded-Host": "api.seroni.dev",
      })
      .get("/who");
    viaProxy.assertOk().assertSee("203.0.113.5|https|api.seroni.dev");

    const spoofed = await TestClient.of(app)
      .withIp("198.51.100.77")
      .withHeaders({ Host: "seroni.dev", "X-Forwarded-For": "1.2.3.4", "X-Forwarded-Proto": "https" })
      .get("/who");
    spoofed.assertOk().assertSee("198.51.100.77|http|seroni.dev");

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
      .withServices(LABEL, () => "Seroni Live")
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
      .assertSee("event: datastar-patch-elements\ndata: elements <div id=\"out\">Seroni Live: hello</div>\n\n")
      .assertSee("event: datastar-patch-signals\ndata: onlyIfMissing true\ndata: signals {\"done\":true}\n\n")
      .assertSee("event: datastar-patch-elements\ndata: selector #stale\ndata: mode remove\n\n")
      .assertSee("window.location.assign(&quot;/done&quot;); el.remove()")
      .assertSee(": ping\n\n");

    // Oversized POST signals rejected with 413
    const huge = SeroniRequest.of("POST", "/stream", { body: new Uint8Array(Datastar.MAX_SIGNAL_BYTES + 1) });
    assert.throws(() => Datastar.signals(huge), (err: unknown) => err instanceof HttpException && err.status === 413);

    await app.close();
  });
});
