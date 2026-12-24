import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Context,
  Current,
  Env,
  HttpException,
  MaintenanceMode,
  MiddlewareRegistry,
  MutableClock,
  ServiceKey,
  TarvaRequest,
  TarvaResponse,
  TrustProxies,
  isTerminableMiddleware,
  maintenanceMode,
  terminableMiddleware,
  trustProxies,
  type Middleware,
} from "@tarvajs/core";

function mwTag(label: string, trace: string[]): Middleware {
  const fn: Middleware = async (req, next) => {
    trace.push(`before:${label}`);
    const res = await next(req);
    trace.push(`after:${label}`);
    return res;
  };
  return fn;
}

describe("@tarvajs/core — Laravel Middleware Parity", () => {
  describe("Terminable middleware", () => {
    it("runs terminate(req, res) on global and route middleware after response with ambient scope", async () => {
      const METRICS = ServiceKey.create<string[]>("metrics");
      const events: string[] = [];

      const globalMw = terminableMiddleware(
        async (req, next) => {
          events.push("global:before");
          Context.add("trace", "abc-123");
          const res = await next(req);
          events.push("global:after");
          return res.withHeader("X-Global", "yes");
        },
        (req, res) => {
          events.push(
            `global:terminate:${req.routeName}:${req.params["id"]}:${res.status}:${res.header("X-Request-Id") !== undefined}:${Context.get("trace")}`,
          );
          METRICS.get().push("global-done");
        },
      );

      // Plain middleware function with .terminate attached directly
      const routeMw: Middleware = async (req, next) => {
        events.push("route:before");
        const res = await next(req);
        events.push("route:after");
        return res;
      };
      routeMw.terminate = async (req, res) => {
        await Promise.resolve();
        events.push(`route:terminate:${req.path}:${res.status}`);
        METRICS.get().push("route-done");
      };

      assert.equal(isTerminableMiddleware(globalMw), true);
      assert.equal(isTerminableMiddleware(routeMw), true);
      assert.equal(
        isTerminableMiddleware((req, next) => next(req)),
        false,
      );

      const metrics: string[] = [];
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withServices(METRICS, () => metrics)
        .withMiddleware((m) => {
          m.append(globalMw);
          m.alias("routeTerm", routeMw);
        })
        .withRouting((r) => {
          r.get("/items/{id}", (req) => {
            events.push(`handler:${req.param("id")}`);
            return TarvaResponse.json({ id: req.param("id") });
          })
            .name("items.show")
            .middleware("routeTerm");
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/items/42"));
      assert.equal(res.status, 200);
      assert.equal(res.header("X-Global"), "yes");
      assert.deepEqual(events, [
        "global:before",
        "route:before",
        "handler:42",
        "route:after",
        "global:after",
        "global:terminate:items.show:42:200:true:abc-123",
        "route:terminate:/items/42:200",
      ]);
      assert.deepEqual(metrics, ["global-done", "route-done"]);

      await app.close();
    });

    it("does not mutate the base handler passed to terminableMiddleware", () => {
      const base: Middleware = (req, next) => next(req);
      const a = terminableMiddleware(base, () => {});
      const b = terminableMiddleware(base, () => {});
      assert.equal(base.terminate, undefined);
      assert.notEqual(a, b);
      assert.notEqual(a.terminate, b.terminate);
    });

    it("only terminates middleware that actually executed when a middleware short-circuits", async () => {
      const terminated: string[] = [];

      const first = terminableMiddleware(
        () => TarvaResponse.text("blocked", 403),
        () => {
          terminated.push("first");
        },
      );
      const second = terminableMiddleware(
        (req, next) => next(req),
        () => {
          terminated.push("second");
        },
      );
      const routeMw = terminableMiddleware(
        (req, next) => next(req),
        () => {
          terminated.push("route");
        },
      );

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(first, second);
          m.alias("r", routeMw);
        })
        .withRouting((r) => {
          r.get("/secret", () => TarvaResponse.text("ok")).middleware("r");
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/secret"));
      assert.equal(res.status, 403);
      assert.deepEqual(terminated, ["first"]);

      await app.close();
    });

    it("reports terminate errors through ExceptionHandler without failing response or skipping remaining terminables", async () => {
      const reported: Array<{ message: string; path?: string }> = [];
      const terminated: string[] = [];

      const throwing = terminableMiddleware(
        (req, next) => next(req),
        () => {
          terminated.push("throwing");
          throw new Error("flush failed");
        },
      );
      const second = terminableMiddleware(
        (req, next) => next(req),
        (_req, res) => {
          terminated.push(`second:${res.status}`);
        },
      );

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withExceptions((ex) => {
          ex.reportable((err, req) => {
            reported.push({
              message: err instanceof Error ? err.message : String(err),
              path: req?.path,
            });
          });
        })
        .withMiddleware((m) => {
          m.append(throwing, second);
        })
        .withRouting((r) => {
          r.get("/ok", () => TarvaResponse.text("still-ok"));
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/ok"));
      assert.equal(res.status, 200);
      assert.equal(await res.bodyText(), "still-ok");
      assert.deepEqual(terminated, ["throwing", "second:200"]);
      assert.deepEqual(reported, [{ message: "flush failed", path: "/ok" }]);

      await app.close();
    });

    it("still terminates executed middleware when the route handler throws an exception", async () => {
      const terminated: string[] = [];

      const globalMw = terminableMiddleware(
        (req, next) => next(req),
        (_req, res) => {
          terminated.push(`global:${res.status}`);
        },
      );
      const routeMw = terminableMiddleware(
        (req, next) => next(req),
        (req, res) => {
          terminated.push(`route:${req.routeName}:${res.status}:${Current.request().path}`);
        },
      );

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(globalMw);
          m.alias("rt", routeMw);
        })
        .withRouting((r) => {
          r.get("/boom", () => {
            throw HttpException.forbidden("denied");
          })
            .name("boom")
            .middleware("rt");
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/boom"));
      assert.equal(res.status, 403);
      assert.deepEqual(terminated, ["global:403", "route:boom:403:/boom"]);

      await app.close();
    });
  });

  describe("MiddlewareRegistry priority sorting (Laravel SortedMiddleware semantics)", () => {
    it("stably sorts prioritized middleware while preserving non-prioritized relative order", () => {
      const reg = new MiddlewareRegistry();
      const a: Middleware = (req, next) => next(req);
      const b: Middleware = (req, next) => next(req);
      const c: Middleware = (req, next) => next(req);
      const x: Middleware = (req, next) => next(req);
      const y: Middleware = (req, next) => next(req);
      const z: Middleware = (req, next) => next(req);

      reg.alias("a", a).alias("b", b).alias("c", c).alias("x", x).alias("y", y).alias("z", z);
      reg.priority("a", "b", "c");

      // [c, x, a, y, b] -> [a, b, c, x, y]
      assert.deepEqual(reg.resolve(["c", "x", "a", "y", "b"]), [a, b, c, x, y]);

      // Non-prioritized item before first prioritized stays before it:
      // [x, c, y, a, z] -> [x, a, c, y, z]
      assert.deepEqual(reg.resolve(["x", "c", "y", "a", "z"]), [x, a, c, y, z]);
    });

    it("supports prependToPriorityList, appendToPriorityList, function refs, and parameterized middleware", async () => {
      const trace: string[] = [];
      const session = mwTag("session", trace);
      const auth = mwTag("auth", trace);
      const bindings = mwTag("bindings", trace);
      const custom = mwTag("custom", trace);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.alias("session", session);
          m.alias("auth", auth);
          m.parameterized("throttle", (limit) => mwTag(`throttle:${limit}`, trace));

          m.priority("auth", bindings);
          m.prependToPriorityList("session");
          m.appendToPriorityList("throttle");

          // Re-prepending an existing entry moves it cleanly without duplicates
          m.prependToPriorityList("throttle");
          assert.deepEqual(m.priorities(), ["throttle", "session", "auth", bindings]);
          // Restore session first, throttle between session and auth
          m.priority("session", "throttle", "auth");
          m.appendToPriorityList(bindings);
          assert.deepEqual(m.priorities(), ["session", "throttle", "auth", bindings]);
        })
        .withRouting((r) => {
          // Intentionally declared out of priority order with a non-prioritized middleware in front
          r.get("/order", () => {
            trace.push("handler");
            return TarvaResponse.text("ok");
          }).middleware(custom, bindings, "auth", "throttle:60,1", "session");
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/order"));
      assert.equal(res.status, 200);
      assert.deepEqual(trace, [
        "before:custom",
        "before:session",
        "before:throttle:60,1",
        "before:auth",
        "before:bindings",
        "handler",
        "after:bindings",
        "after:auth",
        "after:throttle:60,1",
        "after:session",
        "after:custom",
      ]);

      await app.close();
    });

    it("detects circular middleware groups", () => {
      const reg = new MiddlewareRegistry();
      reg.group("g1", "g2").group("g2", "g1");
      assert.throws(() => reg.resolve(["g1"]), /contains itself/);
    });
  });

  describe("MiddlewareRegistry group, alias, global mutation helpers & webDefaults", () => {
    it("supports prependToGroup, removeFromGroup, and replaceInGroup", async () => {
      const trace: string[] = [];
      const first = mwTag("first", trace);
      const second = mwTag("second", trace);
      const third = mwTag("third", trace);
      const replacement = mwTag("replacement", trace);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.alias("first", first);
          m.alias("second", second);
          m.alias("third", third);
          m.group("web", "second");
          m.prependToGroup("web", "first");
          m.appendToGroup("web", "third");
          m.removeFromGroup("web", second); // remove by aliased function reference
          m.replaceInGroup("web", "third", replacement);
          // Removing from a non-existent group is a safe no-op
          m.removeFromGroup("nonexistent", "first");
          // Replacing in a non-existent group throws
          assert.throws(() => m.replaceInGroup("nonexistent", "first", replacement), /not registered/);
        })
        .withRouting((r) => {
          r.get("/test", () => {
            trace.push("handler");
            return TarvaResponse.text("ok");
          }).middleware("web");
        })
        .build();

      (await app.handle(TarvaRequest.of("GET", "/test")));
      assert.deepEqual(trace, [
        "before:first",
        "before:replacement",
        "handler",
        "after:replacement",
        "after:first",
      ]);

      await app.close();
    });

    it("supports global remove() and replace() by alias name or middleware function", async () => {
      const trace: string[] = [];
      const g1 = mwTag("g1", trace);
      const g2 = mwTag("g2", trace);
      const g2New = mwTag("g2-new", trace);
      const aliasOrig = mwTag("alias-orig", trace);
      const aliasNew = mwTag("alias-new", trace);
      const unregistered = mwTag("unregistered", trace);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.alias("auth", aliasOrig);
          m.append(g1, g2, "auth");
          m.remove(g1);
          m.replace(g2, g2New);
          m.replace("auth", aliasNew);

          assert.throws(() => m.replace("missing", aliasNew), /not registered/);
          assert.throws(() => m.replace(unregistered, aliasNew), /not registered/);
        })
        .withRouting((r) => {
          r.get("/global", () => {
            trace.push("handler");
            return TarvaResponse.text("ok");
          });
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/global"));
      assert.equal(res.status, 200);
      assert.deepEqual(trace, [
        "before:g2-new",
        "before:alias-new",
        "handler",
        "after:alias-new",
        "after:g2-new",
      ]);

      await app.close();
    });

    it("registers webDefaults (encrypt_cookies, start_session, csrf, web group) and supports overriding/excluding", async () => {
      const trace: string[] = [];
      const encrypt = mwTag("encrypt", trace);
      const session = mwTag("session", trace);
      const csrf = mwTag("csrf", trace);
      const customCsrf = mwTag("custom-csrf", trace);
      const extra = mwTag("extra", trace);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.webDefaults({
            encryptCookies: encrypt,
            startSession: session,
            csrf,
            extra: [extra],
          });
          m.replace("csrf", customCsrf);
        })
        .withRouting((r) => {
          r.get("/web", () => {
            trace.push("handler:web");
            return TarvaResponse.text("web");
          }).middleware("web");

          r.post("/webhook", () => {
            trace.push("handler:webhook");
            return TarvaResponse.text("hook");
          })
            .middleware("web")
            .withoutMiddleware("csrf");
        })
        .build();

      await app.handle(TarvaRequest.of("GET", "/web"));
      assert.deepEqual(trace, [
        "before:encrypt",
        "before:session",
        "before:custom-csrf",
        "before:extra",
        "handler:web",
        "after:extra",
        "after:custom-csrf",
        "after:session",
        "after:encrypt",
      ]);

      trace.length = 0;
      await app.handle(TarvaRequest.of("POST", "/webhook"));
      assert.deepEqual(trace, [
        "before:encrypt",
        "before:session",
        "before:extra",
        "handler:webhook",
        "after:extra",
        "after:session",
        "after:encrypt",
      ]);

      await app.close();
    });
  });

  describe("trustProxies(options) & TrustProxies", () => {
    it("blocks untrusted peers from spoofing X-Forwarded-* headers", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(trustProxies({ proxies: ["10.0.0.0/8", "fd00::/8"] }));
        })
        .withRouting((r) => {
          r.get("/inspect", (req) =>
            TarvaResponse.json({
              ip: TrustProxies.clientIp(req),
              scheme: TrustProxies.scheme(),
              secure: TrustProxies.isSecure(),
              host: TrustProxies.host(req),
              port: TrustProxies.port() ?? null,
            }),
          );
        })
        .build();

      // Untrusted direct client trying to spoof every X-Forwarded-* header
      const spoofRes = await app.handle(
        TarvaRequest.of("GET", "/inspect", {
          remoteAddress: "198.51.100.25",
          headers: {
            Host: "real.tarva.dev",
            "X-Forwarded-For": "127.0.0.1",
            "X-Forwarded-Proto": "https",
            "X-Forwarded-Host": "evil.tarva.dev",
            "X-Forwarded-Port": "443",
          },
        }),
      );
      assert.deepEqual(JSON.parse(await spoofRes.bodyText()), {
        ip: "198.51.100.25",
        scheme: "http",
        secure: false,
        host: "real.tarva.dev",
        port: null,
      });

      // Trusted IPv4 CIDR proxy with multi-hop XFF (and client-spoofed leftmost IP)
      const multiHopRes = await app.handle(
        TarvaRequest.of("GET", "/inspect", {
          remoteAddress: "10.24.0.5",
          headers: {
            Host: "internal.svc",
            "X-Forwarded-For": "1.2.3.4, 203.0.113.9, 10.1.2.3",
            "X-Forwarded-Proto": "https",
            "X-Forwarded-Host": "app.tarva.dev",
            "X-Forwarded-Port": "443",
          },
        }),
      );
      assert.deepEqual(JSON.parse(await multiHopRes.bodyText()), {
        ip: "203.0.113.9",
        scheme: "https",
        secure: true,
        host: "app.tarva.dev",
        port: 443,
      });

      // IPv4-mapped IPv6 remoteAddress matches IPv4 CIDR
      const mappedRes = await app.handle(
        TarvaRequest.of("GET", "/inspect", {
          remoteAddress: "::ffff:10.0.0.42",
          headers: {
            Host: "internal.svc",
            "X-Forwarded-For": "203.0.113.77",
            "X-Forwarded-Proto": "https",
          },
        }),
      );
      assert.deepEqual(JSON.parse(await mappedRes.bodyText()), {
        ip: "203.0.113.77",
        scheme: "https",
        secure: true,
        host: "internal.svc",
        port: null,
      });

      // Trusted IPv6 CIDR proxy
      const ipv6Res = await app.handle(
        TarvaRequest.of("GET", "/inspect", {
          remoteAddress: "fd12:3456::1",
          headers: {
            Host: "internal.svc",
            "X-Forwarded-For": "2001:db8::99, fd00::5",
            "X-Forwarded-Proto": "https",
            "X-Forwarded-Port": "8443",
          },
        }),
      );
      assert.deepEqual(JSON.parse(await ipv6Res.bodyText()), {
        ip: "2001:db8::99",
        scheme: "https",
        secure: true,
        host: "internal.svc",
        port: 8443,
      });

      await app.close();
    });

    it("supports explicit '*' opt-in, header subsets, malformed header sanitization, and validates CIDRs", async () => {
      assert.throws(() => trustProxies({ proxies: ["10.0.0.0/33"] }), /invalid IPv4 CIDR/);
      assert.throws(() => trustProxies({ proxies: ["fd00::/129"] }), /invalid IPv6 CIDR/);
      assert.throws(() => trustProxies({ proxies: ["not-an-ip/24"] }), /invalid trusted proxy CIDR/);

      const allApp = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(TrustProxies.all());
        })
        .withRouting((r) => {
          r.get("/info", (req) =>
            TarvaResponse.json({
              ip: TrustProxies.clientIp(req),
              scheme: TrustProxies.scheme(),
              host: TrustProxies.host(req),
              port: TrustProxies.port() ?? null,
            }),
          );
        })
        .build();

      const allRes = await allApp.handle(
        TarvaRequest.of("GET", "/info", {
          remoteAddress: "198.51.100.88",
          headers: {
            Host: "fallback.dev",
            "X-Forwarded-For": "203.0.113.10, 198.51.100.1",
            "X-Forwarded-Proto": "javascript", // invalid -> defaults to http
            "X-Forwarded-Host": "bad host\r\ninjected", // whitespace/CRLF -> ignored
            "X-Forwarded-Port": "99999", // out of range -> undefined
          },
        }),
      );
      assert.deepEqual(JSON.parse(await allRes.bodyText()), {
        ip: "203.0.113.10",
        scheme: "http",
        host: "fallback.dev",
        port: null,
      });
      await allApp.close();

      // Restricting trusted headers subset
      const subsetApp = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(trustProxies({ proxies: ["10.0.0.1"], headers: ["for", "proto"] }));
        })
        .withRouting((r) => {
          r.get("/subset", (req) =>
            TarvaResponse.json({
              ip: TrustProxies.clientIp(req),
              scheme: TrustProxies.scheme(),
              host: TrustProxies.host(req),
              port: TrustProxies.port() ?? null,
            }),
          );
        })
        .build();

      const subsetRes = await subsetApp.handle(
        TarvaRequest.of("GET", "/subset", {
          remoteAddress: "10.0.0.1",
          headers: {
            Host: "origin.dev",
            "X-Forwarded-For": "203.0.113.55",
            "X-Forwarded-Proto": "https",
            "X-Forwarded-Host": "ignored.dev",
            "X-Forwarded-Port": "8443",
          },
        }),
      );
      assert.deepEqual(JSON.parse(await subsetRes.bodyText()), {
        ip: "203.0.113.55",
        scheme: "https",
        host: "origin.dev",
        port: null,
      });
      await subsetApp.close();
    });
  });

  describe("maintenanceMode(stateOrOptions) & MaintenanceMode", () => {
    it("returns 503 with Retry-After, honors except glob patterns, and supports custom JSON/HTML responses", async () => {
      let isDown = true;

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(
            maintenanceMode({
              active: () => isDown,
              retryAfterSeconds: 90,
              except: ["/up", "/health/*", "status"],
              jsonBody: { message: "Scheduled maintenance", code: "MAINT" },
              htmlBody: "<h1>Back soon</h1>",
            }),
          );
        })
        .withRouting((r) => {
          r.get("/up", () => TarvaResponse.text("ok"));
          r.get("/uploads", () => TarvaResponse.text("uploads"));
          r.get("/health/db", () => TarvaResponse.text("db ok"));
          r.get("/status", () => TarvaResponse.text("status ok"));
          r.get("/dashboard", () => TarvaResponse.text("dashboard"));
          r.get("/api/orders", () => TarvaResponse.json({ orders: [] }));
        })
        .build();

      // HTML 503 with Retry-After
      const html503 = await app.handle(TarvaRequest.of("GET", "/dashboard"));
      assert.equal(html503.status, 503);
      assert.equal(html503.header("Retry-After"), "90");
      assert.equal(await html503.bodyText(), "<h1>Back soon</h1>");
      assert.ok(html503.header("Content-Type")?.includes("text/html"));

      // JSON 503 with custom payload
      const json503 = await app.handle(TarvaRequest.of("GET", "/api/orders"));
      assert.equal(json503.status, 503);
      assert.equal(json503.header("Retry-After"), "90");
      assert.deepEqual(JSON.parse(await json503.bodyText()), {
        message: "Scheduled maintenance",
        code: "MAINT",
      });

      // Exact & glob except patterns bypass maintenance mode
      assert.equal((await app.handle(TarvaRequest.of("GET", "/up"))).status, 200);
      assert.equal((await app.handle(TarvaRequest.of("GET", "/health/db"))).status, 200);
      assert.equal((await app.handle(TarvaRequest.of("GET", "/status"))).status, 200);

      // "/up" must NOT match "/uploads"
      assert.equal((await app.handle(TarvaRequest.of("GET", "/uploads"))).status, 503);

      // Dynamic toggle off
      isDown = false;
      assert.equal((await app.handle(TarvaRequest.of("GET", "/dashboard"))).status, 200);

      await app.close();
    });

    it("supports secret bypass token, signed bypass cookies with expiry, and MaintenanceMode state toggle", async () => {
      const clock = new MutableClock("2026-06-01T12:00:00Z");
      const state = new MaintenanceMode();
      assert.equal(state.isDown(), false);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withMiddleware((m) => {
          m.append(maintenanceMode(state));
        })
        .withRouting((r) => {
          r.get("/app", () => TarvaResponse.text("live"));
        })
        .build();

      // Up initially
      assert.equal((await app.handle(TarvaRequest.of("GET", "/app"))).status, 200);

      // Down with signed bypass cookie (60s TTL)
      state.down({
        retryAfterSeconds: 30,
        secret: "ops-secret-42",
        signingKey: "super-secret-hmac-key",
        redirectTo: "/app",
        cookieMaxAgeSeconds: 60,
      });
      assert.equal(state.isDown(), true);

      // Normal request blocked
      const blocked = await app.handle(TarvaRequest.of("GET", "/app"));
      assert.equal(blocked.status, 503);
      assert.equal(blocked.header("Retry-After"), "30");

      // Secret path issues signed HttpOnly bypass cookie and redirects
      const bypass = await app.handle(TarvaRequest.of("GET", "/ops-secret-42"));
      assert.equal(bypass.status, 302);
      assert.equal(bypass.header("Location"), "/app");
      const setCookie = bypass.header("Set-Cookie") ?? "";
      assert.ok(setCookie.includes(`${MaintenanceMode.BYPASS_COOKIE}=`));
      assert.ok(setCookie.includes("HttpOnly"));
      const cookieVal = setCookie.split(";")[0]!.slice(`${MaintenanceMode.BYPASS_COOKIE}=`.length);

      // Valid signed cookie bypasses maintenance mode
      const allowed = await app.handle(
        TarvaRequest.of("GET", "/app", {
          headers: { Cookie: `${MaintenanceMode.BYPASS_COOKIE}=${cookieVal}` },
        }),
      );
      assert.equal(allowed.status, 200);
      assert.equal(await allowed.bodyText(), "live");

      // Tampered signature is rejected
      const tampered = await app.handle(
        TarvaRequest.of("GET", "/app", {
          headers: { Cookie: `${MaintenanceMode.BYPASS_COOKIE}=${cookieVal.slice(0, -1)}0` },
        }),
      );
      assert.equal(tampered.status, 503);

      // Expired signed cookie is rejected after advancing clock past TTL
      clock.travelSeconds(61);
      const expired = await app.handle(
        TarvaRequest.of("GET", "/app", {
          headers: { Cookie: `${MaintenanceMode.BYPASS_COOKIE}=${cookieVal}` },
        }),
      );
      assert.equal(expired.status, 503);

      // Bringing app back up restores traffic
      state.up();
      assert.equal(state.isDown(), false);
      assert.equal((await app.handle(TarvaRequest.of("GET", "/app"))).status, 200);

      await app.close();
    });

    it("supports custom render callback while preserving Retry-After header", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.append(
            maintenanceMode({
              retryAfterSeconds: 45,
              render: (req) => TarvaResponse.html(`<p>Down at ${req.path}</p>`, 503),
            }),
          );
        })
        .withRouting((r) => {
          r.get("/home", () => TarvaResponse.text("ok"));
        })
        .build();

      const res = await app.handle(TarvaRequest.of("GET", "/home"));
      assert.equal(res.status, 503);
      assert.equal(res.header("Retry-After"), "45");
      assert.equal(await res.bodyText(), "<p>Down at /home</p>");

      await app.close();
    });
  });
});
