import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { openSqlite } from "@tarvajs/runtime";

const pause = () => new Promise((resolve) => setTimeout(resolve, 5));

// Requests share the one connection of a SQLite database.
describe("SQLite transactions of several requests at once", () => {
  const open = async () => {
    const db = await openSqlite(":memory:");
    await db.execute("CREATE TABLE notes (id INTEGER PRIMARY KEY, body TEXT)");
    const bodies = async () => (await db.query("SELECT body FROM notes ORDER BY id")).map((row) => row["body"]);
    return { db, bodies };
  };

  it("run one after another, and one that fails leaves the others alone", async () => {
    const { db, bodies } = await open();
    const results = await Promise.allSettled(
      ["a", "b", "c"].map((body) =>
        db.transaction(async () => {
          await db.table("notes").insert({ body });
          await pause();
          if (body === "b") throw new Error("undo b");
        }),
      ),
    );
    assert.deepEqual(results.map((result) => result.status), ["fulfilled", "rejected", "fulfilled"]);
    assert.deepEqual(await bodies(), ["a", "c"]);
    await db.close();
  });

  it("do not undo a write that another request made meanwhile", async () => {
    const { db, bodies } = await open();
    const failing = db.transaction(async () => {
      await db.table("notes").insert({ body: "undone" });
      await pause();
      throw new Error("undo");
    });
    await Promise.all([assert.rejects(failing, /undo/), db.table("notes").insert({ body: "kept" })]);
    assert.deepEqual(await bodies(), ["kept"]);
    await db.close();
  });

  it("can hold nested transactions that start together", async () => {
    const { db, bodies } = await open();
    await db.transaction(async () => {
      const nested = ["a", "b", "c"].map((body) =>
        db.transaction(async () => {
          await db.table("notes").insert({ body });
          await pause();
          await db.transaction(() => db.table("notes").insert({ body: `${body}, deeper` }));
          if (body === "b") throw new Error("undo b");
        }),
      );
      await Promise.allSettled(nested);
    });
    assert.deepEqual(await bodies(), ["a", "a, deeper", "c", "c, deeper"]);
    await db.close();
  });

  it("insert a row only when its key is free", async () => {
    const { db, bodies } = await open();
    assert.equal(await db.table("notes").insertOrIgnore({ id: 1, body: "first" }), true);
    assert.equal(await db.table("notes").insertOrIgnore({ id: 1, body: "second" }), false);
    assert.deepEqual(await bodies(), ["first"]);
    await db.close();
  });
});
