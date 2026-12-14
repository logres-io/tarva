import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Datastar, Env, SeroniResponse } from "@seroni/core";
import { defaultServer, runtimeInfo } from "@seroni/runtime";

describe("@seroni/runtime dual-target conditional exports & live HTTP/SSE server", () => {
  it("resolves the native runtime engine and serves live HTTP + Datastar SSE requests", async () => {
    const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
    const info = runtimeInfo();
    assert.equal(info.runtime, isBun ? "bun" : "node");
    if (isBun) {
      assert.equal(info.preferredEngine, "Bun.serve");
    } else {
      assert.equal(info.preferredEngine, "uWebSockets.js");
    }

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withServer(defaultServer())
      .withRouting((r) => {
        r.get("/hello/{name}", (req) => SeroniResponse.json({ hello: req.param("name"), engine: info.preferredEngine }));
        r.post("/echo", (req) => SeroniResponse.json({ received: req.json() }));
        r.get("/sse", (req) =>
          Datastar.stream(req, async (sse) => {
            await sse.patchElements('<div id="clock">tick</div>');
            await sse.patchSignals({ ticks: 1 });
          }),
        );
      })
      .build();

    const running = await app.serve({ host: "127.0.0.1", port: 0 });
    try {
      if (isBun) {
        assert.equal(running.engine, "Bun.serve");
      } else {
        assert.ok(
          running.engine === "uWebSockets.js" || running.engine === "node:http",
          `unexpected node engine: ${running.engine}`,
        );
      }

      const r1 = await fetch(`${running.url}/hello/seroni`);
      assert.equal(r1.status, 200);
      assert.deepEqual(await r1.json(), { hello: "seroni", engine: info.preferredEngine });

      const r2 = await fetch(`${running.url}/echo`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ ok: true, count: 42 }),
      });
      assert.equal(r2.status, 200);
      assert.deepEqual(await r2.json(), { received: { ok: true, count: 42 } });

      const r3 = await fetch(`${running.url}/sse`);
      assert.equal(r3.status, 200);
      assert.ok(r3.headers.get("content-type")?.includes("text/event-stream"));
      const sseBody = await r3.text();
      assert.ok(sseBody.includes('data: elements <div id="clock">tick</div>'));
      assert.ok(sseBody.includes('data: signals {"ticks":1}'));

      const r4 = await fetch(`${running.url}/api/missing`);
      assert.equal(r4.status, 404);
      assert.deepEqual(await r4.json(), { message: "Not Found" });
    } finally {
      await running.close();
      await app.close();
    }
  });

  it("supports HTTP_ENGINE=node opt-in fallback on Node.js", async () => {
    const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
    if (isBun) return;
    const prev = process.env["HTTP_ENGINE"];
    process.env["HTTP_ENGINE"] = "node";
    try {
      const app = Application.configure(Env.of({ APP_ENV: "testing", HTTP_ENGINE: "node" }))
        .withServer(defaultServer())
        .withRouting((r) => {
          r.get("/ping", () => SeroniResponse.text("pong"));
        })
        .build();
      const running = await app.serve({ host: "127.0.0.1", port: 0 });
      try {
        assert.equal(running.engine, "node:http");
        const res = await fetch(`${running.url}/ping`);
        assert.equal(res.status, 200);
        assert.equal(await res.text(), "pong");
      } finally {
        await running.close();
        await app.close();
      }
    } finally {
      if (prev === undefined) delete process.env["HTTP_ENGINE"];
      else process.env["HTTP_ENGINE"] = prev;
    }
  });
});
