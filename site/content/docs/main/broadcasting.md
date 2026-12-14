---
title: Broadcasting
lead: Real-time WebSockets speaking the Pusher / Laravel Reverb v7 protocol with public, private, and presence channels.
---

## Reverb / Pusher Protocol v7

Seroni implements the Pusher / Laravel Reverb v7 wire protocol directly inside `seroni-http-vertx` (`/app/{appKey}`) with optional Redis Pub/Sub multi-node fan-out (`RedisBroadcaster`) and full HMAC-SHA256 channel authentication (`/broadcasting/auth`) for `private-*` and `presence-*` channels.

:::tabs
```java Java 27
public record OrderShipped(long orderId, String tracking)
    implements ShouldBroadcast, AfterCommit {
    @Override public List<Channel> broadcastOn() {
        return List.of(Channel.privateChannel("orders." + orderId));
    }
}

Events.dispatch(new OrderShipped(42, "TRK-991"));
```
```ts TypeScript
const broadcast = new BroadcastManager(appKey, appSecret);

// Authenticate private/presence WebSocket subscriptions:
router.post("/broadcasting/auth", (req) => {
  const { socket_id, channel_name } = req.json<{ socket_id: string; channel_name: string }>();
  return SeroniResponse.json(broadcast.authenticateChannel(socket_id, channel_name));
});

await broadcast.publish("private-orders.42", "OrderShipped", { tracking: "TRK-991" });
```
:::

## Testing with `BroadcastFake`

Swap the broadcaster in tests to assert events and channel targets without opening WebSocket connections: `broadcast.assertBroadcasted("private-orders.42", "OrderShipped")`.
