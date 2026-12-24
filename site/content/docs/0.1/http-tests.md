---
title: HTTP, Inertia & Fakes
lead: Test routes, forms, JSON APIs, Inertia pages, outbound HTTP calls, queues, mail, broadcasts, OIDC logins, and external processes with zero network overhead.
---

## Testing HTTP Endpoints with `TestClient`

`TestClient.of(app)` dispatches requests directly through your application router and middleware stack without opening sockets, maintaining a per-client cookie jar across requests.

:::tabs
```java Java 27
var client = TestClient.of(app);

client.withToken(apiToken)
    .postJson("/api/posts", Map.of("title", "Launch", "published", true))
    .assertCreated()
    .assertJson(json -> json
        .where("title", "Launch")
        .where("published", true)
        .etc());

client.postForm("/login", Map.of("email", "ada@tarva.dev", "password", "secret"))
    .assertRedirect("/dashboard");

client.asInertia("1")
    .get("/projects")
    .assertOk()
    .assertInertia("Projects/Index")
    .assertProp("title", "Projects");
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";

const client = TestClient.of(app);

(await client
  .withToken(apiToken)
  .postJson("/api/posts", { title: "Launch", published: true }))
  .assertCreated()
  .assertJson({ title: "Launch", published: true });

(await client.postForm("/login", { email: "ada@tarva.dev", password: "secret" }))
  .assertRedirect("/dashboard");

(await client.withHeader("X-Inertia", "true").get("/projects"))
  .assertOk()
  .assertInertia("Projects/Index", (props) => {
    expect(props.title).toBe("Projects");
  });
```
:::

## Faking Outbound HTTP Calls (`HttpFake`)

Combine `TestClient` with `HttpFake.on(app)` (or `Http.fake(...)` inside an app scope) to verify endpoints that call upstream APIs deterministically:

:::tabs
```java Java 27
var http = HttpFake.on(app)
    .preventStrayRequests()
    .respond("https://api.stripe.com/v1/charges*", HttpFake.json(Map.of("id", "ch_123")));

var client = TestClient.of(app);
client.withToken(apiToken)
    .postJson("/api/checkout", Map.of("amount", 4900))
    .assertCreated()
    .assertJsonPath("charge_id", "ch_123");

http.assertSentCount(1)
    .assertSent(req -> req.url().contains("/v1/charges"));
```
```ts TypeScript
import { HttpFake } from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";

const http = HttpFake.on(app)
  .preventStrayRequests()
  .respond("https://api.stripe.com/v1/charges*", HttpFake.json({ id: "ch_123" }));

const client = TestClient.of(app);
(await client.withToken(apiToken).postJson("/api/checkout", { amount: 4900 }))
  .assertCreated()
  .assertJsonPath("charge_id", "ch_123");

http.assertSentCount(1)
  .assertSent((req) => req.url.includes("/v1/charges"));
```
:::

## Built-In Test Doubles

| Subsystem | Test Double | What You Can Assert |
|---|---|---|
| HTTP & Sessions | `TestClient` / `TestResponse` | Status, headers, cookie jar, `assertJson`, `assertJsonPath`, `assertSee`, `assertInertia` |
| Outbound HTTP | `HttpFake` / `Http.fake(...)` | `preventStrayRequests()`, `assertSent`, `assertSentInOrder`, `assertNotSent`, `assertSentCount` |
| Queues | `QueueFake` | `assertPushed(jobName, predicate)`, `assertNothingPushed()` |
| Mail & Notifications | `MailFake` / `NotificationFake` | `assertSent(predicate)` / `assertSentTo(...)` on subject, recipients, notification type |
| Storage | `StorageFake` / `MemoryDisk` | `assertExists`, `assertMissing`, `assertCount` with zero disk I/O |
| Broadcasting | `BroadcastFake` / `BroadcastManager` | `assertBroadcasted(channel, event)` |
| Enterprise OIDC | `OidcFake` | Deterministic code → `WorkforcePrincipal` exchange (zero network) |
| Processes | `ProcessFake` | Stub stdout/exit code by pattern or prefix and assert invoked commands |
| Time | `MutableClock` | `travel(ms)`, `travelSeconds(s)`, `travelTo(date)`, `travelBack()` |
