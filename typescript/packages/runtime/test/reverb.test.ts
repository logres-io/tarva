import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { describe, it } from "node:test";
import { ReverbHub, createReverbServer } from "@tarvajs/runtime";

describe("@tarvajs/runtime conditional export Reverb WebSocket server", () => {
  it("runs ReverbHub over the active native runtime and verifies BroadcastManager-compatible HMAC signatures", async () => {
    const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
    const hub = new ReverbHub({ appKey: "dual-key", appSecret: "dual-secret" });
    const server = await createReverbServer({ host: "127.0.0.1", port: 0, hub });

    try {
      assert.equal(server.engine, isBun ? "Bun.serve" : "node:http");

      const ws = new WebSocket(server.wsUrl);
      const frames: Array<{ event: string; channel?: string; data: Record<string, unknown> }> = [];
      let waiter: (() => void) | undefined;

      ws.addEventListener("message", (ev) => {
        const parsed = JSON.parse(String(ev.data)) as {
          event: string;
          channel?: string;
          data?: string;
        };
        frames.push({
          event: parsed.event,
          ...(parsed.channel !== undefined ? { channel: parsed.channel } : {}),
          data: parsed.data ? (JSON.parse(parsed.data) as Record<string, unknown>) : {},
        });
        const w = waiter;
        waiter = undefined;
        w?.();
      });

      const nextFrame = async () => {
        if (frames.length === 0) {
          await new Promise<void>((resolve, reject) => {
            const t = setTimeout(() => reject(new Error("Timed out waiting for WS frame")), 3000);
            waiter = () => {
              clearTimeout(t);
              resolve();
            };
          });
        }
        return frames.shift()!;
      };

      const est = await nextFrame();
      assert.equal(est.event, "pusher:connection_established");
      const socketId = String(est.data["socket_id"]);

      // Sign exactly as BroadcastManager.authenticateChannel does
      const sig = createHmac("sha256", "dual-secret")
        .update(`${socketId}:private-alerts`)
        .digest("hex");
      ws.send(
        JSON.stringify({
          event: "pusher:subscribe",
          data: { channel: "private-alerts", auth: `dual-key:${sig}` },
        }),
      );
      const sub = await nextFrame();
      assert.equal(sub.event, "pusher_internal:subscription_succeeded");
      assert.equal(sub.channel, "private-alerts");

      hub.broadcast("private-alerts", "alert.created", { severity: "high" });
      const alert = await nextFrame();
      assert.equal(alert.event, "alert.created");
      assert.deepEqual(alert.data, { severity: "high" });

      ws.close(1000, "bye");
    } finally {
      await server.close();
    }
  });
});
