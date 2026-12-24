import assert from "node:assert/strict";
import { after, before, describe, it } from "node:test";
import type { Database } from "@tarvajs/database";
import { openDatabase } from "@tarvajs/runtime";
import {
  DatabaseBatchRepository,
  DatabaseCacheStore,
  DatabaseRateLimitStore,
  TooManyAttemptsException,
} from "@tarvajs/async";

// Several servers using one database at the same moment: each has its own connections and stores,
// as separate processes do. Runs when a URL is set, to a database that the test may change.
const urls: Record<string, string | undefined> = {
  PostgreSQL: process.env["TARVA_TEST_POSTGRES_URL"],
  MySQL: process.env["TARVA_TEST_MYSQL_URL"],
};
const SERVERS = 8;
const ROUNDS = 25;
const TABLES = ["conc_cache", "conc_locks", "conc_semaphores", "conc_limits", "conc_batches"];

for (const [name, url] of Object.entries(urls)) {
  describe(`@tarvajs/async — several servers on ${name}`, { skip: url ? false : "no URL set" }, () => {
    let servers: { db: Database; cache: DatabaseCacheStore; limits: DatabaseRateLimitStore; batches: DatabaseBatchRepository }[] = [];

    before(async () => {
      for (let i = 0; i < SERVERS; i++) {
        const db = await openDatabase(url!, { maxConnections: 2 });
        servers.push({
          db,
          cache: new DatabaseCacheStore(db, "conc_cache", "conc_locks", "conc_semaphores"),
          limits: new DatabaseRateLimitStore(db, "conc_limits"),
          batches: new DatabaseBatchRepository(db, "conc_batches"),
        });
      }
      const { db, cache, limits, batches } = servers[0]!;
      for (const table of TABLES) await db.execute(`DROP TABLE IF EXISTS ${table}`);
      await cache.ensureTables();
      await limits.ensureTable();
      await batches.ensureTable();
    });

    after(async () => {
      for (const table of TABLES) await servers[0]?.db.execute(`DROP TABLE IF EXISTS ${table}`);
      for (const { db } of servers) await db.close();
      servers = [];
    });

    const together = <T>(work: (server: (typeof servers)[number], index: number) => Promise<T>) =>
      Promise.all(servers.map(work));

    it("gives a lock to one server, also when the last one expired", async () => {
      for (let round = 0; round < ROUNDS; round++) {
        const key = `lock-${round}`;
        if (round % 2) {
          await servers[0]!.db.table("conc_locks").insert({ key, owner: "gone", expires_at: 1 });
        }
        const locks = await together(({ cache }) => cache.acquireLock(key, 60));
        const held = locks.filter((lock) => lock !== undefined);
        assert.equal(held.length, 1, key);
        assert.equal(await held[0]!.release(), true);
        assert.ok(await servers[1]!.cache.acquireLock(key, 60), "free again");
      }
    });

    it("adds a key once, also when the last value expired", async () => {
      for (let round = 0; round < ROUNDS; round++) {
        const key = `add-${round}`;
        if (round % 2) {
          await servers[0]!.db.table("conc_cache").insert({ key, value: '"old"', expires_at: 1 });
        }
        const added = await together(({ cache }, i) => cache.add(key, i, 60));
        assert.equal(added.filter(Boolean).length, 1, key);
        assert.equal(await servers[0]!.cache.get(key), added.indexOf(true));
      }
    });

    it("keeps one of the values put at the same moment", async () => {
      for (let round = 0; round < ROUNDS; round++) {
        await together(({ cache }, i) => cache.put(`put-${round}`, i, 60));
        assert.equal(typeof (await servers[0]!.cache.get(`put-${round}`)), "number");
      }
    });

    it("counts every increment", async () => {
      for (let round = 0; round < ROUNDS; round++) {
        const key = `count-${round}`;
        if (round % 2) {
          await servers[0]!.db.table("conc_cache").insert({ key, value: "99", expires_at: 1 });
        }
        const seen = await together(async ({ cache }) => [
          await cache.increment(key, 1, 60),
          await cache.increment(key, 1, 60),
        ]);
        assert.deepEqual(
          seen.flat().sort((a, b) => a - b),
          Array.from({ length: SERVERS * 2 }, (_, i) => i + 1),
        );
      }
    });

    it("never gives out more permits than a semaphore has", async () => {
      for (let round = 0; round < ROUNDS; round++) {
        const permits = await together(({ cache }) => cache.acquireSemaphore(`sem-${round}`, 3, 60));
        const held = permits.filter((permit) => permit !== undefined);
        assert.equal(held.length, 3);
        assert.equal(await held[0]!.release(), true);
        const next = await together(({ cache }) => cache.acquireSemaphore(`sem-${round}`, 3, 60));
        assert.equal(next.filter((permit) => permit !== undefined).length, 1);
      }
    });

    it("allows as many attempts as the rate limit", async () => {
      for (let round = 0; round < ROUNDS; round++) {
        const allowed = await together(async ({ limits }) => {
          try {
            await limits.attempt(`limit-${round}`, 3, 60);
            return true;
          } catch (error) {
            assert.ok(error instanceof TooManyAttemptsException, String(error));
            return false;
          }
        });
        assert.equal(allowed.filter(Boolean).length, 3);
      }
    });

    it("counts every finished job of a batch, and finishes it once", async () => {
      const at = "2026-07-01T12:30:45.678Z";
      for (let round = 0; round < ROUNDS; round++) {
        const id = `batch-${round}`;
        await servers[0]!.batches.store({
          id,
          name: "",
          totalJobs: SERVERS,
          pendingJobs: SERVERS,
          failedJobs: 0,
          failedJobIds: [],
          allowFailures: true,
          createdAt: at,
        });
        const results = await together(({ batches }, i) =>
          i % 2 ? batches.recordFailure(id, `job-${i}`, at) : batches.decrementPending(id, at),
        );
        assert.equal(results.filter((batch) => batch!.finished()).length, 1);
        const batch = (await servers[0]!.batches.find(id))!;
        assert.deepEqual([batch.pendingJobs, batch.failedJobs, batch.failedJobIds.length], [0, 4, 4]);
      }
    });
  });
}
