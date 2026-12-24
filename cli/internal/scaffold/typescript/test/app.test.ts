import { describe, it } from "node:test";
import { TestClient } from "@tarvajs/testing";
import { testApp } from "./support.ts";

describe("Tarva TypeScript starter app", () => {
  it("renders the home page, health check, dashboard, and Datastar SSE", async () => {
    const app = await testApp();
    const client = TestClient.of(app);

    (await client.get("/")).assertOk().assertSee("Welcome to Tarva TypeScript");
    (await client.getJson("/up")).assertOk().assertJsonPath("status", "ok");
    (await client.get("/_tarva")).assertOk().assertSee("System Overview");
    (await client.get("/ping-sse")).assertOk().assertSee("Live SSE reply from Tarva TypeScript!");

    await app.close();
  });
});
