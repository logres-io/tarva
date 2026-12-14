---
title: Testing Getting Started
lead: Fast, deterministic integration tests powered by injected Clocks, in-memory SQLite, and TestClient.
---

## Running Tests

Run `seroni test` in any Java or TypeScript project. Every test runs against a fresh `Application` instance with an injected `MutableClock` (`clock.travel(...)`) so TTLs, TOTP windows, token expiry, and queue backoffs are 100% deterministic — never flaky `sleep()` calls.

:::tabs
```java Java 27
@Test
void createsPostAndVerifiesDatabase() {
    TestClient client = TestClient.of(app);
    client.actingAs(admin)
        .postJson("/api/posts", Map.of("title", "Hello", "body", "World"))
        .assertCreated()
        .assertJsonPath("title", "Hello");

    DatabaseAssertions.assertDatabaseHas("posts", Map.of("title", "Hello"));
}
```
```ts TypeScript
it("creates a post and validates ETag optimistic locking", async () => {
  const client = TestClient.of(app);
  const res = await client.postJson("/api/posts", { title: "Hello", body: "World" });
  res.assertStatus(201).assertJsonPath("title", "Hello");
});
```
:::
