import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Env,
  HttpException,
  TarvaRequest,
  TarvaResponse,
} from "@tarvajs/core";
import {
  DB,
  DB_KEY,
  Database,
  DatabaseManager,
  OptimisticLock,
  Schema,
  defineModel,
  isTransientTransactionError,
  stickyMiddleware,
  translatePlaceholders,
  withStickyScope,
  type ColumnCipher,
  type SqlRow,
} from "@tarvajs/database";
import { createMockDriver, openTestSqlite } from "./_sqlite-helper.ts";

describe("1. Read/Write Stickiness (DB_STICKY) & Deadlock Retry", () => {
  it("routes reads to primary after a write inside withStickyScope and isolates concurrent scopes", async () => {
    const primary = createMockDriver("postgres", {
      onQuery: () => [{ source: "primary" }],
    });
    const replica = createMockDriver("postgres", {
      onQuery: () => [{ source: "replica" }],
    });
    const db = new Database({
      primary: primary.driver,
      readReplica: replica.driver,
      sticky: true,
    });

    // Outside sticky scope: reads always go to replica even after a write
    assert.deepEqual(await db.query("SELECT 1"), [{ source: "replica" }]);
    await db.execute("INSERT INTO t VALUES (1)");
    assert.deepEqual(await db.query("SELECT 2"), [{ source: "replica" }]);

    // Inside sticky scope: read before write -> replica, read after write -> primary
    await withStickyScope(async () => {
      assert.deepEqual(await db.query("SELECT 'before'"), [{ source: "replica" }]);
      await db.execute("UPDATE t SET a = 1");
      assert.deepEqual(await db.query("SELECT 'after'"), [{ source: "primary" }]);
    });

    // After exiting sticky scope: back to replica
    assert.deepEqual(await db.query("SELECT 'outside'"), [{ source: "replica" }]);

    // Concurrent scopes remain completely isolated
    const [resA, resB] = await Promise.all([
      withStickyScope(async () => {
        await db.execute("INSERT INTO t VALUES (2)");
        await new Promise((r) => setTimeout(r, 10));
        return db.query("SELECT 'scopeA'");
      }),
      withStickyScope(async () => {
        await new Promise((r) => setTimeout(r, 5));
        return db.query("SELECT 'scopeB'");
      }),
    ]);
    assert.deepEqual(resA, [{ source: "primary" }]);
    assert.deepEqual(resB, [{ source: "replica" }]);

    // Starting a transaction inside a sticky scope also pins subsequent reads to primary
    await withStickyScope(async () => {
      await db.transaction(async () => {
        await db.query("SELECT 'in_tx'");
      });
      assert.deepEqual(await db.query("SELECT 'post_tx'"), [{ source: "primary" }]);
    });
  });

  it("respects sticky: false on Database even inside a sticky scope", async () => {
    const primary = createMockDriver("postgres", { onQuery: () => [{ source: "primary" }] });
    const replica = createMockDriver("postgres", { onQuery: () => [{ source: "replica" }] });
    const db = new Database({
      primary: primary.driver,
      readReplica: replica.driver,
      sticky: false,
    });

    await withStickyScope(async () => {
      await db.execute("INSERT INTO t VALUES (1)");
      assert.deepEqual(await db.query("SELECT 1"), [{ source: "replica" }]);
    });
  });

  it("stickyMiddleware binds per-request stickiness in Tarva HTTP middleware pipeline", async () => {
    const primary = createMockDriver("postgres", { onQuery: () => [{ source: "primary" }] });
    const replica = createMockDriver("postgres", { onQuery: () => [{ source: "replica" }] });
    const db = new Database({ primary: primary.driver, readReplica: replica.driver });

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withServices(DB_KEY, () => new DatabaseManager(db))
      .withMiddleware((mw) => {
        mw.append(stickyMiddleware());
      })
      .withRouting((r) => {
        r.get("/read-only", async () => {
          const rows = await DB.query("SELECT 1");
          return TarvaResponse.json({ source: rows[0]?.["source"] });
        });
        r.post("/write-then-read", async () => {
          const before = await DB.query("SELECT 'before'");
          await DB.execute("INSERT INTO items VALUES (1)");
          const after = await DB.query("SELECT 'after'");
          return TarvaResponse.json({
            before: before[0]?.["source"],
            after: after[0]?.["source"],
          });
        });
      })
      .build();

    const r1 = await app.handle(TarvaRequest.of("GET", "/read-only"));
    assert.deepEqual(JSON.parse(await r1.bodyText()), { source: "replica" });

    const r2 = await app.handle(TarvaRequest.of("POST", "/write-then-read"));
    assert.deepEqual(JSON.parse(await r2.bodyText()), { before: "replica", after: "primary" });

    // Next request starts fresh on replica
    const r3 = await app.handle(TarvaRequest.of("GET", "/read-only"));
    assert.deepEqual(JSON.parse(await r3.bodyText()), { source: "replica" });

    // stickyMiddleware(false) acts as a pass-through
    const disabledMw = stickyMiddleware(false);
    const passRes = await disabledMw(TarvaRequest.of("POST", "/noop"), async () => {
      await db.execute("INSERT INTO items VALUES (2)");
      const rows = await db.query("SELECT 1");
      return TarvaResponse.json({ source: rows[0]?.["source"] });
    });
    assert.deepEqual(JSON.parse(await passRes.bodyText()), { source: "replica" });
  });

  it("transactionWithAttempts retries transient serialization, deadlock, and SQLite busy errors", async () => {
    const db = await openTestSqlite();
    try {
      await new Schema(db).create("ledger", (t) => {
        t.id();
        t.string("label");
      });

      // Verify classifier across all dialect codes
      assert.equal(isTransientTransactionError(Object.assign(new Error("ser"), { code: "40001" })), true);
      assert.equal(isTransientTransactionError(Object.assign(new Error("dl"), { sqlState: "40P01" })), true);
      assert.equal(isTransientTransactionError(Object.assign(new Error("busy"), { code: "SQLITE_BUSY" })), true);
      assert.equal(isTransientTransactionError(Object.assign(new Error("busy"), { errcode: 5 })), true);
      assert.equal(isTransientTransactionError(Object.assign(new Error("mysql dl"), { errno: 1213 })), true);
      assert.equal(
        isTransientTransactionError(
          new Error("wrapped", { cause: Object.assign(new Error("inner"), { code: "40P01" }) }),
        ),
        true,
      );
      assert.equal(isTransientTransactionError(Object.assign(new Error("unique"), { code: "23505" })), false);

      // Retries 40001, 40P01, SQLITE_BUSY, MySQL 1213 and commits on attempt 5
      const failures = [
        Object.assign(new Error("serialization failure"), { code: "40001" }),
        Object.assign(new Error("deadlock detected"), { code: "40P01" }),
        Object.assign(new Error("database is locked"), { code: "SQLITE_BUSY" }),
        Object.assign(new Error("Deadlock found"), { errno: 1213 }),
      ];
      let attemptCount = 0;
      const retries: Array<{ attempt: number; delayMs: number }> = [];

      const result = await db.transactionWithAttempts(
        5,
        async () => {
          attemptCount++;
          await db.table("ledger").insert({ label: `attempt-${attemptCount}` });
          if (attemptCount <= failures.length) {
            throw failures[attemptCount - 1];
          }
          return "ok";
        },
        {
          baseDelayMs: 1,
          maxDelayMs: 5,
          jitter: 0,
          onRetry: (attempt, _err, delayMs) => retries.push({ attempt, delayMs }),
        },
      );

      assert.equal(result, "ok");
      assert.equal(attemptCount, 5);
      assert.deepEqual(retries, [
        { attempt: 1, delayMs: 1 },
        { attempt: 2, delayMs: 2 },
        { attempt: 3, delayMs: 4 },
        { attempt: 4, delayMs: 5 },
      ]);
      // Rolled back attempts 1-4; only attempt 5 committed
      const rows = await db.table("ledger").get();
      assert.equal(rows.length, 1);
      assert.equal(rows[0]?.["label"], "attempt-5");

      // Non-transient error fails immediately on attempt 1 without retrying
      let nonTransientAttempts = 0;
      await assert.rejects(
        () =>
          db.transactionWithAttempts(
            4,
            async () => {
              nonTransientAttempts++;
              throw Object.assign(new Error("unique violation"), { code: "23505" });
            },
            { baseDelayMs: 0 },
          ),
        /unique violation/,
      );
      assert.equal(nonTransientAttempts, 1);

      // Exhausting maxAttempts rethrows the last transient error
      let exhaustedAttempts = 0;
      await assert.rejects(
        () =>
          db.transactionWithAttempts(
            3,
            async () => {
              exhaustedAttempts++;
              throw Object.assign(new Error("always busy"), { code: "SQLITE_BUSY" });
            },
            { baseDelayMs: 0 },
          ),
        /always busy/,
      );
      assert.equal(exhaustedAttempts, 3);
    } finally {
      await db.close();
    }
  });
});

describe("2. QueryBuilder Parity (JSON, Full-Text, pgvector, insertUsing, limitPer)", () => {
  it("executes whereJsonContains and whereJsonLength on SQLite and generates dialect-accurate SQL for Postgres & MySQL", async () => {
    const db = await openTestSqlite();
    try {
      await new Schema(db).create("articles", (t) => {
        t.id();
        t.string("title");
        t.json("tags");
        t.json("meta");
      });

      await db.table("articles").insert({
        title: "A",
        tags: JSON.stringify(["ts", "sqlite", "tarva"]),
        meta: JSON.stringify({ role: "admin", tier: 2, active: true }),
      });
      await db.table("articles").insert({
        title: "B",
        tags: JSON.stringify(["java"]),
        meta: JSON.stringify({ role: "editor", tier: 1, active: false }),
      });
      await db.table("articles").insert({
        title: "C",
        tags: JSON.stringify([true, 10]),
        meta: JSON.stringify([{ kind: "badge", level: 3 }]),
      });
      await db.table("articles").insert({
        title: "D",
        tags: JSON.stringify([1]),
        meta: JSON.stringify({ role: "guest", tier: 0 }),
      });

      // Primitive string containment
      const tsArticles = await db.table("articles").whereJsonContains("tags", "ts").get();
      assert.deepEqual(
        tsArticles.map((r) => r["title"]),
        ["A"],
      );

      // Multi-element array containment
      const bothTags = await db
        .table("articles")
        .whereJsonContains("tags", ["ts", "tarva"])
        .get();
      assert.deepEqual(
        bothTags.map((r) => r["title"]),
        ["A"],
      );

      // Boolean containment does NOT falsely match integer 1
      const boolRows = await db.table("articles").whereJsonContains("tags", true).get();
      assert.deepEqual(
        boolRows.map((r) => r["title"]),
        ["C"],
      );

      // Object containment
      const adminRows = await db
        .table("articles")
        .whereJsonContains("meta", { role: "admin", tier: 2, active: true })
        .get();
      assert.deepEqual(
        adminRows.map((r) => r["title"]),
        ["A"],
      );

      // Array-of-objects containment
      const badgeRows = await db
        .table("articles")
        .whereJsonContains("meta", { kind: "badge", level: 3 })
        .get();
      assert.deepEqual(
        badgeRows.map((r) => r["title"]),
        ["C"],
      );

      // orWhereJsonContains
      const orRows = await db
        .table("articles")
        .whereJsonContains("tags", "ts")
        .orWhereJsonContains("tags", "java")
        .orderBy("title", "asc")
        .get();
      assert.deepEqual(
        orRows.map((r) => r["title"]),
        ["A", "B"],
      );

      // whereJsonLength with explicit operator and shorthand "="
      const ge2 = await db
        .table("articles")
        .whereJsonLength("tags", ">=", 2)
        .orderBy("title", "asc")
        .get();
      assert.deepEqual(
        ge2.map((r) => r["title"]),
        ["A", "C"],
      );
      const eq3 = await db.table("articles").whereJsonLength("tags", 3).get();
      assert.deepEqual(
        eq3.map((r) => r["title"]),
        ["A"],
      );

      // PostgreSQL dialect SQL
      const pgDb = new Database(createMockDriver("postgres").driver);
      const pgSql = pgDb
        .table("articles")
        .whereJsonContains("tags", ["ts"])
        .whereJsonLength("tags", ">", 1)
        .toSelectSql();
      assert.equal(
        translatePlaceholders("postgres", pgSql.sql),
        'SELECT * FROM "articles" WHERE "tags"::jsonb @> $1::jsonb AND jsonb_array_length("tags"::jsonb) > $2',
      );
      assert.deepEqual(pgSql.params, ['["ts"]', 1]);

      // MySQL dialect SQL
      const myDb = new Database(createMockDriver("mysql").driver);
      const mySql = myDb
        .table("articles")
        .whereJsonContains("tags", ["ts"])
        .whereJsonLength("tags", ">=", 2)
        .toSelectSql();
      assert.equal(
        mySql.sql,
        "SELECT * FROM `articles` WHERE JSON_CONTAINS(`tags`, ?) AND JSON_LENGTH(`tags`) >= ?",
      );
      assert.deepEqual(mySql.params, ['["ts"]', 2]);
    } finally {
      await db.close();
    }
  });

  it("executes whereFullText on SQLite and compiles Postgres & MySQL full-text SQL", async () => {
    const db = await openTestSqlite();
    try {
      await new Schema(db).create("docs", (t) => {
        t.id();
        t.string("title");
        t.text("body");
      });

      await db.table("docs").insert({ title: "Tarva Guide", body: "Fast SQLite and Postgres" });
      await db.table("docs").insert({ title: "Cooking", body: "Sourdough bread recipe" });
      await db.table("docs").insert({ title: "Vector Search", body: "Using TARVA pgvector" });

      const hits = await db
        .table("docs")
        .whereFullText(["title", "body"], "tarva")
        .orderBy("id", "asc")
        .get();
      assert.deepEqual(
        hits.map((r) => r["title"]),
        ["Tarva Guide", "Vector Search"],
      );

      // Postgres dialect
      const pgDb = new Database(createMockDriver("postgres").driver);
      const pgFt = pgDb
        .table("docs")
        .whereFullText(["title", "body"], "vector search", { language: "simple" })
        .toSelectSql();
      assert.equal(
        translatePlaceholders("postgres", pgFt.sql),
        `SELECT * FROM "docs" WHERE to_tsvector('simple', COALESCE("title", '') || ' ' || COALESCE("body", '')) @@ plainto_tsquery('simple', $1)`,
      );
      assert.deepEqual(pgFt.params, ["vector search"]);

      // MySQL dialect (natural and boolean modes)
      const myDb = new Database(createMockDriver("mysql").driver);
      const myNat = myDb.table("docs").whereFullText(["title", "body"], "tarva").toSelectSql();
      assert.equal(
        myNat.sql,
        "SELECT * FROM `docs` WHERE MATCH (`title`, `body`) AGAINST (? IN NATURAL LANGUAGE MODE)",
      );
      const myBool = myDb
        .table("docs")
        .whereFullText("body", "+tarva -java", { mode: "boolean" })
        .toSelectSql();
      assert.equal(
        myBool.sql,
        "SELECT * FROM `docs` WHERE MATCH (`body`) AGAINST (? IN BOOLEAN MODE)",
      );
    } finally {
      await db.close();
    }
  });

  it("compiles selectVectorDistance and orderByVectorDistance for cosine, l2, and inner_product with correct param ordering", () => {
    const pgDb = new Database(createMockDriver("postgres").driver);

    const cosineQ = pgDb
      .table("embeddings")
      .select("id", "title")
      .selectVectorDistance("vec", [0.1, 0.2, 0.3], "cosine", "cosine_dist")
      .where("tenant_id", 7)
      .orderByVectorDistance("vec", [0.1, 0.2, 0.3], "cosine")
      .limit(5)
      .toSelectSql();
    assert.equal(
      translatePlaceholders("postgres", cosineQ.sql),
      'SELECT "id", "title", "vec" <=> $1::vector AS "cosine_dist" FROM "embeddings" WHERE "tenant_id" = $2 ORDER BY "vec" <=> $3::vector ASC LIMIT 5',
    );
    assert.deepEqual(cosineQ.params, ["[0.1,0.2,0.3]", 7, "[0.1,0.2,0.3]"]);

    const l2Q = pgDb
      .table("embeddings")
      .selectVectorDistance("vec", new Float32Array([1, 2]), "l2", "l2_dist")
      .orderByVectorDistance("vec", [1, 2], "l2", "desc")
      .toSelectSql();
    assert.equal(
      translatePlaceholders("postgres", l2Q.sql),
      'SELECT *, "vec" <-> $1::vector AS "l2_dist" FROM "embeddings" ORDER BY "vec" <-> $2::vector DESC',
    );

    const ipQ = pgDb
      .table("embeddings")
      .selectVectorDistance("vec", [3, 4], "inner_product", "ip_dist")
      .orderByVectorDistance("vec", [3, 4], "inner_product")
      .toSelectSql();
    assert.equal(
      translatePlaceholders("postgres", ipQ.sql),
      'SELECT *, "vec" <#> $1::vector AS "ip_dist" FROM "embeddings" ORDER BY "vec" <#> $2::vector ASC',
    );

    assert.throws(() => pgDb.table("embeddings").orderByVectorDistance("vec", [], "cosine"));
    assert.throws(() =>
      pgDb.table("embeddings").selectVectorDistance("vec", [1, Number.NaN], "cosine", "d"),
    );
  });

  it("executes insertUsing and limitPer on real SQLite", async () => {
    const db = await openTestSqlite();
    try {
      const schema = new Schema(db);
      await schema.create("posts", (t) => {
        t.id();
        t.integer("user_id");
        t.string("title");
        t.integer("score");
        t.integer("published").default(1);
      });
      await schema.create("featured_posts", (t) => {
        t.id();
        t.integer("user_id");
        t.string("title");
      });

      const seed = [
        { user_id: 1, title: "u1-low", score: 10, published: 1 },
        { user_id: 1, title: "u1-mid", score: 50, published: 1 },
        { user_id: 1, title: "u1-top", score: 90, published: 1 },
        { user_id: 1, title: "u1-draft", score: 999, published: 0 },
        { user_id: 2, title: "u2-a", score: 20, published: 1 },
        { user_id: 2, title: "u2-b", score: 80, published: 1 },
        { user_id: 2, title: "u2-c", score: 60, published: 1 },
      ];
      for (const row of seed) {
        await db.table("posts").insert(row);
      }

      // insertUsing
      const insRes = await db
        .table("featured_posts")
        .insertUsing(
          ["user_id", "title"],
          db.table("posts").select("user_id", "title").where("published", 1).where("score", ">=", 60),
        );
      assert.equal(insRes.affectedRows, 3);
      const featured = await db.table("featured_posts").orderBy("title", "asc").get();
      assert.deepEqual(
        featured.map((r) => r["title"]),
        ["u1-top", "u2-b", "u2-c"],
      );

      // limitPer using ROW_NUMBER() OVER (PARTITION BY ... ORDER BY ...)
      const topPerUser = await db
        .table("posts")
        .where("published", 1)
        .limitPer("user_id", 2, "score", "desc")
        .orderBy("user_id", "asc")
        .orderBy("score", "desc")
        .get();
      assert.deepEqual(
        topPerUser.map((r) => r["title"]),
        ["u1-top", "u1-mid", "u2-b", "u2-c"],
      );
      // Internal __tarva_rn column is cleanly stripped from returned objects
      assert.equal("__tarva_rn" in topPerUser[0]!, false);

      // count() on limitPer query
      const topCount = await db
        .table("posts")
        .where("published", 1)
        .limitPer("user_id", 2, "score", "desc")
        .count();
      assert.equal(topCount, 4);

      // SQL contains ROW_NUMBER() OVER (PARTITION BY ... ORDER BY ...)
      const { sql } = db
        .table("posts")
        .limitPer("user_id", 2, "score", "desc")
        .toSelectSql();
      assert.match(sql, /ROW_NUMBER\(\) OVER \(PARTITION BY "user_id" ORDER BY "score" DESC\)/);
    } finally {
      await db.close();
    }
  });
});

describe("3. Model Existence Filters, Nested/Constrained Eager Loading, Casts & OptimisticLock ETag Interop", () => {
  it("supports has, doesntHave, whereHas, whereDoesntHave, whereRelation with SQL EXISTS/COUNT and zero N+1", async () => {
    const db = await openTestSqlite();
    try {
      const schema = new Schema(db);
      await schema.create("users", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("profiles", (t) => {
        t.id();
        t.integer("user_id");
        t.string("bio");
      });
      await schema.create("posts", (t) => {
        t.id();
        t.integer("user_id");
        t.string("title");
        t.integer("published").default(0);
        t.integer("views").default(0);
        t.softDeletes();
      });
      await schema.create("comments", (t) => {
        t.id();
        t.integer("post_id");
        t.string("body");
        t.integer("approved").default(0);
      });
      await schema.create("tags", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("post_tag", (t) => {
        t.integer("post_id");
        t.integer("tag_id");
      });

      interface User extends SqlRow {
        id: number;
        name: string;
      }
      interface Profile extends SqlRow {
        id: number;
        user_id: number;
        bio: string;
      }
      interface Post extends SqlRow {
        id: number;
        user_id: number;
        title: string;
        published: number;
        views: number;
        deleted_at: string | null;
      }
      interface Comment extends SqlRow {
        id: number;
        post_id: number;
        body: string;
        approved: number;
      }
      interface Tag extends SqlRow {
        id: number;
        name: string;
      }

      const Tags = defineModel<Tag>({ table: "tags" });
      const Profiles = defineModel<Profile>({ table: "profiles" });
      const Comments = defineModel<Comment>({ table: "comments" });
      const Posts = defineModel<Post>({
        table: "posts",
        softDeletes: true,
        relations: {
          author: { kind: "belongsTo", target: () => Users, foreignKey: "user_id" },
          comments: { kind: "hasMany", target: () => Comments, foreignKey: "post_id" },
          tags: {
            kind: "belongsToMany",
            target: () => Tags,
            pivotTable: "post_tag",
            foreignPivotKey: "post_id",
            relatedPivotKey: "tag_id",
          },
        },
      });
      const Users = defineModel<User>({
        table: "users",
        relations: {
          profile: { kind: "hasOne", target: () => Profiles, foreignKey: "user_id" },
          posts: { kind: "hasMany", target: () => Posts, foreignKey: "user_id" },
        },
      });

      const alice = await Users.create({ name: "Alice" }, db);
      const bob = await Users.create({ name: "Bob" }, db);
      const carol = await Users.create({ name: "Carol" }, db);

      await Profiles.create({ user_id: alice.id, bio: "Alice bio" }, db);
      await Profiles.create({ user_id: bob.id, bio: "Bob bio" }, db);

      const p1 = await Posts.create({ user_id: alice.id, title: "A1", published: 1, views: 200 }, db);
      const p2 = await Posts.create({ user_id: alice.id, title: "A2", published: 1, views: 50 }, db);
      const p3 = await Posts.create({ user_id: bob.id, title: "B1", published: 0, views: 10 }, db);
      const deletedPost = await Posts.create(
        { user_id: carol.id, title: "C-deleted", published: 1, views: 500 },
        db,
      );
      await Posts.delete(deletedPost, db); // soft-deleted!

      await Comments.create({ post_id: p1.id, body: "Nice!", approved: 1 }, db);
      await Comments.create({ post_id: p1.id, body: "Spam", approved: 0 }, db);
      await Comments.create({ post_id: p3.id, body: "Draft comment", approved: 0 }, db);

      const tUrgent = await Tags.create({ name: "urgent" }, db);
      const tNews = await Tags.create({ name: "news" }, db);
      await Posts.attach("tags", p1.id, [tUrgent.id, tNews.id], {}, db);
      await Posts.attach("tags", p2.id, [tNews.id], {}, db);

      // Verify single-query execution (no N+1!)
      let queryCount = 0;
      db.onQuery(() => {
        queryCount++;
      });

      // has() respects target soft-deletes (Carol's only post is soft-deleted!)
      queryCount = 0;
      const withPosts = await Users.has("posts", ">=", 1, db).orderBy("name", "asc").get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        withPosts.map((u) => u.name),
        ["Alice", "Bob"],
      );

      // has() with count >= 2
      queryCount = 0;
      const prolific = await Users.has("posts", ">=", 2, db).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        prolific.map((u) => u.name),
        ["Alice"],
      );

      // doesntHave()
      queryCount = 0;
      const withoutPosts = await Users.doesntHave("posts", db).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        withoutPosts.map((u) => u.name),
        ["Carol"],
      );

      // whereHas()
      queryCount = 0;
      const publishedAuthors = await Users.whereHas(
        "posts",
        (q) => q.where("published", 1),
        ">=",
        1,
        db,
      ).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        publishedAuthors.map((u) => u.name),
        ["Alice"],
      );

      // whereDoesntHave()
      queryCount = 0;
      const noPublished = await Users.whereDoesntHave(
        "posts",
        (q) => q.where("published", 1),
        db,
      )
        .orderBy("name", "asc")
        .get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        noPublished.map((u) => u.name),
        ["Bob", "Carol"],
      );

      // whereRelation() (both equality and operator forms)
      queryCount = 0;
      const popularAuthors = await Users.whereRelation("posts", "views", ">=", 150, db).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        popularAuthors.map((u) => u.name),
        ["Alice"],
      );

      // belongsToMany existence filter
      queryCount = 0;
      const urgentPosts = await Posts.whereRelation("tags", "name", "urgent", db).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        urgentPosts.map((p) => p.title),
        ["A1"],
      );

      // Dotted nested existence filters: users who have a post with an approved comment
      queryCount = 0;
      const approvedCommentUsers = await Users.whereHas(
        "posts.comments",
        (q) => q.where("approved", 1),
        ">=",
        1,
        db,
      ).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        approvedCommentUsers.map((u) => u.name),
        ["Alice"],
      );

      // Dotted doesntHave("posts.comments")
      queryCount = 0;
      const noPostComments = await Users.doesntHave("posts.comments", db).get();
      assert.equal(queryCount, 1);
      assert.deepEqual(
        noPostComments.map((u) => u.name),
        ["Carol"],
      );

      // Nested eager loading: single string path "author.profile"
      const allPosts = await Posts.query(db).orderBy("id", "asc").get();
      queryCount = 0;
      const postsWithAuthorProfile = await Posts.load(allPosts, "author.profile", db);
      assert.equal(queryCount, 2); // 1 for authors, 1 for profiles (zero N+1!)
      const firstAuthor = postsWithAuthorProfile[0]?.["author"] as Record<string, unknown>;
      assert.equal(firstAuthor["name"], "Alice");
      assert.equal((firstAuthor["profile"] as Record<string, unknown>)["bio"], "Alice bio");

      // Nested eager loading: multiple overlapping paths ["posts.comments", "posts.tags", "profile"]
      const allUsers = await Users.query(db).orderBy("id", "asc").get();
      queryCount = 0;
      const richUsers = await Users.load(
        allUsers,
        ["posts.comments", "posts.tags", "profile"],
        db,
      );
      // 1 query for posts (shared!), 1 for comments, 1 for post_tag, 1 for tags, 1 for profiles = 5 queries!
      assert.equal(queryCount, 5);
      const aliceLoaded = richUsers[0]!;
      const alicePosts = aliceLoaded["posts"] as Array<Record<string, unknown>>;
      assert.equal(alicePosts.length, 2);
      assert.equal((alicePosts[0]!["comments"] as unknown[]).length, 2);
      assert.equal((alicePosts[0]!["tags"] as unknown[]).length, 2);
      assert.equal((aliceLoaded["profile"] as Record<string, unknown>)["bio"], "Alice bio");

      // Constrained eager loading: loadWith(models, relation, constraintCallback)
      queryCount = 0;
      const withPublishedOnly = await Users.loadWith(
        allUsers,
        "posts",
        (q) => q.where("published", 1).orderBy("views", "asc"),
        db,
      );
      assert.equal(queryCount, 1);
      assert.deepEqual(
        (withPublishedOnly[0]!["posts"] as Array<Record<string, unknown>>).map((p) => p["title"]),
        ["A2", "A1"],
      );
      assert.deepEqual(withPublishedOnly[1]!["posts"], []); // Bob's draft post filtered out!

      // Constrained nested eager loading: loadWith(models, "posts.comments", cb)
      const withApprovedComments = await Users.loadWith(
        allUsers,
        "posts.comments",
        (q) => q.where("approved", 1),
        db,
      );
      const aliceFirstPost = (withApprovedComments[0]!["posts"] as Array<Record<string, unknown>>)[0]!;
      assert.deepEqual(
        (aliceFirstPost["comments"] as Array<Record<string, unknown>>).map((c) => c["body"]),
        ["Nice!"],
      );

      // ModelQuery chained .with()
      const chained = await Users.query(db).where("name", "Alice").with("posts.tags").get();
      assert.equal(chained.length, 1);
      assert.equal(
        ((chained[0] as Record<string, unknown>)["posts"] as Array<Record<string, unknown>>).length,
        2,
      );

      // loadWith constraint map
      const mapLoaded = await Users.loadWith(
        allUsers,
        {
          posts: (q) => q.where("published", 1),
          "posts.comments": (q) => q.where("approved", 1),
        },
        db,
      );
      const mapAlicePosts = mapLoaded[0]!["posts"] as Array<Record<string, unknown>>;
      assert.equal(mapAlicePosts.length, 2);
      assert.deepEqual(
        (mapAlicePosts[0]!["comments"] as Array<Record<string, unknown>>).map((c) => c["body"]),
        ["Nice!"],
      );

      db.onQuery(undefined);
    } finally {
      await db.close();
    }
  });

  it("supports self-referential, hasManyThrough, morphMany, and morphTo existence filters", async () => {
    const db = await openTestSqlite();
    try {
      const schema = new Schema(db);
      await schema.create("categories", (t) => {
        t.id();
        t.integer("parent_id").nullable();
        t.string("name");
      });
      await schema.create("countries", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("authors", (t) => {
        t.id();
        t.integer("country_id");
        t.string("name");
      });
      await schema.create("books", (t) => {
        t.id();
        t.integer("author_id");
        t.string("title");
      });
      await schema.create("notes", (t) => {
        t.id();
        t.string("notable_type");
        t.integer("notable_id");
        t.string("body");
      });

      interface Category extends SqlRow {
        id: number;
        parent_id: number | null;
        name: string;
      }
      interface Country extends SqlRow {
        id: number;
        name: string;
      }
      interface Author extends SqlRow {
        id: number;
        country_id: number;
        name: string;
      }
      interface Book extends SqlRow {
        id: number;
        author_id: number;
        title: string;
      }
      interface Note extends SqlRow {
        id: number;
        notable_type: string;
        notable_id: number;
        body: string;
      }

      const Categories = defineModel<Category>({
        table: "categories",
        relations: {
          parent: { kind: "belongsTo", target: () => Categories, foreignKey: "parent_id" },
          children: { kind: "hasMany", target: () => Categories, foreignKey: "parent_id" },
        },
      });
      const Notes = defineModel<Note>({
        table: "notes",
        relations: {
          notable: {
            kind: "morphTo",
            morphTypeColumn: "notable_type",
            morphIdColumn: "notable_id",
            morphMap: { book: () => Books },
          },
        },
      });
      const Books = defineModel<Book>({
        table: "books",
        relations: {
          notes: {
            kind: "morphMany",
            target: () => Notes,
            morphTypeColumn: "notable_type",
            morphIdColumn: "notable_id",
            morphTypeValue: "book",
          },
        },
      });
      const Authors = defineModel<Author>({ table: "authors" });
      const Countries = defineModel<Country>({
        table: "countries",
        relations: {
          books: {
            kind: "hasManyThrough",
            target: () => Books,
            throughTable: "authors",
            firstKey: "country_id",
            secondKey: "author_id",
          },
        },
      });

      const root = await Categories.create({ parent_id: null, name: "Root" }, db);
      await Categories.create({ parent_id: root.id, name: "Child" }, db);
      await Categories.create({ parent_id: null, name: "Leaf" }, db);

      // Self-referential has("children") and has("parent")
      const parents = await Categories.has("children", ">=", 1, db).get();
      assert.deepEqual(
        parents.map((c) => c.name),
        ["Root"],
      );
      const children = await Categories.has("parent", ">=", 1, db).get();
      assert.deepEqual(
        children.map((c) => c.name),
        ["Child"],
      );

      // hasManyThrough existence filter
      const uk = await Countries.create({ name: "UK" }, db);
      await Countries.create({ name: "EmptyLand" }, db);
      const a1 = await Authors.create({ country_id: uk.id, name: "Ada" }, db);
      const b1 = await Books.create({ author_id: a1.id, title: "Engines" }, db);
      await Notes.create({ notable_type: "book", notable_id: b1.id, body: "Great read" }, db);
      await Notes.create({ notable_type: "book", notable_id: 9999, body: "Orphan" }, db);

      const bookCountries = await Countries.whereRelation("books", "title", "Engines", db).get();
      assert.deepEqual(
        bookCountries.map((c) => c.name),
        ["UK"],
      );

      // morphMany & morphTo existence filters
      const notedBooks = await Books.has("notes", ">=", 1, db).get();
      assert.deepEqual(
        notedBooks.map((b) => b.title),
        ["Engines"],
      );
      const validNotes = await Notes.has("notable", ">=", 1, db).get();
      assert.deepEqual(
        validNotes.map((n) => n.body),
        ["Great read"],
      );
      const orphanNotes = await Notes.doesntHave("notable", db).get();
      assert.deepEqual(
        orphanNotes.map((n) => n.body),
        ["Orphan"],
      );
    } finally {
      await db.close();
    }
  });

  it("applies automatic encrypted, encrypted:json, and hashed column casts with pluggable cipher/hasher", async () => {
    const db = await openTestSqlite();
    try {
      await new Schema(db).create("accounts", (t) => {
        t.id();
        t.string("email");
        t.text("ssn").nullable();
        t.text("secrets").nullable();
        t.text("password");
      });

      const fakeCipher: ColumnCipher = {
        encrypt: (plain) => `enc:${Buffer.from(plain, "utf8").toString("base64")}`,
        decrypt: (token) => {
          assert.ok(token.startsWith("enc:"), `Expected encrypted token, got ${token}`);
          return Buffer.from(token.slice(4), "base64").toString("utf8");
        },
      };
      const fakeHasher = {
        hash: async (plain: string) => `$tarva-scrypt$salt$${plain.split("").reverse().join("")}`,
      };

      interface Account extends SqlRow {
        id: number;
        email: string;
        ssn: string | null;
        secrets: Record<string, unknown> | null;
        password: string;
      }

      // Fail-fast if encrypted or hashed cast lacks provider
      assert.throws(
        () =>
          defineModel<Account>({
            table: "accounts",
            casts: { ssn: "encrypted" },
          }),
        /without a cipher/,
      );
      assert.throws(
        () =>
          defineModel<Account>({
            table: "accounts",
            casts: { password: "hashed" },
          }),
        /without a hasher/,
      );

      const Accounts = defineModel<Account>({
        table: "accounts",
        casts: {
          ssn: "encrypted",
          secrets: "encrypted:json",
          password: "hashed",
        },
        cipher: fakeCipher,
        hasher: fakeHasher,
      });

      const created = await Accounts.create(
        {
          email: "a@example.com",
          ssn: "123-45-6789",
          secrets: { apiKey: "sk_live_123", scopes: ["read"] },
          password: "my-password",
        },
        db,
      );

      // Returned model has decrypted values and hashed password
      assert.equal(created.ssn, "123-45-6789");
      assert.deepEqual(created.secrets, { apiKey: "sk_live_123", scopes: ["read"] });
      assert.equal(created.password, "$tarva-scrypt$salt$drowssap-ym");

      // Raw DB row stores ciphertext & hash, NEVER plaintext
      const rawRow = await db.table("accounts").where("id", created.id).first();
      assert.ok(String(rawRow?.["ssn"]).startsWith("enc:"));
      assert.notEqual(rawRow?.["ssn"], "123-45-6789");
      assert.ok(String(rawRow?.["secrets"]).startsWith("enc:"));
      assert.equal(rawRow?.["password"], "$tarva-scrypt$salt$drowssap-ym");

      // find() and query().get() decrypt automatically
      const found = await Accounts.findOrFail(created.id, db);
      assert.equal(found.ssn, "123-45-6789");
      assert.deepEqual(found.secrets, { apiKey: "sk_live_123", scopes: ["read"] });

      // Updating unrelated column keeps encrypted/hashed columns intact without double-hashing
      const updatedEmail = await Accounts.update(found, { email: "b@example.com" }, db);
      assert.equal(updatedEmail.email, "b@example.com");
      assert.equal(updatedEmail.ssn, "123-45-6789");
      assert.equal(updatedEmail.password, "$tarva-scrypt$salt$drowssap-ym");

      // Updating encrypted & hashed columns re-encrypts / re-hashes
      const updatedSecret = await Accounts.update(
        updatedEmail,
        { ssn: "999-00-1111", password: "new-pass" },
        db,
      );
      assert.equal(updatedSecret.ssn, "999-00-1111");
      assert.equal(updatedSecret.password, "$tarva-scrypt$salt$ssap-wen");

      // replicate() does NOT double-hash an already-hashed password
      const replicated = await Accounts.replicate(updatedSecret, { email: "c@example.com" }, db);
      assert.equal(replicated.password, "$tarva-scrypt$salt$ssap-wen");
      assert.equal(replicated.ssn, "999-00-1111");

      // Null values pass through cleanly
      const withNulls = await Accounts.create(
        { email: "nulls@example.com", ssn: null, secrets: null, password: "pw" },
        db,
      );
      assert.equal(withNulls.ssn, null);
      assert.equal(withNulls.secrets, null);

      // Direct function-based castOptions + upsert()
      const AccountsFn = defineModel<Account>({
        table: "accounts",
        casts: { ssn: "encrypted", password: "hashed" },
        castOptions: {
          encrypt: async (v) => `fn:${v}`,
          decrypt: async (v) => v.slice(3),
          hash: async (v) => `$argon2id$v=19$${v}`,
        },
      });
      await AccountsFn.upsert(
        { id: 99, email: "fn@example.com", ssn: "secret-fn", secrets: null, password: "p1" },
        ["id"],
        undefined,
        db,
      );
      const rawUpserted = await db.table("accounts").where("id", 99).first();
      assert.equal(rawUpserted?.["ssn"], "fn:secret-fn");
      assert.equal(rawUpserted?.["password"], "$argon2id$v=19$p1");
      const loadedUpserted = await AccountsFn.findOrFail(99, db);
      assert.equal(loadedUpserted.ssn, "secret-fn");
    } finally {
      await db.close();
    }
  });

  it("OptimisticLock.checkIfMatch accepts strong, weak, lowercase w/, Java <id>-v<n>, and bare numeric ETags", () => {
    const reqWith = (val: string) =>
      TarvaRequest.of("PATCH", "/items/42", { headers: { "If-Match": val } });

    // All valid representations for version 3
    for (const header of [
      '"v3"',
      'W/"v3"',
      'w/"v3"',
      'W/"42-v3"',
      'w/"42-v3"',
      '"42-v3"',
      '"3"',
      'W/"3"',
      'W/"v1", "v3"',
      'W/"42-v1", W/"42-v3"',
      "*",
    ]) {
      assert.doesNotThrow(
        () => OptimisticLock.checkIfMatch(reqWith(header), 3, true),
        `Expected If-Match: ${header} to match version 3`,
      );
    }

    // Stale or malformed ETags throw HTTP 412
    for (const bad of ['"v2"', 'W/"v2"', 'W/"42-v2"', '"42-v4"', '"not-a-version"']) {
      assert.throws(
        () => OptimisticLock.checkIfMatch(reqWith(bad), 3, true),
        (err: unknown) => err instanceof HttpException && err.status === 412,
        `Expected If-Match: ${bad} to reject with 412`,
      );
    }

    // Helper formatting & parsing
    assert.equal(OptimisticLock.etag(3), '"v3"');
    assert.equal(OptimisticLock.weakEtag(3), 'W/"v3"');
    assert.equal(OptimisticLock.weakEtag(3, 42), 'W/"42-v3"');
    assert.equal(OptimisticLock.parseVersion('W/"42-v3"'), 3);
  });
});

describe("4. Schema Builder Parity (dumpSql & SQLite alter/change table rebuild)", () => {
  it("schema.dumpSql() produces deterministic, replayable SQL DDL for SQLite and PostgreSQL", async () => {
    const db = await openTestSqlite();
    const replayDb = await openTestSqlite();
    try {
      const schema = new Schema(db);
      await schema.create("zeta_items", (t) => {
        t.id();
        t.string("sku").unique();
        t.integer("qty").default(0);
      });
      await schema.create("alpha_users", (t) => {
        t.id();
        t.string("email").index();
        t.string("name");
      });

      const dump1 = await schema.dumpSql();
      assert.ok(dump1.includes('CREATE TABLE "alpha_users"'));
      assert.ok(dump1.includes('CREATE TABLE "zeta_items"'));
      assert.ok(dump1.includes('CREATE INDEX "idx_alpha_users_email"'));
      // Deterministic ordering: tables sorted alphabetically before indexes
      assert.ok(dump1.indexOf('"alpha_users"') < dump1.indexOf('"zeta_items"'));
      assert.ok(dump1.indexOf('"zeta_items"') < dump1.indexOf('"idx_alpha_users_email"'));

      // Replaying dumped SQL into a fresh SQLite DB reproduces the exact same dump!
      for (const stmt of dump1
        .split(";\n")
        .map((s) => s.trim())
        .filter(Boolean)) {
        await replayDb.execute(stmt);
      }
      const dump2 = await new Schema(replayDb).dumpSql();
      assert.equal(dump2, dump1);

      // PostgreSQL deterministic dumpSql()
      const pgMock = createMockDriver("postgres", {
        onQuery: (sql, params) => {
          if (sql.includes("information_schema.tables")) {
            return [{ table_name: "accounts" }, { table_name: "users" }];
          }
          if (sql.includes("information_schema.columns")) {
            if (params[0] === "accounts") {
              return [
                {
                  column_name: "id",
                  data_type: "bigint",
                  udt_name: "int8",
                  character_maximum_length: null,
                  numeric_precision: null,
                  numeric_scale: null,
                  is_nullable: "NO",
                  column_default: null,
                },
                {
                  column_name: "balance",
                  data_type: "numeric",
                  udt_name: "numeric",
                  character_maximum_length: null,
                  numeric_precision: 10,
                  numeric_scale: 2,
                  is_nullable: "NO",
                  column_default: "0",
                },
              ];
            }
            return [
              {
                column_name: "id",
                data_type: "bigint",
                udt_name: "int8",
                character_maximum_length: null,
                numeric_precision: null,
                numeric_scale: null,
                is_nullable: "NO",
                column_default: null,
              },
              {
                column_name: "email",
                data_type: "character varying",
                udt_name: "varchar",
                character_maximum_length: 255,
                numeric_precision: null,
                numeric_scale: null,
                is_nullable: "YES",
                column_default: null,
              },
            ];
          }
          if (sql.includes("pg_indexes")) {
            return [
              {
                indexname: "idx_users_email",
                indexdef: 'CREATE UNIQUE INDEX idx_users_email ON public.users USING btree (email)',
              },
            ];
          }
          return [];
        },
      });
      const pgDump = await new Schema(new Database(pgMock.driver)).dumpSql();
      assert.equal(
        pgDump,
        [
          'CREATE TABLE "accounts" ("id" BIGINT NOT NULL, "balance" NUMERIC(10, 2) NOT NULL DEFAULT 0);',
          'CREATE TABLE "users" ("id" BIGINT NOT NULL, "email" VARCHAR(255) NULL);',
          "CREATE UNIQUE INDEX idx_users_email ON public.users USING btree (email);",
          "",
        ].join("\n"),
      );
    } finally {
      await db.close();
      await replayDb.close();
    }
  });

  it("SQLite schema.alter / change() rebuilds tables transactionally while preserving data, defaults, and indexes", async () => {
    const db = await openTestSqlite();
    try {
      await db.execute("PRAGMA foreign_keys = ON");
      const schema = new Schema(db);
      await schema.create("members", (t) => {
        t.id();
        t.string("email").unique();
        t.string("bio"); // initially NOT NULL
        t.integer("points").default(0);
        t.string("legacy").nullable();
        t.index("points", "idx_members_points");
      });

      await db.table("members").insert({
        email: "alice@example.com",
        bio: "Engineer",
        points: 42,
        legacy: "old",
      });
      await db.table("members").insert({
        email: "bob@example.com",
        bio: "Designer",
        points: 10,
        legacy: null,
      });

      // Rebuild: make `bio` nullable with default, change `points` default, add `tier`, drop `legacy`
      await schema.alter("members", (t) => {
        t.text("bio").nullable().default("N/A").change();
        t.bigInteger("points").default(100).change();
        t.string("tier").default("free");
        t.dropColumn("legacy");
        t.index("tier", "idx_members_tier");
      });

      // PRAGMA foreign_keys restored to ON
      const fkAfter = await db.query("PRAGMA foreign_keys");
      assert.equal(Number(fkAfter[0]?.["foreign_keys"]), 1);

      // All existing rows preserved, new column populated with default, dropped column gone
      const rows = await db.table("members").orderBy("id", "asc").get();
      assert.equal(rows.length, 2);
      assert.deepEqual(rows[0], {
        id: 1,
        email: "alice@example.com",
        bio: "Engineer",
        points: 42,
        tier: "free",
      });
      assert.deepEqual(rows[1], {
        id: 2,
        email: "bob@example.com",
        bio: "Designer",
        points: 10,
        tier: "free",
      });

      // Can now insert NULL bio (previously NOT NULL) and defaults apply
      await db.table("members").insert({ email: "carol@example.com", bio: null });
      const carol = await db.table("members").where("email", "carol@example.com").first();
      assert.equal(carol?.["bio"], null);
      assert.equal(carol?.["points"], 100);
      assert.equal(carol?.["tier"], "free");

      // Existing index `idx_members_points` AND new index `idx_members_tier` both exist!
      const idxRows = await db.query(
        "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'members' AND sql IS NOT NULL ORDER BY name ASC",
      );
      assert.deepEqual(
        idxRows.map((r) => r["name"]),
        ["idx_members_points", "idx_members_tier"],
      );

      // Existing UNIQUE constraint on `email` was preserved!
      await assert.rejects(() =>
        db.table("members").insert({ email: "alice@example.com", bio: "dup" }),
      );

      // Transactional rollback safety: changing `bio` back to NOT NULL fails because Carol has bio=NULL,
      // leaving the table and all 3 rows completely intact!
      await assert.rejects(() =>
        schema.table("members", (t) => {
          t.text("bio").change(); // NOT NULL -> fails during INSERT INTO tmp SELECT ...
        }),
      );
      const afterFailedRebuild = await db.table("members").orderBy("id", "asc").get();
      assert.equal(afterFailedRebuild.length, 3);
      assert.equal(afterFailedRebuild[2]?.["email"], "carol@example.com");
      assert.equal(await schema.hasTable("__tarva_rebuild_members"), false);
    } finally {
      await db.close();
    }
  });
});
