import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { TarvaResponse } from "@tarvajs/core";
import {
  ReverbHub,
  createNodeHttpServer,
  createReverbServer,
} from "@tarvajs/runtime-node";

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

describe("@tarvajs/runtime-node Reverb / Pusher Protocol v7 live WebSocket server", () => {
  it("supports connection_established, ping/pong, public subscribe, server broadcast, private auth, presence, whispers, and stats", async () => {
    const server = await createReverbServer({
      host: "127.0.0.1",
      port: 0,
      appKey: "node-test-key",
      appSecret: "node-test-secret",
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
      assert.equal(est1.data["activity_timeout"], 30);

      const est2 = await c2.nextFrame();
      assert.equal(est2.event, "pusher:connection_established");
      const sid2 = String(est2.data["socket_id"]);
      assert.notEqual(sid1, sid2);

      // 2. ping -> pong
      c1.sendJson({ event: "pusher:ping", data: {} });
      const pong = await c1.nextFrame();
      assert.equal(pong.event, "pusher:pong");

      // 3. Public channel subscribe + server broadcast + excludeSocketId
      c1.sendJson({ event: "pusher:subscribe", data: { channel: "news" } });
      c2.sendJson({ event: "pusher:subscribe", data: { channel: "news" } });
      const subPub1 = await c1.nextFrame();
      const subPub2 = await c2.nextFrame();
      assert.equal(subPub1.event, "pusher_internal:subscription_succeeded");
      assert.equal(subPub1.channel, "news");
      assert.equal(subPub2.event, "pusher_internal:subscription_succeeded");

      const deliveredAll = server.reverb.broadcast("news", "headline", { title: "Tarva v1" });
      assert.equal(deliveredAll, 2);
      const b1 = await c1.nextFrame();
      const b2 = await c2.nextFrame();
      assert.equal(b1.event, "headline");
      assert.equal(b1.channel, "news");
      assert.deepEqual(b1.data, { title: "Tarva v1" });
      assert.deepEqual(b2.data, { title: "Tarva v1" });

      // Broadcast excluding sid1 only reaches c2
      const deliveredExcl = server.reverb.broadcast("news", "update", { n: 2 }, sid1);
      assert.equal(deliveredExcl, 1);
      const b2Excl = await c2.nextFrame();
      assert.equal(b2Excl.event, "update");
      assert.deepEqual(b2Excl.data, { n: 2 });
      await c1.expectNoMessage(100);

      // Public channel whisper is ignored (not forwarded)
      c1.sendJson({ event: "client-spam", channel: "news", data: { x: 1 } });
      await c2.expectNoMessage(100);

      // 4. Private channel auth: rejection on bad signature, success on valid HMAC-SHA256
      c1.sendJson({
        event: "pusher:subscribe",
        data: { channel: "private-orders.42", auth: "node-test-key:deadbeef" },
      });
      const authErr = await c1.nextFrame();
      assert.equal(authErr.event, "pusher:error");
      assert.equal(authErr.data["code"], 4009);

      const privAuth1 = server.reverb.signAuth(sid1, "private-orders.42");
      const privAuth2 = server.reverb.signAuth(sid2, "private-orders.42");
      c1.sendJson({
        event: "pusher:subscribe",
        data: { channel: "private-orders.42", auth: privAuth1.auth },
      });
      c2.sendJson({
        event: "pusher:subscribe",
        data: { channel: "private-orders.42", auth: privAuth2.auth },
      });
      assert.equal((await c1.nextFrame()).event, "pusher_internal:subscription_succeeded");
      assert.equal((await c2.nextFrame()).event, "pusher_internal:subscription_succeeded");

      // Private whisper from c1 reaches c2 but NOT c1
      c1.sendJson({
        event: "client-typing",
        channel: "private-orders.42",
        data: { typing: true },
      });
      const privWhisper = await c2.nextFrame();
      assert.equal(privWhisper.event, "client-typing");
      assert.equal(privWhisper.channel, "private-orders.42");
      assert.deepEqual(privWhisper.data, { typing: true });
      await c1.expectNoMessage(100);

      // 5. Presence channel: subscription snapshot, member_added, whisper, member_removed on unsubscribe & disconnect
      const presAuth1 = server.reverb.signAuth(sid1, "presence-chat", {
        user_id: "u1",
        user_info: { name: "Ada" },
      });
      c1.sendJson({
        event: "pusher:subscribe",
        data: {
          channel: "presence-chat",
          auth: presAuth1.auth,
          channel_data: presAuth1.channel_data,
        },
      });
      const presSub1 = await c1.nextFrame();
      assert.equal(presSub1.event, "pusher_internal:subscription_succeeded");
      assert.equal(presSub1.channel, "presence-chat");
      assert.deepEqual(presSub1.data, {
        presence: { count: 1, ids: ["u1"], hash: { u1: { name: "Ada" } } },
      });

      const presAuth2 = server.reverb.signAuth(sid2, "presence-chat", {
        user_id: "u2",
        user_info: { name: "Alan" },
      });
      c2.sendJson({
        event: "pusher:subscribe",
        data: {
          channel: "presence-chat",
          auth: presAuth2.auth,
          channel_data: presAuth2.channel_data,
        },
      });
      const presSub2 = await c2.nextFrame();
      assert.equal(presSub2.event, "pusher_internal:subscription_succeeded");
      assert.equal((presSub2.data["presence"] as { count: number }).count, 2);

      const addedFrame = await c1.nextFrame();
      assert.equal(addedFrame.event, "pusher_internal:member_added");
      assert.equal(addedFrame.channel, "presence-chat");
      assert.deepEqual(addedFrame.data, { user_id: "u2", user_info: { name: "Alan" } });

      // Presence whisper
      c2.sendJson({
        event: "client-cursor",
        channel: "presence-chat",
        data: { x: 10, y: 20 },
      });
      const presWhisper = await c1.nextFrame();
      assert.equal(presWhisper.event, "client-cursor");
      assert.deepEqual(presWhisper.data, { x: 10, y: 20 });

      // Stats check
      const stats = server.reverb.stats();
      assert.equal(stats.connections, 2);
      assert.equal(stats.channels, 3);
      assert.equal(stats.subscriptions, 6);
      assert.equal(stats.channelDetails["presence-chat"]?.presence?.count, 2);

      // Unsubscribe from news stops broadcasts
      c1.sendJson({ event: "pusher:unsubscribe", data: { channel: "news" } });
      await new Promise((r) => setTimeout(r, 40));
      assert.equal(server.reverb.subscriberCount("news"), 1);

      // Disconnecting c2 emits member_removed to c1
      await c2.close();
      const removedFrame = await c1.nextFrame();
      assert.equal(removedFrame.event, "pusher_internal:member_removed");
      assert.equal(removedFrame.channel, "presence-chat");
      assert.deepEqual(removedFrame.data, { user_id: "u2" });

      // Health endpoint works over HTTP on the same server
      const healthRes = await fetch(`${server.url}/up`);
      assert.equal(healthRes.status, 200);
      const healthBody = (await healthRes.json()) as { status: string; protocol: number };
      assert.equal(healthBody.status, "ok");
      assert.equal(healthBody.protocol, 7);

      await c1.close();
    } finally {
      await server.close();
    }
  });

  it("rejects unknown appKey with Pusher error 4001 and handles extended RFC 6455 payloads on createNodeHttpServer", async () => {
    const hub = new ReverbHub({ appKey: "valid-app", appSecret: "s3cr3t" });
    const server = await createNodeHttpServer(
      async (req) => TarvaResponse.json({ path: req.path }),
      {
        host: "127.0.0.1",
        port: 0,
        reverb: { hub },
      },
    );

    try {
      // HTTP route still works alongside WebSocket upgrades
      const httpRes = await fetch(`${server.url}/hello`);
      assert.equal(httpRes.status, 200);
      assert.deepEqual(await httpRes.json(), { path: "/hello" });

      // Unknown appKey closes with code 4001
      const bad = new WsTestClient(`ws://127.0.0.1:${server.port}/app/wrong-app`);
      const errFrame = await bad.nextFrame();
      assert.equal(errFrame.event, "pusher:error");
      assert.equal(errFrame.data["code"], 4001);
      const closeInfo = await bad.closed();
      assert.equal(closeInfo.code, 4001);

      // Extended payload length (> 65535 bytes) round-trips cleanly over RFC 6455 framing
      const good = new WsTestClient(`ws://127.0.0.1:${server.port}/app/valid-app`);
      await good.opened();
      await good.nextFrame(); // connection_established
      good.sendJson({ event: "pusher:subscribe", data: { channel: "big" } });
      await good.nextFrame(); // subscription_succeeded

      const largeText = "A".repeat(70_000);
      hub.broadcast("big", "bulk", { payload: largeText });
      const bigFrame = await good.nextFrame();
      assert.equal(bigFrame.event, "bulk");
      assert.equal((bigFrame.data["payload"] as string).length, 70_000);

      await good.close();
    } finally {
      await server.close();
    }
  });
});
