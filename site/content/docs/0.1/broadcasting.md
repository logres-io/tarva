---
title: Broadcasting
lead: Real-time WebSocket event delivery speaking the Pusher / Laravel Reverb v7 wire protocol with public, private, and presence channels, Redis multi-node fan-out, and zero-socket test fakes.
---

## Architecture & Configuration

Tarva implements the **Pusher / Laravel Reverb v7** WebSocket protocol directly in both runtimes (`/app/{appKey}`) — no external WebSocket broker is required for single-node deployments:

- **Java 27 (`tarva-http-vertx`):** When `BroadcastManager.KEY` is bound, `VertxHttpServer` automatically mounts the Reverb WebSocket endpoint, handling `pusher:connection_established`, `pusher:ping`/`pong`, `pusher:subscribe`, `pusher:unsubscribe`, `client-*` whispers, and presence `pusher_internal:member_added` / `member_removed` frames via `BroadcastHub`.
- **TypeScript (`@tarvajs/runtime-bun` & `@tarvajs/runtime-node`):** Zero-dependency `ReverbHub` and `createReverbServer(...)` (or `{ reverb }` on `BunServerAdapter` / `NodeHttpServerAdapter`) mount `/app/{appKey}` natively on `Bun.serve` WebSockets and Node.js RFC 6455 upgrades.

For horizontal scaling across multiple nodes, swap the driver to `RedisBroadcaster` so any node publishing an event fans it out via Redis Pub/Sub to every instance's local subscribers.

:::tabs
```java Java 27
import dev.tarva.broadcast.BroadcastManager;
import dev.tarva.foundation.Application;
import dev.tarva.redis.RedisBroadcast;

// Single-node in-process Reverb / memory hub (reads REVERB_APP_KEY, REVERB_APP_SECRET,
// BROADCAST_CONNECTION; built-in drivers: "reverb", "memory", "log", "null" / "discard"):
Application app = Application.configure(env)
    .withServices(BroadcastManager.KEY, BroadcastManager::boot)
    .build();

// Multi-node cluster fan-out via Redis Pub/Sub (set BROADCAST_CONNECTION=redis):
Application clusterApp = Application.configure(env)
    .withServices(BroadcastManager.KEY, RedisBroadcast::boot)
    .build();
```
```ts TypeScript
import { BroadcastManager, RedisBroadcaster, RedisClient } from "@tarvajs/async";
import { ReverbHub, createReverbServer } from "@tarvajs/runtime-bun"; // or "@tarvajs/runtime-node"

// Pusher / Reverb v7 broadcaster + HMAC channel authenticator:
const broadcast = new BroadcastManager(
  process.env.REVERB_APP_KEY ?? "tarva-key",
  process.env.REVERB_APP_SECRET ?? "tarva-secret",
);

// Zero-dep Reverb/Pusher v7 WebSocket server at /app/{appKey}:
const hub = new ReverbHub({
  appKey: process.env.REVERB_APP_KEY ?? "tarva-key",
  appSecret: process.env.REVERB_APP_SECRET ?? "tarva-secret",
});
const reverbServer = await createReverbServer({ host: "127.0.0.1", port: 8080, hub });

// Multi-node horizontal fan-out via Redis Pub/Sub:
const redis = new RedisClient(process.env.REDIS_URL ?? "redis://127.0.0.1:6379/0");
const clusterBroadcast = new RedisBroadcaster(redis, "broadcast:", broadcast);

// Subscribe to cluster broadcasts on another node:
const sub = await clusterBroadcast.subscribe("orders.42", (event) => {
  console.log(event.channel, event.event, event.data);
});
```
:::

## Channel Types & Broadcast Events

Tarva supports all three Pusher/Reverb channel scopes via `Channel` (Java) or standard prefixes (TypeScript):

- **Public channels** (`Channel.of("announcements")` / `"announcements"`): Anyone can subscribe without authentication.
- **Private channels** (`Channel.privateChannel("orders.42")` -> `"private-orders.42"`): Requires an HMAC-SHA256 signed `auth` token from `/broadcasting/auth`.
- **Presence channels** (`Channel.presence("room.5")` -> `"presence-room.5"`): Requires signed `auth` + `channel_data` JSON identifying the connected member; automatically tracks online member snapshots and broadcasts join/leave notifications.

### Sending Broadcasts

In Java, implement `ShouldBroadcast` on a record and call `Broadcast.send(event)` (or `Broadcast.toOthers(socketId, event)` to exclude the originating browser tab, or ad-hoc `Broadcast.send(channels, eventName, data)`). Inside a `DB.transaction(...)`, broadcasts automatically wait for `AfterCommit` unless `broadcastImmediately()` returns `true`.

:::tabs
```java Java 27
import dev.tarva.broadcast.Broadcast;
import dev.tarva.broadcast.Channel;
import dev.tarva.broadcast.ShouldBroadcast;
import java.util.List;
import java.util.Map;

public record OrderShipped(long orderId, String trackingNumber) implements ShouldBroadcast {
    @Override
    public List<Channel> broadcastOn() {
        return List.of(Channel.privateChannel("orders." + orderId));
    }

    @Override
    public String broadcastAs() {
        return "OrderShipped"; // defaults to getClass().getSimpleName()
    }

    @Override
    public Map<String, Object> broadcastWith() {
        return Map.of("orderId", orderId, "trackingNumber", trackingNumber);
    }
}

// Broadcast after enclosing DB transaction commits:
Broadcast.send(new OrderShipped(42, "TRK-991"));

// Exclude the sender's own WebSocket tab (using X-Socket-ID header from client):
Broadcast.toOthers(request.header("X-Socket-ID"), new OrderShipped(42, "TRK-991"));

// Ad-hoc broadcast without a ShouldBroadcast record:
Broadcast.send(
    List.of(Channel.of("status")),
    "SystemNotice",
    Map.of("message", "Maintenance starts at 02:00 UTC")
);
```
```ts TypeScript
// Publish to public, private, or presence channels:
await broadcast.publish("private-orders.42", "OrderShipped", {
  orderId: 42,
  trackingNumber: "TRK-991",
});

// Publish across nodes with RedisBroadcaster:
await clusterBroadcast.publish("private-orders.42", "OrderShipped", {
  orderId: 42,
  trackingNumber: "TRK-991",
});
```
:::

## Private & Presence Channel Authorization

Mount `POST /broadcasting/auth` behind your authentication middleware to sign Pusher/Reverb v7 HMAC-SHA256 tokens (`<appKey>:<hmac-sha256>`).

In both Java (`Broadcast.channel` / `Broadcast.authHandler()`) and TypeScript (`broadcast.channel` / `broadcast.authHandler()`), register route-style channel patterns (with any `private-` or `presence-` prefix stripped) and mount the built-in auth handler behind your auth middleware. Return `true`/`false` for private channels, and a member object (`PresenceMember` in Java, `{ user_id, user_info }` in TypeScript) for presence channels.

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.broadcast.Broadcast;
import dev.tarva.broadcast.PresenceMember;
import java.util.Map;

// 1. Register channel authorization rules (at boot):
Broadcast.channel("orders.{orderId}", (req, params) -> {
    long orderId = Long.parseLong(params.get("orderId"));
    return orderRepository.belongsToUser(orderId, Auth.id());
});

Broadcast.channel("room.{roomId}", (req, params) -> {
    User user = Auth.user(User.class);
    if (user == null || !roomService.canJoin(params.get("roomId"), user.id())) {
        return false; // returns HTTP 403
    }
    return PresenceMember.of(
        String.valueOf(user.id()),
        Map.of("name", user.name(), "avatar", user.avatarUrl())
    );
});

// 2. Mount the built-in auth endpoint behind session/token auth:
router.post("/broadcasting/auth", Broadcast.authHandler())
    .middleware("auth");
```
```ts TypeScript
import { Auth, authenticate } from "@tarvajs/security";

// 1. Register channel authorization rules (patterns match without private-/presence- prefix):
broadcast.channel("orders.{orderId}", async (_req, params) => {
  const user = Auth.requireCustomer();
  return orderBelongsToUser(Number(params["orderId"]), user.id);
});

broadcast.channel("room.{roomId}", async (_req, params) => {
  const user = Auth.requireCustomer();
  if (!(await roomService.canJoin(params["roomId"]!, user.id))) {
    return false; // returns HTTP 403
  }
  return { user_id: String(user.id), user_info: { name: user.name } };
});

// 2. Mount the built-in auth endpoint behind session/token auth:
router.post("/broadcasting/auth", broadcast.authHandler()).middleware(authenticate(auth));
```
:::

## Frontend Client Integration (`laravel-echo` / `pusher-js`)

Because Tarva speaks the standard Pusher / Laravel Reverb v7 protocol, existing `laravel-echo` and `pusher-js` clients connect out of the box without any custom SDK:

```ts TypeScript
import Echo from "laravel-echo";
import Pusher from "pusher-js";

window.Pusher = Pusher;

const echo = new Echo({
  broadcaster: "reverb",
  key: import.meta.env.VITE_REVERB_APP_KEY,
  wsHost: window.location.hostname,
  wsPort: Number(window.location.port || 80),
  wssPort: Number(window.location.port || 443),
  forceTLS: window.location.protocol === "https:",
  enabledTransports: ["ws", "wss"],
  authEndpoint: "/broadcasting/auth",
});

// Private channel subscription
echo.private(`orders.${orderId}`).listen(".OrderShipped", (e: { trackingNumber: string }) => {
  console.log("Shipped:", e.trackingNumber);
});

// Presence channel subscription
echo.join(`room.${roomId}`)
  .here((members) => renderOnlineUsers(members))
  .joining((member) => addOnlineUser(member))
  .leaving((member) => removeOnlineUser(member));
```

## Testing with `BroadcastFake`

Use `BroadcastFake` to capture outgoing broadcasts without opening WebSocket connections or Redis sockets and assert channel names, event names, and payloads.

:::tabs
```java Java 27
import dev.tarva.broadcast.BroadcastFake;

try (BroadcastFake fake = BroadcastFake.on(app)) {
    TestClient.of(app)
        .postJson("/api/orders/42/ship", Map.of("tracking", "TRK-991"))
        .assertStatus(200);

    fake.assertBroadcast("OrderShipped");
    fake.assertBroadcastOn("private-orders.42", "OrderShipped");
    fake.assertBroadcast("OrderShipped", m ->
        "TRK-991".equals(m.data().get("trackingNumber"))
            && m.channels().contains("private-orders.42")
    );
    fake.assertNotBroadcast("OrderCancelled");
}

// Verify zero broadcasts were sent:
try (BroadcastFake fake = BroadcastFake.on(app)) {
    // ...
    fake.assertNothingBroadcast();
}
```
```ts TypeScript
import { BroadcastFake } from "@tarvajs/async";

const fake = new BroadcastFake("tarva-key", "tarva-secret");

await fake.publish("private-orders.42", "OrderShipped", { tracking: "TRK-991" });

fake.assertBroadcasted("private-orders.42", "OrderShipped");
fake.assertBroadcasted(
  "private-orders.42",
  "OrderShipped",
  (data) => (data as { tracking: string }).tracking === "TRK-991",
);
fake.assertBroadcastedTimes("private-orders.42", "OrderShipped", 1);
fake.assertNotBroadcasted("private-orders.99", "OrderShipped");

fake.reset();
fake.assertNothingBroadcasted();
```
:::
