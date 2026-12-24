---
title: Testing Getting Started
lead: Fast, deterministic integration and unit tests with zero-socket TestClient, transaction-isolated RefreshDatabase, MutableClock time travel, and per-application fakes for every framework subsystem.
---

## Test Architecture Overview

Tarva is designed from the ground up for fast, parallel, flake-free testing in both Java 27 (`tarva-testing` + `tarva-database`) and TypeScript (`@tarvajs/testing`):

- **Zero-socket HTTP dispatch**: `TestClient` sends requests straight through your `Application` (routing, middleware, cookies, sessions, auth, validation, exception rendering) without binding ports or opening sockets.
- **Per-application isolation**: Services, clocks, and fakes live inside each `Application` instance (`ScopedValue` in Java, `AsyncLocalStorage` in TypeScript) rather than global static singletons, so tests run safely in parallel.
- **Deterministic clocks**: Framework code reads time from the application's injected clock (`MutableClock`), eliminating flaky `Thread.sleep(...)` / `setTimeout(...)` waits when testing cache TTLs, rate limits, TOTP windows, workflows, or scheduled tasks.

Run your test suite with `tarva test` (or `./gradlew test` in Java / `bun test` or `vitest` in TypeScript).

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.testing.DatabaseAssertions;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import dev.tarva.testing.TestHarness;
import java.util.Map;
import org.junit.jupiter.api.Test;

@Test
void createsPostAndVerifiesDatabase() {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    try (TestHarness test = TestHarness.of(buildTestApp(clock), clock)) {
        test.http()
            .actingAs(admin)
            .postJson("/api/posts", Map.of("title", "Hello", "body", "World"))
            .assertCreated()
            .assertJsonPath("title", "Hello");

        test.app().run(() ->
            DatabaseAssertions.assertDatabaseHas("posts", Values.of("title", "Hello"))
        );
    }
}
```
```ts TypeScript
import { Application, Env, MutableClock } from "@tarvajs/core";
import { assertDatabaseHas, TestClient } from "@tarvajs/testing";

it("creates a post and verifies the database", async () => {
  const clock = new MutableClock("2026-01-01T00:00:00Z");
  const app = buildTestApp(clock);
  const client = TestClient.of(app);

  const res = await client
    .actingAs(admin)
    .postJson("/api/posts", { title: "Hello", body: "World" });

  res.assertCreated().assertJsonPath("title", "Hello");
  await assertDatabaseHas(db, "posts", { title: "Hello" });
});
```
:::

## `TestClient`, `actingAs` & `withoutMiddleware`

`TestClient` models a single browser session (maintaining cookies across requests and sending `Sec-Fetch-Site: same-origin` in Java so CSRF-protected form posts work cleanly). Call `.newBrowser()` whenever a test needs a second isolated user session.

For full response assertion coverage (`assertJson`, `AssertableJson`, validation errors, cookies, sessions, redirects, and Inertia pages), see [HTTP Tests](../http-tests/).

:::tabs
```java Java 27
import dev.tarva.rate.Throttle;
import dev.tarva.testing.TestClient;
import java.util.Map;

TestClient client = TestClient.of(app);

// Authenticate as a user (works for both session auth and stateless token guards):
client.actingAs(admin)
    .withHeader("X-Tenant", "acme")
    .getJson("/api/admin/metrics")
    .assertOk();

// Bearer token, Basic auth, pre-seeded session, and redirect following:
client.withToken(apiToken).getJson("/api/profile").assertOk();
client.withBasicAuth("ops", "secret").get("/metrics").assertOk();
client.withSession(Map.of("coupon", "SAVE10"))
    .followingRedirects()
    .postForm("/checkout", Map.of("plan", "pro"))
    .assertOk();

// Bypass all middleware, specific middleware classes, or named aliases/groups:
client.withoutMiddleware().postJson("/api/internal", payload).assertOk();
client.withoutMiddleware(Throttle.class).postJson("/api/login", creds).assertOk();
client.withoutMiddleware("throttle", "verified").get("/dashboard").assertOk();

// Propagate uncaught exceptions directly to the test instead of rendering HTTP 500:
client.withoutExceptionHandling().get("/broken");
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";

const client = TestClient.of(app);

// Authenticate as a principal, set headers/tokens, seed sessions, or follow redirects:
(await client.actingAs(admin).withHeader("X-Tenant", "acme").getJson("/api/admin/metrics"))
  .assertOk();

(await client.withToken(apiToken).getJson("/api/profile")).assertOk();
(await client.withBasicAuth("ops", "secret").get("/metrics")).assertOk();

(
  await client
    .withSession({ coupon: "SAVE10" })
    .followingRedirects()
    .postForm("/checkout", { plan: "pro" })
).assertOk();

// Bypass all middleware or specific named aliases/groups:
(await client.withoutMiddleware().postJson("/api/internal", payload)).assertOk();
(await client.withoutMiddleware("throttle", "verified").get("/dashboard")).assertOk();

// Re-enable middleware or propagate uncaught exceptions directly to the test:
const strict = client.withoutMiddleware().withMiddleware();
await client.withoutExceptionHandling().get("/broken");

// Open a second browser session with an empty cookie jar:
const guest = client.newBrowser();
(await guest.get("/dashboard")).assertRedirect("/login");
```
:::

## Database Isolation & Assertions

Use `RefreshDatabase` to migrate your test database once and wrap every test inside a transaction (or nested savepoint) that **automatically rolls back** when the test finishes — keeping database tests fast even with dozens of tables. Use `DatabaseTransactions` directly when your schema is already migrated.

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.testing.DatabaseAssertions;
import dev.tarva.database.testing.DatabaseTransactions;
import dev.tarva.database.testing.RefreshDatabase;

private static final RefreshDatabase REFRESH = RefreshDatabase.of(AppMigrations.all());

@Test
void isolatesWritesAndChecksQueryCount() throws Exception {
    REFRESH.run(db, () -> {
        // Every write inside this lambda is rolled back automatically on exit:
        Posts.create(Values.of("title", "Draft", "user_id", 1L));

        DatabaseAssertions.assertDatabaseHas("posts", Values.of("title", "Draft"));
        DatabaseAssertions.assertDatabaseMissing("posts", Values.of("title", "Deleted"));
        DatabaseAssertions.assertDatabaseCount("posts", 1);
        DatabaseAssertions.assertSoftDeleted("posts", Values.of("id", 99L)); // checks deleted_at IS NOT NULL

        // Guard against N+1 regressions with exact or bounded query count assertions:
        DatabaseAssertions.assertMaxQueryCount(2, () -> Posts.with("author").all());
    });
}
```
```ts TypeScript
import {
  DatabaseAssertions,
  DatabaseTransactions,
  RefreshDatabase,
  assertDatabaseCount,
  assertDatabaseEmpty,
  assertDatabaseHas,
  assertDatabaseMissing,
  assertNotSoftDeleted,
  assertSoftDeleted,
} from "@tarvajs/testing";

const refresh = new RefreshDatabase({
  db,
  migrate: () => runMigrations(db),
  seed: () => seedTestData(db),
});

it("rolls back all writes after each test", async () => {
  await refresh.run(async () => {
    await db.table("posts").insert({ title: "Draft", user_id: 1 });

    await assertDatabaseHas(db, "posts", { title: "Draft" });
    await assertDatabaseMissing(db, "posts", { title: "Deleted" });
    await assertDatabaseCount(db, "posts", 1);

    // Or use the bound DatabaseAssertions instance:
    const assertDb = new DatabaseAssertions(db);
    await assertDb.notSoftDeleted("posts", { title: "Draft" });
  });

  // Rolled back cleanly:
  await assertDatabaseEmpty(db, "posts");
});
```
:::

## Time Travel (`MutableClock`)

Inject a `MutableClock` via `.withClock(clock)` when configuring your test `Application` to freeze, jump forward/backward, or reset time deterministically across cache entries, rate limiters, sessions, tokens, queues, workflows, and schedulers.

:::tabs
```java Java 27
import dev.tarva.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;

MutableClock clock = MutableClock.startingAtEpochOf2026();
Application app = Application.configure(env).withClock(clock).build();

clock.travel(Duration.ofMinutes(10));                         // advance by 10m
clock.travelTo(Instant.parse("2026-06-01T12:00:00Z"));        // jump to exact instant
clock.freezeSecond();                                         // truncate sub-second precision
clock.travel(Duration.ofHours(1), () -> verifyExpired());     // scoped shift, auto-restores
clock.travelBack();                                           // reset to initial start instant
```
```ts TypeScript
import { Application, Env, MutableClock } from "@tarvajs/core";

const clock = new MutableClock("2026-01-01T00:00:00Z");
const app = Application.configure(Env.of({ APP_ENV: "testing" }))
  .withClock(clock)
  .build();

clock.travelSeconds(600);                   // advance by 10m
clock.travel(500);                          // advance by 500ms
clock.travelTo("2026-06-01T12:00:00Z");     // jump to exact timestamp
clock.travelBack();                         // reset to initial timestamp
```
:::

## Unified `TestHarness` (Java) & Subsystem Fakes

In Java, `TestHarness.of(app, clock)` bundles `app()`, `clock()`, `http()`, service swapping (`swap(key, replacement)`), and every framework fake with automatic cleanup when closed in a `try`-with-resources block.

### Overview of Built-In Test Fakes

| Fake | Java 27 | TypeScript | Purpose |
| --- | --- | --- | --- |
| `HttpFake` | `HttpFake.on(app)` / `harness.fakeHttp()` | `HttpFake.on(app)` (`@tarvajs/core`) | Stub outbound HTTP calls, sequences, failures & stray-request guards ([HTTP Client](../http-client/)) |
| `QueueFake` | `QueueFake.on(app)` / `harness.fakeQueue()` | `new QueueFake()` (`@tarvajs/async`) | Intercept dispatched jobs and assert payload, queue, delay, and count ([Queues](../queues/)) |
| `EventFake` | `EventFake.on(app)` / `harness.fakeEvents()` | `new EventFake()` (`@tarvajs/async`) | Capture dispatched domain events (full or partial faking) ([Events](../events/)) |
| `MailFake` | `MailFake.on(app)` / `harness.fakeMail()` | `new MailFake()` (`@tarvajs/async`) | Capture outbound emails and assert recipients, subjects, and content ([Mail](../mail/)) |
| `NotificationFake` | `NotificationFake.on(app)` / `harness.fakeNotifications()` | `new NotificationFake()` (`@tarvajs/async`) | Capture multi-channel notifications sent to notifiables ([Notifications](../mail/#multi-channel-notifications)) |
| `BroadcastFake` | `BroadcastFake.on(app)` / `harness.fakeBroadcast()` | `new BroadcastFake()` (`@tarvajs/async`) | Capture WebSocket broadcast events and channel targets ([Broadcasting](../broadcasting/)) |
| `StorageFake` / `MemoryDisk` | `StorageFake.on(app, disk)` / `harness.fakeStorage()` | `new StorageFake()` / `new MemoryDisk()` (`@tarvajs/async`) | Replace local/S3 disks with an in-memory disk and assert files ([File Storage](../filesystem/)) |
| `ProcessFake` | `ProcessFake.on(app)` / `harness.fakeProcesses()` | `new ProcessFake()` (`@tarvajs/async`) | Stub external OS commands, timeouts, and sequences ([Processes](../processes/)) |
| `FeatureFake` | `FeatureFake.on(app)` / `harness.fakeFeatures()` | `new FeatureFake()` (`@tarvajs/async`) | Override feature flag states per test and assert evaluations ([Feature Flags](../features/)) |
| `OidcFake` | `OidcFake.on(app)` / `harness.fakeOidc()` | `new OidcFake()` (`@tarvajs/security`) | Mint signed test ID tokens and JWKS without calling external IdPs |
| `OAuthFake` | `OAuthFake.on(app)` / `harness.fakeOAuth()` | `new OAuthFake()` (`@tarvajs/security`) | Stub OAuth 2.0 social/provider flows without external HTTP calls |
| `TestConsole` | `TestConsole.of(console)` (`tarva-testing`) | `TestConsole.of(console)` (`@tarvajs/console`) | Execute CLI commands in-memory and assert exit codes and output ([Console](../console/)) |

```java Java 27
try (TestHarness test = TestHarness.of(buildTestApp(clock), clock)) {
    var http = test.fakeHttp().preventStrayRequests();
    var queue = test.fakeQueue();
    var events = test.fakeEvents();
    var mail = test.fakeMail();
    var storage = test.fakeStorage();

    http.respond("https://api.stripe.com/*", HttpFake.json(Map.of("id", "ch_1")));

    test.http()
        .actingAs(user)
        .postJson("/api/checkout", Map.of("plan", "pro"))
        .assertCreated();

    events.assertDispatched(OrderPlaced.class);
    queue.assertPushed(SendInvoiceEmail.class);
    mail.assertNothingSent(); // deferred to the queued job
    storage.assertDirectoryEmpty("exports");
} // automatically restores all fakes, swaps, and closes the Application
```
