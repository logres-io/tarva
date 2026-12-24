import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  DatabaseSeeders,
  Schema,
  Seeder,
  defineModel,
  defineSeeder,
  type SeederContext,
  type SqlRow,
} from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";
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
  databaseTransactions,
} from "@tarvajs/testing";

describe("@tarvajs/database & @tarvajs/testing — Wave 3A: SQL loadAggregates, QueryBuilder parity, Seeders, and DB test helpers", () => {
  it("executes SQL-level GROUP BY queries in loadAggregates (respecting soft deletes) instead of loading related rows", async () => {
    const db = await openSqlite(":memory:");
    try {
      const schema = new Schema(db);
      await schema.create("authors", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("books", (t) => {
        t.id();
        t.integer("author_id");
        t.string("title");
        t.integer("pages");
        t.softDeletes();
      });

      interface Author extends SqlRow {
        id: number;
        name: string;
      }
      interface Book extends SqlRow {
        id: number;
        author_id: number;
        title: string;
        pages: number;
        deleted_at: string | null;
      }

      const Books = defineModel<Book>({ table: "books", softDeletes: true });
      const Authors = defineModel<Author>({
        table: "authors",
        relations: {
          books: { kind: "hasMany", target: () => Books, foreignKey: "author_id" },
        },
      });

      const ada = await Authors.create({ name: "Ada" }, db);
      const grace = await Authors.create({ name: "Grace" }, db);

      await Books.create({ author_id: ada.id, title: "B1", pages: 100 }, db);
      await Books.create({ author_id: ada.id, title: "B2", pages: 300 }, db);
      const softDeleted = await Books.create({ author_id: ada.id, title: "B3", pages: 999 }, db);
      await Books.delete(softDeleted.id, db);

      const executedSql: string[] = [];
      db.onQuery((entry) => executedSql.push(entry.sql));

      const stats = await Authors.loadAggregates(
        [ada, grace],
        [
          { relation: "books", fn: "count" },
          { relation: "books", fn: "sum", column: "pages" },
          { relation: "books", fn: "avg", column: "pages" },
          { relation: "books", fn: "min", column: "pages" },
          { relation: "books", fn: "max", column: "pages" },
          { relation: "books", fn: "exists" },
        ],
        db,
      );

      db.onQuery(undefined);

      // Single SQL GROUP BY query (no SELECT * row loading!)
      assert.equal(executedSql.length, 1);
      assert.match(executedSql[0]!, /GROUP BY/i);
      assert.match(executedSql[0]!, /COUNT\(\*\)/i);
      assert.match(executedSql[0]!, /SUM\(/i);
      assert.match(executedSql[0]!, /deleted_at.*IS NULL/i);
      assert.doesNotMatch(executedSql[0]!, /SELECT \*/i);

      // Ada excludes soft-deleted 999-page book
      assert.equal(stats[0]!["books_count"], 2);
      assert.equal(stats[0]!["books_sum_pages"], 400);
      assert.equal(stats[0]!["books_avg_pages"], 200);
      assert.equal(stats[0]!["books_min_pages"], 100);
      assert.equal(stats[0]!["books_max_pages"], 300);
      assert.equal(stats[0]!["books_exists"], true);

      // Grace has zero books -> proper defaults
      assert.equal(stats[1]!["books_count"], 0);
      assert.equal(stats[1]!["books_sum_pages"], 0);
      assert.equal(stats[1]!["books_avg_pages"], null);
      assert.equal(stats[1]!["books_min_pages"], null);
      assert.equal(stats[1]!["books_max_pages"], null);
      assert.equal(stats[1]!["books_exists"], false);
    } finally {
      await db.close();
    }
  });

  it("supports grouped where/orWhere, orWhereIn/Null/NotNull, whereNotBetween, whereColumn, whereExists/NotExists, union/unionAll, chunkById, increment/decrement, and simplePaginate", async () => {
    const db = await openSqlite(":memory:");
    try {
      const schema = new Schema(db);
      await schema.create("users", (t) => {
        t.id();
        t.string("name");
        t.string("role");
        t.integer("score");
        t.integer("bonus");
        t.string("archived_at").nullable();
      });
      await schema.create("orders", (t) => {
        t.id();
        t.integer("user_id");
        t.integer("total");
      });

      const u1 = await db
        .table("users")
        .insertGetId({ name: "Ada", role: "admin", score: 100, bonus: 100, archived_at: null });
      const u2 = await db
        .table("users")
        .insertGetId({ name: "Grace", role: "editor", score: 50, bonus: 20, archived_at: null });
      const u3 = await db
        .table("users")
        .insertGetId({ name: "Linus", role: "viewer", score: 10, bonus: 30, archived_at: "2026-01-01" });
      const u4 = await db
        .table("users")
        .insertGetId({ name: "Ken", role: "viewer", score: 80, bonus: 10, archived_at: null });

      await db.table("orders").insert({ user_id: u1, total: 500 });
      await db.table("orders").insert({ user_id: u2, total: 150 });

      // Grouped where / orWhere
      const grouped = await db
        .table("users")
        .where((q) => {
          q.where("role", "admin").orWhere("score", ">=", 80);
        })
        .whereNull("archived_at")
        .orderBy("id")
        .get();
      assert.deepEqual(
        grouped.map((r) => r["name"]),
        ["Ada", "Ken"],
      );

      // orWhere grouped + orWhereIn + orWhereNull + orWhereNotNull
      const orCombined = await db
        .table("users")
        .where("role", "none")
        .orWhere((q) => {
          q.where("role", "editor").where("score", 50);
        })
        .orWhereNotNull("archived_at")
        .orderBy("id")
        .get();
      assert.deepEqual(
        orCombined.map((r) => r["name"]),
        ["Grace", "Linus"],
      );

      const orIn = await db
        .table("users")
        .where("name", "Ada")
        .orWhereIn("role", ["editor"])
        .orderBy("id")
        .get();
      assert.deepEqual(
        orIn.map((r) => r["name"]),
        ["Ada", "Grace"],
      );

      const orNull = await db
        .table("users")
        .where("name", "Linus")
        .orWhereNull("archived_at")
        .count();
      assert.equal(orNull, 4);

      // whereNotBetween
      const outside = await db
        .table("users")
        .whereNotBetween("score", 20, 90)
        .orderBy("id")
        .get();
      assert.deepEqual(
        outside.map((r) => r["name"]),
        ["Ada", "Linus"],
      );

      // whereColumn
      const equalScoreBonus = await db
        .table("users")
        .whereColumn("score", "bonus")
        .get();
      assert.deepEqual(
        equalScoreBonus.map((r) => r["name"]),
        ["Ada"],
      );

      const bonusHigher = await db
        .table("users")
        .whereColumn("bonus", ">", "score")
        .get();
      assert.deepEqual(
        bonusHigher.map((r) => r["name"]),
        ["Linus"],
      );

      // whereExists & whereNotExists
      const withOrders = await db
        .table("users")
        .whereExists(db.table("orders").whereColumn("orders.user_id", "users.id"))
        .orderBy("id")
        .get();
      assert.deepEqual(
        withOrders.map((r) => r["name"]),
        ["Ada", "Grace"],
      );

      const withoutOrders = await db
        .table("users")
        .whereNotExists(db.table("orders").whereColumn("orders.user_id", "users.id"))
        .orderBy("id")
        .get();
      assert.deepEqual(
        withoutOrders.map((r) => r["name"]),
        ["Linus", "Ken"],
      );

      // union & unionAll
      const unioned = await db
        .table("users")
        .select("name")
        .where("role", "admin")
        .union(db.table("users").select("name").where("score", ">=", 80))
        .orderBy("name")
        .get();
      assert.deepEqual(
        unioned.map((r) => r["name"]),
        ["Ada", "Ken"],
      );

      const unionAllRows = await db
        .table("users")
        .select("name")
        .where("role", "admin")
        .unionAll(db.table("users").select("name").where("score", ">=", 80))
        .get();
      assert.equal(unionAllRows.length, 3); // Ada appears twice

      // increment & decrement
      await db.table("users").where("id", u2).increment("score", 15, { bonus: 25 });
      assert.equal((await db.table("users").where("id", u2).first())?.["score"], 65);
      assert.equal((await db.table("users").where("id", u2).first())?.["bonus"], 25);

      await db.table("users").where("id", u2).decrement("score", 5);
      assert.equal((await db.table("users").where("id", u2).first())?.["score"], 60);

      // chunkById + early abort
      const chunks: number[][] = [];
      const completed = await db.table("users").chunkById(2, (rows) => {
        chunks.push(rows.map((r) => Number(r["id"])));
      });
      assert.equal(completed, true);
      assert.deepEqual(chunks, [
        [Number(u1), Number(u2)],
        [Number(u3), Number(u4)],
      ]);

      let abortedPages = 0;
      const aborted = await db.table("users").chunkById(2, () => {
        abortedPages++;
        return false;
      });
      assert.equal(aborted, false);
      assert.equal(abortedPages, 1);

      // simplePaginate(perPage, page) without COUNT(*)
      const sqlLog: string[] = [];
      db.onQuery((e) => sqlLog.push(e.sql));
      const p1 = await db.table("users").orderBy("id").simplePaginate(2, 1);
      const p2 = await db.table("users").orderBy("id").simplePaginate(2, 2);
      db.onQuery(undefined);

      assert.equal(sqlLog.some((s) => /COUNT\(/i.test(s)), false);
      assert.equal(p1.data.length, 2);
      assert.equal(p1.hasMore, true);
      assert.equal(p1.from, 1);
      assert.equal(p1.to, 2);
      assert.equal(p2.data.length, 2);
      assert.equal(p2.hasMore, false);
      assert.equal(p2.from, 3);
      assert.equal(p2.to, 4);
    } finally {
      await db.close();
    }
  });

  it("runs Seeders, DatabaseSeeders, DatabaseAssertions, DatabaseTransactions, and RefreshDatabase", async () => {
    const db = await openSqlite(":memory:");
    try {
      const schema = new Schema(db);
      let migrationsRan = 0;

      const migrate = async () => {
        migrationsRan++;
        await schema.create("items", (t) => {
          t.id();
          t.string("name");
          t.softDeletes();
        });
      };

      const sharedLog: string[] = [];
      const SharedSeeder = defineSeeder("SharedSeeder", async ({ db: d }) => {
        sharedLog.push("shared");
        await d.table("items").insert({ name: "SeededOne", deleted_at: null });
      });

      class MainSeeder extends Seeder {
        override readonly name = "MainSeeder";
        async run(ctx: SeederContext): Promise<void> {
          await ctx.callOnce(SharedSeeder);
          await ctx.callOnce(SharedSeeder); // must NOT run twice
          await ctx.db.table("items").insert({ name: "SoftOne", deleted_at: "2026-01-01T00:00:00Z" });
        }
      }

      const refresh = new RefreshDatabase({
        db,
        migrate,
        seed: async () => {
          const ran = await new DatabaseSeeders().add(MainSeeder).run(db);
          assert.deepEqual(ran, ["MainSeeder", "SharedSeeder"]);
        },
      });

      // Test 1 inside RefreshDatabase (rolled back after completion)
      await refresh.run(async () => {
        const assertions = new DatabaseAssertions(db);
        await assertDatabaseCount(db, "items", 2);
        await assertDatabaseHas(db, "items", { name: "SeededOne" });
        await assertDatabaseMissing(db, "items", { name: "Ghost" });
        await assertNotSoftDeleted(db, "items", { name: "SeededOne" });
        await assertSoftDeleted(db, "items", { name: "SoftOne" });

        await db.table("items").insert({ name: "Ephemeral", deleted_at: null });
        await assertions.count("items", 3);
        await assertions.has("items", { name: "Ephemeral" });

        // Nested savepoint rollback via databaseTransactions
        await databaseTransactions(db, async () => {
          await db.table("items").insert({ name: "NestedEphemeral", deleted_at: null });
          await assertDatabaseHas(db, "items", { name: "NestedEphemeral" });
        });
        await assertDatabaseMissing(db, "items", { name: "NestedEphemeral" });
      });

      // Test 2: Ephemeral row from Test 1 was rolled back, and migrate only ran once
      await refresh.run(async () => {
        await assertDatabaseCount(db, "items", 2);
        await assertDatabaseMissing(db, "items", { name: "Ephemeral" });
        await db.table("items").delete();
        await assertDatabaseEmpty(db, "items");
      });

      assert.equal(migrationsRan, 1);
      assert.deepEqual(sharedLog, ["shared"]);

      // Standalone DatabaseTransactions wrapper
      const txRunner = new DatabaseTransactions(db);
      await txRunner.run(async () => {
        await db.table("items").insert({ name: "Temp", deleted_at: null });
        await assertDatabaseHas(db, "items", { name: "Temp" });
      });
      await assertDatabaseMissing(db, "items", { name: "Temp" });
    } finally {
      await db.close();
    }
  });
});
