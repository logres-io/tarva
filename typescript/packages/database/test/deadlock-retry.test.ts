import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Database, type SqlDriver } from "@tarvajs/database";

/** A database whose first `failures` statements end in a deadlock. */
function failing(failures: number, error: object = { errno: 1213, code: "ER_LOCK_DEADLOCK" }) {
  const state = { runs: 0 };
  const execute = async () => {
    if (++state.runs <= failures) throw Object.assign(new Error("failed"), error);
    return { affectedRows: 1 };
  };
  const nothing = async () => {};
  const db = new Database({
    engine: "fake",
    dialect: "mysql",
    query: async () => [],
    execute,
    close: nothing,
    beginTransaction: async () => ({
      dialect: "mysql",
      query: async () => [],
      execute,
      commit: nothing,
      rollback: nothing,
      savepoint: nothing,
      releaseSavepoint: nothing,
      rollbackToSavepoint: nothing,
    }),
  } satisfies SqlDriver);
  return { db, state };
}

describe("a deadlock in a single statement", () => {
  it("runs the change again, up to 5 times", async () => {
    const once = failing(3);
    assert.equal((await once.db.execute("DELETE FROM cache WHERE expires_at <= ?", [5])).affectedRows, 1);
    assert.equal(once.state.runs, 4);
    const always = failing(100, { code: "40P01" });
    await assert.rejects(always.db.execute("UPDATE jobs SET attempts = 1"));
    assert.equal(always.state.runs, 5);
  });

  it("does not run it again in a transaction, for other statements or for other errors", async () => {
    const tx = failing(1);
    await assert.rejects(tx.db.transaction(() => tx.db.execute("DELETE FROM cache")));
    const call = failing(1);
    await assert.rejects(call.db.execute("CALL settle_accounts()"));
    const lost = failing(1, { code: "ECONNRESET" });
    await assert.rejects(lost.db.execute("INSERT INTO orders (id) VALUES (1)"));
    assert.deepEqual([tx.state.runs, call.state.runs, lost.state.runs], [1, 1, 1]);
  });
});
