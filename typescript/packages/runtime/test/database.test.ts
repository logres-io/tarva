import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, fixedClock, TarvaResponse } from "@tarvajs/core";
import {
  DB,
  DB_KEY,
  Database,
  DatabaseManager,
  Migrator,
  OptimisticLock,
  OptimisticLockException,
  Schema,
  defineFactory,
  defineModel,
  defineQueries,
  parseNamedSql,
  sqlQuery,
  translatePlaceholders,
} from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";
import { TestClient } from "@tarvajs/testing";

interface Author {
  [key: string]: unknown;
  readonly id: number;
  readonly name: string;
  readonly email: string;
  readonly version: number;
  readonly created_at: string | null;
  readonly updated_at: string | null;
  readonly deleted_at: string | null;
}

interface Post {
  [key: string]: unknown;
  readonly id: number;
  readonly author_id: number;
  readonly title: string;
  readonly views: number;
}

describe("@tarvajs/database dual-target SQL, Models, Optimistic Locking, and Typed SQL", () => {
  it("selects the native runtime SQLite driver and runs forward-only migrations", async () => {
    const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
    const db = await openSqlite(":memory:");
    try {
      assert.equal(db.primary.engine, isBun ? "bun:sqlite" : "node:sqlite");
      assert.equal(db.dialect, "sqlite");

      const migrator = new Migrator(db, [
        {
          id: "001_create_authors",
          async up(schema) {
            await schema.create("authors", (t) => {
              t.id();
              t.string("name");
              t.string("email").unique();
              t.version();
              t.timestamps();
              t.softDeletes();
            });
          },
        },
        {
          id: "002_create_posts",
          async up(schema) {
            await schema.create("posts", (t) => {
              t.id();
              t.integer("author_id").references("authors", "id", "CASCADE").index();
              t.string("title");
              t.integer("views").default(0);
            });
          },
        },
      ]);

      const migClock = fixedClock("2026-12-16T08:00:00.000Z");
      const ran1 = await migrator.migrate(migClock);
      assert.deepEqual(ran1, ["001_create_authors", "002_create_posts"]);
      const migRow = await db.table("tarva_migrations").where("id", "001_create_authors").first();
      assert.equal(migRow?.["applied_at"], "2026-12-16T08:00:00.000Z");
      const ran2 = await migrator.migrate(migClock);
      assert.deepEqual(ran2, []);
      assert.equal(await new Schema(db).hasTable("authors"), true);
      assert.equal(await new Schema(db).hasTable("missing_table"), false);
    } finally {
      await db.close();
    }
  });

  it("supports transactions, nested savepoints, afterCommit, named connections, and read replicas", async () => {
    const primary = await openSqlite(":memory:");
    const analytics = await openSqlite(":memory:");
    try {
      await new Schema(primary).create("items", (t) => {
        t.id();
        t.string("name");
      });
      await new Schema(analytics).create("events", (t) => {
        t.id();
        t.string("kind");
      });

      const mgr = new DatabaseManager(primary, "default").add("analytics", analytics);
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withServices(DB_KEY, () => mgr)
        .build();

      await app.call(async () => {
        const hooks: string[] = [];

        await DB.transaction(async () => {
          await DB.table("items").insert({ name: "outer" });
          await DB.afterCommit(() => {
            hooks.push("committed");
          });

          // Inner savepoint fails and rolls back only the inner write
          await assert.rejects(
            DB.transaction(async () => {
              await DB.table("items").insert({ name: "rolled-back-inner" });
              throw new Error("boom");
            }),
            /boom/,
          );

          // Hooks have NOT run yet before outer commit
          assert.deepEqual(hooks, []);
        });

        assert.deepEqual(hooks, ["committed"]);
        const names = await DB.table("items").orderBy("id", "asc").pluck("name");
        assert.deepEqual(names, ["outer"]);

        // Switch named connection via AsyncLocalStorage
        await DB.using("analytics", async () => {
          await DB.table("events").insert({ kind: "signup" });
          assert.equal(await DB.table("events").count(), 1);
        });
        assert.equal(await DB.table("items").count(), 1);
      });

      // Read/write replica separation
      const replica = await openSqlite(":memory:");
      try {
        await new Schema(replica).create("items", (t) => {
          t.id();
          t.string("name");
        });
        await replica.table("items").insert({ name: "from-replica" });
        const split = new Database({ primary: primary.primary, readReplica: replica.primary });
        const readRows = await split.table("items").pluck("name");
        assert.deepEqual(readRows, ["from-replica"]);
        // Inside a transaction, reads stick to primary
        await split.transaction(async () => {
          const txRows = await split.table("items").pluck("name");
          assert.deepEqual(txRows, ["outer"]);
        });
      } finally {
        await replica.close();
      }
    } finally {
      await primary.close();
      await analytics.close();
    }
  });

  it("supports models with automated optimistic locking (409/412), retries, soft deletes, eager relations, and factories", async () => {
    const db = await openSqlite(":memory:");
    const clock = fixedClock("2026-12-14T10:00:00.000Z");
    try {
      const schema = new Schema(db);
      await schema.create("authors", (t) => {
        t.id();
        t.string("name");
        t.string("email").unique();
        t.version();
        t.timestamps();
        t.softDeletes();
      });
      await schema.create("posts", (t) => {
        t.id();
        t.integer("author_id").references("authors", "id", "CASCADE");
        t.string("title");
        t.integer("views").default(0);
      });

      const Posts = defineModel<Post>({
        table: "posts",
        relations: {
          author: { kind: "belongsTo", target: () => Authors, foreignKey: "author_id" },
        },
      });
      const Authors = defineModel<Author>({
        table: "authors",
        versionColumn: "version",
        softDeletes: true,
        timestamps: true,
        relations: {
          posts: { kind: "hasMany", target: () => Posts, foreignKey: "author_id" },
        },
      });

      const AuthorFactory = defineFactory(Authors, (seq) => ({
        name: `Author ${seq}`,
        email: `author${seq}@tarva.dev`,
      }));

      const mgr = new DatabaseManager(db);
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withClock(clock)
        .withServices(DB_KEY, () => mgr)
        .withRouting((r) => {
          r.get("/api/authors/{id}", async (req) => {
            const author = await Authors.findOrFail(Number(req.param("id")));
            return OptimisticLock.withEtag(TarvaResponse.json(author), author.version);
          });
          r.patch("/api/authors/{id}", async (req) => {
            const author = await Authors.findOrFail(Number(req.param("id")));
            OptimisticLock.checkIfMatch(req, author.version);
            const body = req.json<{ name: string; version?: number }>();
            const stale =
              body.version !== undefined ? { ...author, version: body.version } : author;
            const updated = await Authors.update(stale, { name: body.name });
            return OptimisticLock.withEtag(TarvaResponse.json(updated), updated.version);
          });
        })
        .build();

      await app.call(async () => {
        const [a1, a2] = await AuthorFactory.count(2).createMany();
        assert.equal(a1!.version, 1);
        assert.equal(a1!.created_at, "2026-12-14T10:00:00.000Z");

        // Update succeeds and bumps version to 2
        const updated = await Authors.update(a1!, { name: "Ada Lovelace" });
        assert.equal(updated.version, 2);
        assert.equal(updated.name, "Ada Lovelace");

        // Stale update throws OptimisticLockException (HTTP 409)
        await assert.rejects(
          Authors.update(a1!, { name: "Stale Write" }),
          (err: unknown) =>
            err instanceof OptimisticLockException &&
            err.status === 409 &&
            err.expectedVersion === 1,
        );

        // updateWithRetry automatically handles concurrent bump
        let injectedConflict = false;
        const retried = await Authors.updateWithRetry(a1!.id, async (curr) => {
          if (!injectedConflict) {
            injectedConflict = true;
            await Authors.update(curr, { name: "Concurrent Writer" });
          }
          return { name: `${curr.name} + Retried` };
        });
        assert.equal(retried.version, 4);
        assert.equal(retried.name, "Concurrent Writer + Retried");

        // Eager loading prevents N+1 (1 query for authors + 1 query for posts)
        await Posts.create({ author_id: a1!.id, title: "Notes on the Engine", views: 100 });
        await Posts.create({ author_id: a1!.id, title: "Bernoulli Numbers", views: 250 });
        await Posts.create({ author_id: a2!.id, title: "Second Author Post", views: 50 });

        let queryCount = 0;
        db.onQuery(() => queryCount++);
        const allAuthors = await Authors.all();
        const withPosts = await Authors.load(allAuthors, ["posts"]);
        db.onQuery(undefined);
        assert.equal(queryCount, 2);
        assert.equal((withPosts[0]!["posts"] as Post[]).length, 2);
        assert.equal((withPosts[1]!["posts"] as Post[]).length, 1);

        // Soft delete + restore
        assert.equal(await Authors.delete(a2!), true);
        assert.equal(await Authors.find(a2!.id), undefined);
        assert.equal((await Authors.onlyTrashed().get()).length, 1);
        assert.equal(await Authors.restore(a2!.id), true);
        assert.ok(await Authors.find(a2!.id));
      });

      // HTTP ETag / If-Match (412) & OptimisticLockException (409)
      const client = TestClient.of(app);
      const getRes = await client.get("/api/authors/1");
      getRes.assertOk().assertHeader("ETag", '"v4"');

      const mismatch = await client
        .withHeader("If-Match", '"v2"')
        .patchJson("/api/authors/1", { name: "Wrong ETag" });
      mismatch.assertStatus(412);

      const conflict = await client
        .withHeader("If-Match", '"v4"')
        .patchJson("/api/authors/1", { name: "Stale Version", version: 1 });
      conflict.assertStatus(409);

      const okPatch = await client
        .withHeader("If-Match", '"v4"')
        .patchJson("/api/authors/1", { name: "Clean Update" });
      okPatch.assertOk().assertHeader("ETag", '"v5"');
    } finally {
      await db.close();
    }
  });

  it("supports typed SQL queries with :param parsing, IN (:ids), ::cast safety, and keyset pagination", async () => {
    // Parser edge cases: literals, comments, PostgreSQL ::cast
    const parsed = parseNamedSql(`
      SELECT id, ':not_a_param' AS literal, created_at::timestamptz
      -- ignore :commented
      /* ignore :block_comment */
      FROM posts
      WHERE id IN (:ids) AND views >= :minViews
    `);
    assert.deepEqual(parsed.paramNames, ["ids", "minViews"]);
    assert.equal(
      translatePlaceholders("postgres", "SELECT 'a?b', id FROM t WHERE a = ? AND b = ?"),
      "SELECT 'a?b', id FROM t WHERE a = $1 AND b = $2",
    );

    const db = await openSqlite(":memory:");
    try {
      await new Schema(db).create("posts", (t) => {
        t.id();
        t.string("title");
        t.integer("views");
      });
      for (let i = 1; i <= 5; i++) {
        await db.table("posts").insert({ title: `Post ${i}`, views: i * 10 });
      }

      const PostQueries = defineQueries({
        byIdsAndMinViews: sqlQuery.select<{ ids: readonly number[]; minViews: number }, Post>(
          "SELECT id, title, views FROM posts WHERE id IN (:ids) AND views >= :minViews ORDER BY id ASC",
        ),
        bumpViews: sqlQuery.execute<{ id: number; delta: number }>(
          "UPDATE posts SET views = views + :delta WHERE id = :id",
        ),
      });

      const found = await PostQueries.byIdsAndMinViews({ ids: [1, 3, 5], minViews: 25 }, db);
      assert.deepEqual(
        found.map((p) => p.title),
        ["Post 3", "Post 5"],
      );

      await PostQueries.bumpViews({ id: 3, delta: 70 }, db);
      const after = await db.table<Post>("posts").where("id", 3).firstOrFail();
      assert.equal(after.views, 100);

      // Empty IN array rejected cleanly
      await assert.rejects(
        PostQueries.byIdsAndMinViews({ ids: [], minViews: 0 }, db),
        /cannot be empty/,
      );

      // Keyset cursor pagination + offset pagination
      const page1 = await db.table<Post>("posts").cursorPaginate(2, null, "id", "asc");
      assert.equal(page1.data.length, 2);
      assert.equal(page1.hasMore, true);
      assert.ok(page1.nextCursor);

      const page2 = await db.table<Post>("posts").cursorPaginate(2, page1.nextCursor, "id", "asc");
      assert.deepEqual(
        page2.data.map((p) => p.id),
        [3, 4],
      );
      assert.equal(page2.hasMore, true);

      const page3 = await db.table<Post>("posts").cursorPaginate(2, page2.nextCursor, "id", "asc");
      assert.deepEqual(
        page3.data.map((p) => p.id),
        [5],
      );
      assert.equal(page3.hasMore, false);
      assert.equal(page3.nextCursor, null);

      const offsetPage = await db.table<Post>("posts").orderBy("id", "asc").paginate(2, 2);
      assert.equal(offsetPage.total, 5);
      assert.equal(offsetPage.lastPage, 3);
      assert.equal(offsetPage.from, 3);
      assert.equal(offsetPage.to, 4);
    } finally {
      await db.close();
    }
  });
});
