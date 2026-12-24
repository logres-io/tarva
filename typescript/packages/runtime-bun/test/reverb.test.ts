import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { TarvaResponse } from "@tarvajs/core";
import {
  ReverbHub,
  createBunServer,
  createReverbServer,
} from "@tarvajs/runtime-bun";

const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";

interface ParsedFrame {
  event: string;
  channel?: string;
  data: Record<string, unknown>;
}

class WsTestClient {
  private readonly queue: string[] = [];
  private readonly waiters: Array<(msg: string) => void> = [];
  private readonly closePromise: Promise<{ code: number; reason: string }>;
  private readonly openPromise: Promise<void>;
  readonly ws: WebSocket;

  constructor(url: string) {
    this.ws = new WebSocket(url);
    this.openPromise = new Promise<void>((resolve, reject) => {
      this.ws.addEventListener("open", () => resolve(), { once: true });
      this.ws.addEventListener(
        "error",
        () => reject(new Error(`WebSocket connection failed for ${url}`)),
        { once: true },
      );
    });
    this.closePromise = new Promise<{ code: number; reason: string }>((resolve) => {
      this.ws.addEventListener(
        "close",
        (ev) => resolve({ code: ev.code, reason: ev.reason }),
        { once: true },
      );
    });
    this.ws.addEventListener("message", (ev) => {
      const text = typeof ev.data === "string" ? ev.data : String(ev.data);
      const waiter = this.waiters.shift();
      if (waiter) {
        waiter(text);
      } else {
        this.queue.push(text);
      }
    });
  }

  async opened(): Promise<void> {
    await this.openPromise;
  }

  sendJson(payload: Record<string, unknown>): void {
    this.ws.send(JSON.stringify(payload));
  }

  nextRaw(timeoutMs = 3000): Promise<string> {
    const queued = this.queue.shift();
    if (queued !== undefined) {
      return Promise.resolve(queued);
    }
    return new Promise<string>((resolve, reject) => {
      const timer = setTimeout(() => {
        const idx = this.waiters.indexOf(onMsg);
        if (idx >= 0) this.waiters.splice(idx, 1);
        reject(new Error(`Timed out after ${timeoutMs}ms waiting for WebSocket frame`));
      }, timeoutMs);
      const onMsg = (msg: string) => {
        clearTimeout(timer);
        resolve(msg);
      };
      this.waiters.push(onMsg);
    });
  }

  async nextFrame(timeoutMs = 3000): Promise<ParsedFrame> {
    const raw = await this.nextRaw(timeoutMs);
    const parsed = JSON.parse(raw) as { event: string; channel?: string; data?: string | Record<string, unknown> };
    const data =
      typeof parsed.data === "string"
        ? (JSON.parse(parsed.data) as Record<string, unknown>)
        : ((parsed.data ?? {}) as Record<string, unknown>);
    return {
      event: parsed.event,
      ...(parsed.channel !== undefined ? { channel: parsed.channel } : {}),
      data,
    };
  }

  async expectNoMessage(waitMs = 150): Promise<void> {
    if (this.queue.length > 0) {
      throw new Error(`Expected no WebSocket message, but already queued: ${this.queue[0]}`);
    }
    await new Promise<void>((resolve, reject) => {
      const timer = setTimeout(() => {
        const idx = this.waiters.indexOf(onUnexpected);
        if (idx >= 0) this.waiters.splice(idx, 1);
        resolve();
      }, waitMs);
      const onUnexpected = (msg: string) => {
        clearTimeout(timer);
        reject(new Error(`Expected no WebSocket message, but received: ${msg}`));
      };
      this.waiters.push(onUnexpected);
    });
  }

  closed(): Promise<{ code: number; reason: string }> {
    return this.closePromise;
  }

  async close(): Promise<void> {
    if (this.ws.readyState === WebSocket.OPEN || this.ws.readyState === WebSocket.CONNECTING) {
      this.ws.close(1000, "done");
    }
    await this.closePromise;
  }
}

describe("@tarvajs/runtime-bun Reverb / Pusher Protocol v7 live WebSocket server", () => {
  it("supports full Pusher Protocol v7 lifecycle over native Bun.serve WebSockets", async () => {
    if (!isBun) return;

    const server = await createReverbServer({
      host: "127.0.0.1",
      port: 0,
      appKey: "bun-test-key",
      appSecret: "bun-test-secret",
    });

    const c1 = new WsTestClient(server.wsUrl);
    const c2 = new WsTestClient(server.wsUrl);

    try {
      await Promise.all([c1.opened(), c2.opened()]);

      // 1. connection_established
      const est1 = await c1.nextFrame();
      assert.equal(est1.event, "pusher:connection_established");
      const sid1 = String(est1.data["socket_id"]);
      assert.match(sid1, /^\d+\.\d+$/);

      const est2 = await c2.nextFrame();
      const sid2 = String(est2.data["socket_id"]);
      assert.notEqual(sid1, sid2);

      // 2. ping -> pong
      c1.sendJson({ event: "pusher:ping", data: {} });
      assert.equal((await c1.nextFrame()).event, "pusher:pong");

      // 3. Public channel subscribe + broadcast
      c1.sendJson({ event: "pusher:subscribe", data: { channel: "announcements" } });
      assert.equal((await c1.nextFrame()).event, "pusher_internal:subscription_succeeded");
      assert.equal(server.reverb.broadcast("announcements", "launch", { ok: true }), 1);
      const b1 = await c1.nextFrame();
      assert.equal(b1.event, "launch");
      assert.equal(b1.channel, "announcements");
      assert.deepEqual(b1.data, { ok: true });

      // 4. Private channel auth rejection & acceptance
      c1.sendJson({
        event: "pusher:subscribe",
        data: { channel: "private-team.1", auth: "bun-test-key:bad-sig" },
      });
      const err = await c1.nextFrame();
      assert.equal(err.event, "pusher:error");
      assert.equal(err.data["code"], 4009);

      const auth1 = server.reverb.signAuth(sid1, "private-team.1");
      const auth2 = server.reverb.signAuth(sid2, "private-team.1");
      c1.sendJson({ event: "pusher:subscribe", data: { channel: "private-team.1", auth: auth1.auth } });
      c2.sendJson({ event: "pusher:subscribe", data: { channel: "private-team.1", auth: auth2.auth } });
      assert.equal((await c1.nextFrame()).event, "pusher_internal:subscription_succeeded");
      assert.equal((await c2.nextFrame()).event, "pusher_internal:subscription_succeeded");

      // Private whisper reaches peer, excludes sender
      c1.sendJson({ event: "client-ping", channel: "private-team.1", data: { seq: 7 } });
      const whisper = await c2.nextFrame();
      assert.equal(whisper.event, "client-ping");
      assert.deepEqual(whisper.data, { seq: 7 });
      await c1.expectNoMessage(100);

      // 5. Presence channel member_added & member_removed
      const p1 = server.reverb.signAuth(sid1, "presence-room", {
        user_id: "10",
        user_info: { role: "host" },
      });
      c1.sendJson({
        event: "pusher:subscribe",
        data: { channel: "presence-room", auth: p1.auth, channel_data: p1.channel_data },
      });
      const pSub1 = await c1.nextFrame();
      assert.equal(pSub1.event, "pusher_internal:subscription_succeeded");
      assert.equal((pSub1.data["presence"] as { count: number }).count, 1);

      const p2 = server.reverb.signAuth(sid2, "presence-room", {
        user_id: "20",
        user_info: { role: "guest" },
      });
      c2.sendJson({
        event: "pusher:subscribe",
        data: { channel: "presence-room", auth: p2.auth, channel_data: p2.channel_data },
      });
      const pSub2 = await c2.nextFrame();
      assert.equal((pSub2.data["presence"] as { count: number }).count, 2);

      const added = await c1.nextFrame();
      assert.equal(added.event, "pusher_internal:member_added");
      assert.deepEqual(added.data, { user_id: "20", user_info: { role: "guest" } });

      // Stats
      const stats = server.reverb.stats();
      assert.equal(stats.connections, 2);
      assert.equal(stats.channels, 3);
      assert.equal(stats.channelDetails["presence-room"]?.presence?.count, 2);

      // Disconnect emits member_removed
      await c2.close();
      const removed = await c1.nextFrame();
      assert.equal(removed.event, "pusher_internal:member_removed");
      assert.deepEqual(removed.data, { user_id: "20" });

      await c1.close();
    } finally {
      await server.close();
    }
  });

  it("coexists with HTTP routes on createBunServer and rejects bad appKey with 4001", async () => {
    if (!isBun) return;

    const hub = new ReverbHub({ appKey: "bun-app", appSecret: "secret" });
    const server = await createBunServer(
      async (req) => TarvaResponse.json({ ok: true, path: req.path }),
      {
        host: "127.0.0.1",
        port: 0,
        reverb: { hub },
      },
    );

    try {
      const res = await fetch(`${server.url}/api/status`);
      assert.equal(res.status, 200);
      assert.deepEqual(await res.json(), { ok: true, path: "/api/status" });

      const bad = new WsTestClient(`ws://127.0.0.1:${server.port}/app/invalid`);
      const errFrame = await bad.nextFrame();
      assert.equal(errFrame.event, "pusher:error");
      assert.equal(errFrame.data["code"], 4001);
      const closed = await bad.closed();
      assert.equal(closed.code, 4001);
    } finally {
      await server.close();
    }
  });
});
