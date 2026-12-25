import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { openDatabase } from "@tarvajs/runtime";
import {
  DatabaseApplicationIdentityStore,
  DatabasePassportStore,
  DatabasePasswordTokenStore,
  DatabaseSessionStore,
  type ApplicationIdentityRecord,
} from "@tarvajs/security";

// PostgreSQL and MySQL run when their URL is set, to an empty database that the test may fill.
const urls: Record<string, string | undefined> = {
  SQLite: "sqlite::memory:",
  PostgreSQL: process.env["TARVA_TEST_POSTGRES_URL"],
  MySQL: process.env["TARVA_TEST_MYSQL_URL"],
};

for (const [name, url] of Object.entries(urls)) {
  describe(`@tarvajs/security — database stores on ${name}`, { skip: url ? false : "no URL set" }, () => {
    it("creates its tables and keeps an application identity", async () => {
      const db = await openDatabase(url!);
      try {
        await new DatabaseSessionStore(db).ensureTable();
        await new DatabasePasswordTokenStore(db).ensureTable();
        await new DatabasePassportStore(db).ensureTables();
        const identities = new DatabaseApplicationIdentityStore(db);
        await identities.ensureTable();
        const record: ApplicationIdentityRecord = {
          id: "i1",
          clientId: "c1",
          name: "app",
          tenantId: null,
          owner: null,
          scopes: ["read"],
          primarySecretHash: "h",
          secondarySecretHash: null,
          secondaryExpiresAt: null,
          revokedAt: null,
          createdAt: "2026-07-01T12:30:45.678Z",
        };
        await identities.save(record);
        assert.deepEqual(await identities.findByClientId("c1"), record);
      } finally {
        await db.close();
      }
    });

    it("renews a session without changing its data", async () => {
      const db = await openDatabase(url!);
      try {
        const sessions = new DatabaseSessionStore(db);
        await sessions.ensureTable();
        const data = { values: { name: "Ada" }, flash: {}, csrfToken: "t" };
        await sessions.write("s1", data, 100);
        assert.equal(await sessions.touch("s1", 5000), true);
        // Twice in one second: MySQL reports that no row changed.
        assert.equal(await sessions.touch("s1", 5000), true);
        assert.deepEqual(await sessions.read("s1"), data);
        const row = await db.table("tarva_sessions").where("id", "s1").first();
        assert.ok(Number(row?.["expires_at"]) > Date.now() / 1000 + 4000);
        assert.equal(await sessions.touch("missing", 5000), false);
      } finally {
        await db.close();
      }
    });
  });
}
