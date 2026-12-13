# Design: Broadcasting & WebSockets (Reverb-Compatible)

Packages `io.belac.larajava.broadcast` (`larajava-core`), `io.belac.larajava.http.vertx`
(`ReverbWebSocket`), and `io.belac.larajava.redis` (`RedisBroadcaster`).

## Core API

- `Channel`: `@ValueBased` record `(String name)` with `Channel.of(name)`,
  `Channel.privateChannel(name)` (`private-<name>`), and `Channel.presence(name)`
  (`presence-<name>`).
- `ShouldBroadcast`: interface with `List<Channel> broadcastOn()`, `default String broadcastAs()`,
  `Map<String, @Nullable Object> broadcastWith()`, and `default boolean broadcastImmediately()`
  (`false` defers until outermost DB transaction commits via `AfterCommit`).
- `Broadcast`: static facade (`send`, `toOthers`, `channel`, `authHandler`, `hub`).
- `BroadcastManager` (`ServiceKey<BroadcastManager> KEY`):
  - Drivers: `memory` / `reverb` (default, publishes into local `BroadcastHub`), `log`, `null`/`discard`,
    plus pluggable drivers such as `RedisBroadcaster`.
  - Channel authorization: pattern matching (`orders.{orderId}`) via `ChannelAuthorizer`; signs and
    verifies Pusher/Reverb HMAC-SHA256 channel auth tokens (`<appKey>:<hmac>`); exposes
    `Broadcast.authHandler()` for `POST /broadcasting/auth`.
  - `BroadcastFake`: per-app test fake (`BroadcastFake.on(app)`, `assertBroadcast`, `assertBroadcastOn`,
    `assertNothingBroadcast`).

## Reverb / Pusher WebSocket Server (`larajava-http-vertx`)

- Upgrades WebSocket connections at `/app/{appKey}` on the existing Vert.x HTTP server.
- Implements Pusher Protocol v7 JSON frames:
  - `pusher:connection_established`, `pusher:ping` / `pusher:pong`
  - `pusher:subscribe` (public, authenticated `private-*`, authenticated `presence-*` with
    `pusher_internal:subscription_succeeded`, `pusher_internal:member_added`, `pusher_internal:member_removed`)
  - `pusher:unsubscribe`, `client-*` whisper events, and `exceptSocketId` exclusion for `toOthers`.

## Redis Pub/Sub Fan-Out (`larajava-redis`)

- `RedisBroadcaster`: publishes serialized `BroadcastMessage` payloads via Redis `PUBLISH` and
  runs one virtual-thread subscriber (`SUBSCRIBE`) feeding received messages into the node's
  `BroadcastHub` for multi-instance fan-out.
