import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { defineModel, Migrator, type Database, type SqlRow } from "@tarvajs/database";
import { openDatabase } from "@tarvajs/runtime";
import {
  DatabaseBatchRepository,
  DatabaseCacheStore,
  DatabaseFeatureStore,
  DatabaseNotificationChannel,
  DatabaseQueueDriver,
  DatabaseWorkflowStore,
  QueueManager,
  WorkflowEngine,
} from "@tarvajs/async";

// The same checks on each database. PostgreSQL and MySQL run when their URL is set, to an empty
// database that the test may fill and clear.
const urls: Record<string, string | undefined> = {
  SQLite: "sqlite::memory:",
  PostgreSQL: process.env["TARVA_TEST_POSTGRES_URL"],
  MySQL: process.env["TARVA_TEST_MYSQL_URL"],
};

const TABLES = [
  "live_posts",
  "tarva_migrations",
  "tarva_jobs",
  "tarva_failed_jobs",
  "tarva_job_batches",
  "tarva_notifications",
  "tarva_features",
  "tarva_workflows",
  "tarva_cache",
];

const AT = "2026-07-01T12:30:45.678Z";

interface Post extends SqlRow {
  id: number;
  title: string;
  published_at: Date;
  created_at: unknown;
  updated_at: unknown;
  deleted_at: unknown;
}

const iso = (value: unknown) => new Date(value as string | Date).toISOString();

for (const [name, url] of Object.entries(urls)) {
  describe(`@tarvajs/async — database stores on ${name}`, { skip: url ? false : "no URL set" }, () => {
    const withDb = async (body: (db: Database) => Promise<void>) => {
      const db = await openDatabase(url!);
      const clear = async () => {
        for (const table of TABLES) await db.execute(`DROP TABLE IF EXISTS ${table}`);
      };
      try {
        await clear();
        await body(db);
        await clear();
      } finally {
        await db.close();
      }
    };

    it("migrates, and keeps the dates of models", () =>
      withDb(async (db) => {
        const migrator = new Migrator(db, [
          {
            id: "1_posts",
            up: (schema) =>
              schema.create("live_posts", (t) => {
                t.id();
                t.string("title");
                t.timestamp("published_at");
                t.timestamps();
                t.softDeletes();
              }),
          },
        ]);
        assert.deepEqual(await migrator.migrate(), ["1_posts"]);
        const posts = defineModel<Post>({
          table: "live_posts",
          timestamps: true,
          softDeletes: true,
          casts: { published_at: "date" },
        });
        const before = Date.now();
        const post = await posts.create({ title: AT, published_at: new Date(AT) }, db);
        assert.equal(post.title, AT, "text that looks like a date stays as it is");
        assert.equal(post.published_at.toISOString(), AT);
        assert.ok(Math.abs(new Date(iso(post.created_at)).getTime() - before) < 60_000);
        const updated = await posts.update(post, { title: "new" }, db);
        assert.equal(updated.published_at.toISOString(), AT);
        await posts.upsert({ id: post.id, title: "newer", published_at: new Date(AT) }, ["id"], undefined, db);
        assert.equal(await posts.delete(post, db), true);
        assert.equal(await posts.find(post.id, db), undefined);
        assert.equal(await posts.restore(post.id, db), true);
        assert.equal((await posts.findOrFail(post.id, db)).title, "newer");
      }));

    it("reads every row once when paging by a time with microseconds", () =>
      withDb(async (db) => {
        const [type, second] = { sqlite: ["TEXT", ""], mysql: ["DATETIME(6)", ""], postgres: ["TIMESTAMPTZ", "+00"] }[db.dialect]!;
        await db.execute(`CREATE TABLE live_posts (id INTEGER PRIMARY KEY, title VARCHAR(20), published_at ${type})`);
        const ids = Array.from({ length: 25 }, (_, i) => i + 1);
        for (const id of ids) {
          // 100 microseconds apart, so ten rows share each millisecond; no parameter, as postgres.js would round it
          const at = `2026-07-01 12:30:45.${String(id * 100).padStart(6, "0")}${second}`;
          await db.execute(`INSERT INTO live_posts (id, title, published_at) VALUES (${id}, 't', '${at}')`);
        }
        const posts = defineModel<Post>({ table: "live_posts", casts: { published_at: "date" } });
        for (const query of [() => db.table<Post>("live_posts"), () => posts.query(db)]) {
          for (const direction of ["asc", "desc"] as const) {
            const seen: number[] = [];
            let cursor: string | null = null;
            do {
              const page = await query().cursorPaginate(4, cursor, "published_at", direction);
              seen.push(...page.data.map((row) => row.id));
              assert.deepEqual(Object.keys(page.data[0]!).sort(), ["id", "published_at", "title"]);
              cursor = page.nextCursor;
            } while (cursor && seen.length < 100);
            assert.deepEqual(seen, direction === "asc" ? ids : [...ids].reverse());
          }
          const chunks: number[] = [];
          await query().chunkById(4, (rows) => {
            chunks.push(...rows.map((row) => row.id));
            return chunks.length < 100;
          }, "live_posts.published_at");
          assert.deepEqual(chunks, ids);
        }
        // a cursor made by an earlier version
        const old = Buffer.from(JSON.stringify({ v: 20 })).toString("base64url");
        assert.equal((await db.table<Post>("live_posts").cursorPaginate(9, old)).data.length, 5);
      }));

    it("stores failed jobs, batches, notifications, feature flags and cache entries", () =>
      withDb(async (db) => {
        const queue = new DatabaseQueueDriver(db);
        await queue.ensureTables();
        await queue.recordFailure({ id: "f1", queue: "q", jobName: "job", payload: { a: 1 }, error: "no", failedAt: AT });
        assert.equal((await queue.failedJobs())[0]!.failedAt, AT);
        const large = "x".repeat(100_000); // more than MySQL's TEXT holds
        await new QueueManager(queue).dispatch({ name: "large", handle: () => {} }, large);
        const job = (await queue.pop("default", Date.now() + 1000))!;
        await queue.fail(job, { id: "f2", queue: "q", jobName: "large", payload: large, error: "no", failedAt: AT, job });
        assert.equal(await queue.retryFailed("f2"), true);
        assert.equal((await queue.pop("q", Date.now() + 1000))!.payload, large);

        const batches = new DatabaseBatchRepository(db);
        await batches.ensureTable();
        await batches.store({
          id: "b1",
          name: "batch",
          totalJobs: 2,
          pendingJobs: 2,
          failedJobs: 0,
          failedJobIds: [],
          allowFailures: true,
          createdAt: AT,
        });
        await batches.decrementPending("b1", AT);
        await batches.recordFailure("b1", "j", AT);
        const batch = (await batches.find("b1"))!;
        assert.deepEqual([batch.createdAt, batch.finishedAt, batch.pendingJobs], [AT, AT, 0]);
        await batches.cancel("b1", AT);
        assert.equal((await batches.find("b1"))!.cancelledAt, AT);

        const notifications = new DatabaseNotificationChannel(db);
        await notifications.ensureTable();
        await notifications.send({ id: 1 }, { type: "paid", via: () => ["database"], toDatabase: () => ({ a: 1 }) });

        const features = new DatabaseFeatureStore(db);
        await features.ensureTable();
        await features.set("beta", "user:1", true);
        assert.equal(await features.get("beta", "user:1"), true);

        const cache = new DatabaseCacheStore(db);
        await cache.ensureTables();
        await cache.put("key", { a: 1 }, 60);
        assert.deepEqual(await cache.get("key"), { a: 1 });
      }));

    it("resumes workflows", () =>
      withDb(async (db) => {
        const store = new DatabaseWorkflowStore(db);
        await store.ensureTable();
        const engine = new WorkflowEngine(store);
        const { id } = await engine.run("flow", 1, async (ctx, n: number) => n + (await ctx.awaitSignal<number>("n")));
        assert.equal((await engine.signal(id, "n", 2)).output, 3);
        assert.equal(await store.save((await store.load(id))!), false);
      }));
  });
}
