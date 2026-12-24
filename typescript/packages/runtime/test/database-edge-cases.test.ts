import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { HttpException, TarvaRequest } from "@tarvajs/core";
import {
  OptimisticLock,
  OptimisticLockException,
  Schema,
  defineModel,
  defineQueries,
  quoteIdent,
  sqlQuery,
  type Database,
  type ModelRepository,
  type SqlRow,
} from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";

async function withDb(fn: (db: Database) => Promise<void>): Promise<void> {
  const db = await openSqlite(":memory:");
  try {
    await fn(db);
  } finally {
    await db.close();
  }
}

async function seedProductsSchema(db: Database): Promise<void> {
  const schema = new Schema(db);
  await schema.create("categories", (t) => {
    t.id();
    t.string("name");
  });
  await schema.create("products", (t) => {
    t.id();
    t.integer("category_id").nullable();
    t.string("sku").unique();
    t.string("name");
    t.integer("price");
    t.string("tag").nullable();
  });
  const catA = await db.table("categories").insertGetId({ name: "Hardware" });
  const catB = await db.table("categories").insertGetId({ name: "Software" });
  await db.table("categories").insertGetId({ name: "EmptyCat" });

  await db.table("products").insert({ category_id: catA, sku: "HW-1", name: "Keyboard", price: 100, tag: "featured" });
  await db.table("products").insert({ category_id: catA, sku: "HW-2", name: "Mouse", price: 50, tag: "featured" });
  await db.table("products").insert({ category_id: catB, sku: "SW-1", name: "Tarva Pro", price: 250, tag: "sale" });
  await db.table("products").insert({ category_id: null, sku: "MISC-1", name: "Sticker Pack", price: 10, tag: null });
}

describe("@tarvajs/database — Edge Cases, Transactions, Relations & Locking", () => {
  describe("QueryBuilder", () => {
    it("supports INNER JOIN matching only rows with related records", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db
          .table("products")
          .select("products.sku", "categories.name")
          .join("categories", "products.category_id", "=", "categories.id")
          .orderBy("products.id", "asc")
          .get();

        assert.equal(rows.length, 3);
        assert.deepEqual(
          rows.map((r) => r["sku"]),
          ["HW-1", "HW-2", "SW-1"],
        );
      });
    });

    it("supports LEFT JOIN preserving unmatched left rows with null right columns", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db
          .table("categories")
          .select("categories.name", "products.sku")
          .leftJoin("products", "categories.id", "=", "products.category_id")
          .orderBy("categories.id", "asc")
          .orderBy("products.id", "asc")
          .get();

        const emptyCat = rows.find((r) => r["name"] === "EmptyCat");
        assert.ok(emptyCat);
        assert.equal(emptyCat["sku"], null);
      });
    });

    it("supports orWhere with scalar predicates and grouped callbacks", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db
          .table("products")
          .where("price", ">=", 200)
          .orWhere((q) => {
            q.where("sku", "MISC-1").where("price", 10);
          })
          .orderBy("price", "asc")
          .get();

        assert.deepEqual(
          rows.map((r) => r["sku"]),
          ["MISC-1", "SW-1"],
        );
      });
    });

    it("supports whereNull, whereNotNull, orWhereNull, and orWhereNotNull", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const nullRows = await db.table("products").whereNull("tag").get();
        assert.deepEqual(
          nullRows.map((r) => r["sku"]),
          ["MISC-1"],
        );

        const nonNullRows = await db.table("products").whereNotNull("tag").get();
        assert.equal(nonNullRows.length, 3);

        const combined = await db
          .table("products")
          .where("sku", "SW-1")
          .orWhereNull("category_id")
          .orderBy("id", "asc")
          .get();
        assert.deepEqual(
          combined.map((r) => r["sku"]),
          ["SW-1", "MISC-1"],
        );
      });
    });

    it("supports whereBetween and whereNotBetween inclusive bounds", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const inRange = await db
          .table("products")
          .whereBetween("price", 50, 100)
          .orderBy("price", "asc")
          .get();
        assert.deepEqual(
          inRange.map((r) => r["sku"]),
          ["HW-2", "HW-1"],
        );

        const outRange = await db
          .table("products")
          .whereNotBetween("price", 50, 100)
          .orderBy("price", "asc")
          .get();
        assert.deepEqual(
          outRange.map((r) => r["sku"]),
          ["MISC-1", "SW-1"],
        );
      });
    });

    it("supports whereLike pattern filtering", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db
          .table("products")
          .whereLike("sku", "HW-%")
          .orderBy("sku", "asc")
          .get();
        assert.deepEqual(
          rows.map((r) => r["sku"]),
          ["HW-1", "HW-2"],
        );
      });
    });

    it("returns 0 rows safely when whereIn receives an empty array", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db.table("products").whereIn("sku", []).get();
        assert.equal(rows.length, 0);
      });
    });

    it("returns all rows safely when whereNotIn receives an empty array", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db.table("products").whereNotIn("sku", []).get();
        assert.equal(rows.length, 4);
      });
    });

    it("supports groupBy and having clauses", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db
          .table("products")
          .select("tag")
          .whereNotNull("tag")
          .groupBy("tag")
          .having("COUNT(*) >= ?", [2])
          .get();

        assert.deepEqual(
          rows.map((r) => r["tag"]),
          ["featured"],
        );
      });
    });

    it("supports distinct selection eliminating duplicates", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const rows = await db
          .table("products")
          .distinct()
          .select("tag")
          .whereNotNull("tag")
          .orderBy("tag", "asc")
          .get();

        assert.deepEqual(
          rows.map((r) => r["tag"]),
          ["featured", "sale"],
        );
      });
    });

    it("computes sum, avg, min, and max aggregates and returns null on empty sets", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        assert.equal(await db.table("products").sum("price"), 410);
        assert.equal(await db.table("products").avg("price"), 102.5);
        assert.equal(await db.table("products").min("price"), 10);
        assert.equal(await db.table("products").max("price"), 250);

        const empty = db.table("products").where("price", ">", 10_000);
        assert.equal(await empty.sum("price"), null);
        assert.equal(await empty.avg("price"), null);
        assert.equal(await empty.min("price"), null);
        assert.equal(await empty.max("price"), null);
      });
    });

    it("upsert updates conflicting row columns when updateColumns are provided", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        await db.table("products").upsert(
          { category_id: 1, sku: "HW-1", name: "Mechanical Keyboard", price: 149, tag: "new" },
          ["sku"],
          ["name", "price"],
        );
        const updated = await db.table("products").where("sku", "HW-1").first();
        assert.equal(updated?.["name"], "Mechanical Keyboard");
        assert.equal(updated?.["price"], 149);
        assert.equal(updated?.["tag"], "featured"); // untouched because omitted from updateColumns
      });
    });

    it("upsert performs DO NOTHING on conflict when updateColumns is empty", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        await db.table("products").upsert(
          { category_id: 1, sku: "HW-1", name: "Overwritten", price: 999, tag: "ignored" },
          ["sku"],
          [],
        );
        const existing = await db.table("products").where("sku", "HW-1").first();
        assert.equal(existing?.["name"], "Keyboard");
        assert.equal(existing?.["price"], 100);
      });
    });

    it("quoteIdent neutralizes SQL-injection quotes/backticks and rejects NUL bytes and empty segments", async () => {
      assert.equal(
        quoteIdent("sqlite", 'users"; DROP TABLE users; --'),
        '"users""; DROP TABLE users; --"',
      );
      assert.equal(
        quoteIdent("mysql", "users`; DROP TABLE users; --"),
        "`users``; DROP TABLE users; --`",
      );
      assert.throws(() => quoteIdent("sqlite", "users\0id"), /Invalid SQL identifier/);
      assert.throws(() => quoteIdent("postgres", ""), /Invalid SQL identifier/);
      assert.throws(() => quoteIdent("postgres", "schema..table"), /Invalid SQL identifier/);
      assert.throws(() => quoteIdent("mysql", ".column"), /Invalid SQL identifier/);

      await withDb(async (db) => {
        assert.throws(
          () => db.table("products").where("id", "= 1 OR 1=1 --" as unknown as "=", 1),
          /Unsupported SQL comparison operator/,
        );
      });
    });
  });

  describe("Transactions", () => {
    it("suppresses afterCommit callbacks when the outer transaction rolls back", async () => {
      await withDb(async (db) => {
        const schema = new Schema(db);
        await schema.create("ledger", (t) => {
          t.id();
          t.integer("amount");
        });

        let fired = false;
        await assert.rejects(
          () =>
            db.transaction(async () => {
              await db.table("ledger").insert({ amount: 500 });
              await db.afterCommit(() => {
                fired = true;
              });
              throw new Error("abort-outer");
            }),
          /abort-outer/,
        );

        assert.equal(fired, false);
        assert.equal(await db.table("ledger").count(), 0);
      });
    });

    it("rolls back a nested savepoint cleanly while preserving outer transaction writes", async () => {
      await withDb(async (db) => {
        const schema = new Schema(db);
        await schema.create("ledger", (t) => {
          t.id();
          t.string("note");
        });

        let afterCommitRan = false;
        await db.transaction(async () => {
          await db.table("ledger").insert({ note: "outer-kept" });
          await assert.rejects(
            () =>
              db.transaction(async () => {
                await db.table("ledger").insert({ note: "inner-rolled-back" });
                throw new Error("savepoint-boom");
              }),
            /savepoint-boom/,
          );
          await db.afterCommit(() => {
            afterCommitRan = true;
          });
        });

        const rows = await db.table("ledger").get();
        assert.deepEqual(
          rows.map((r) => r["note"]),
          ["outer-kept"],
        );
        assert.equal(afterCommitRan, true);
      });
    });

    it("rolls back uncommitted writes when an exception is thrown inside transaction()", async () => {
      await withDb(async (db) => {
        const schema = new Schema(db);
        await schema.create("accounts", (t) => {
          t.id();
          t.integer("balance");
        });
        const id = await db.table("accounts").insertGetId({ balance: 100 });

        await assert.rejects(
          () =>
            db.transaction(async () => {
              await db.table("accounts").where("id", id).update({ balance: 0 });
              throw new Error("payment-failed");
            }),
          /payment-failed/,
        );

        const row = await db.table("accounts").where("id", id).first();
        assert.equal(row?.["balance"], 100);
      });
    });
  });

  describe("Models, Relations, OptimisticLock & Typed SQL", () => {
    interface OrgRow extends SqlRow {
      readonly id: number;
      readonly name: string;
    }
    interface UserRow extends SqlRow {
      readonly id: number;
      readonly org_id: number | null;
      readonly name: string;
      readonly version: number;
      readonly deleted_at: string | null;
    }
    interface ProfileRow extends SqlRow {
      readonly id: number;
      readonly user_id: number;
      readonly bio: string;
      readonly deleted_at: string | null;
    }
    interface BadgeRow extends SqlRow {
      readonly id: number;
      readonly slug: string;
    }
    interface ImageRow extends SqlRow {
      readonly id: number;
      readonly imageable_type: string;
      readonly imageable_id: number;
      readonly url: string;
    }

    async function setupModels(db: Database) {
      const schema = new Schema(db);
      await schema.create("orgs", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("users", (t) => {
        t.id();
        t.integer("org_id").nullable();
        t.string("name");
        t.version();
        t.softDeletes();
      });
      await schema.create("profiles", (t) => {
        t.id();
        t.integer("user_id");
        t.string("bio");
        t.softDeletes();
      });
      await schema.create("badges", (t) => {
        t.id();
        t.string("slug").unique();
      });
      await schema.create("badge_user", (t) => {
        t.integer("user_id");
        t.integer("badge_id");
      });
      await schema.create("images", (t) => {
        t.id();
        t.string("imageable_type");
        t.integer("imageable_id");
        t.string("url");
      });

      const Badge: ModelRepository<BadgeRow> = defineModel<BadgeRow>({ table: "badges" });
      const Image: ModelRepository<ImageRow> = defineModel<ImageRow>({ table: "images" });
      const Profile: ModelRepository<ProfileRow> = defineModel<ProfileRow>({
        table: "profiles",
        softDeletes: true,
      });
      const Org: ModelRepository<OrgRow> = defineModel<OrgRow>({
        table: "orgs",
        relations: {
          leadProfile: {
            kind: "hasOneThrough",
            target: () => Profile,
            throughTable: "users",
            firstKey: "org_id",
            secondKey: "user_id",
          },
        },
      });
      const User: ModelRepository<UserRow> = defineModel<UserRow>({
        table: "users",
        versionColumn: "version",
        softDeletes: true,
        relations: {
          org: { kind: "belongsTo", target: () => Org, foreignKey: "org_id" },
          profile: { kind: "hasOne", target: () => Profile, foreignKey: "user_id" },
          badges: {
            kind: "belongsToMany",
            target: () => Badge,
            pivotTable: "badge_user",
            foreignPivotKey: "user_id",
            relatedPivotKey: "badge_id",
          },
          avatar: {
            kind: "morphOne",
            target: () => Image,
            morphTypeColumn: "imageable_type",
            morphIdColumn: "imageable_id",
            morphTypeValue: "user",
          },
        },
      });

      return { Org, User, Profile, Badge, Image };
    }

    it("loads belongsTo relation and sets null when foreign key is null", async () => {
      await withDb(async (db) => {
        const { Org, User } = await setupModels(db);
        const acme = await Org.create({ name: "Acme" }, db);
        const u1 = await User.create({ org_id: acme.id, name: "Ada" }, db);
        const u2 = await User.create({ org_id: null, name: "Freelancer" }, db);

        const loaded = await User.load([u1, u2], ["org"], db);
        assert.equal((loaded[0]!["org"] as OrgRow | null)?.name, "Acme");
        assert.equal(loaded[1]!["org"], null);
      });
    });

    it("loads hasOne relation returning single child or null when absent", async () => {
      await withDb(async (db) => {
        const { User, Profile } = await setupModels(db);
        const u1 = await User.create({ org_id: null, name: "Ada" }, db);
        const u2 = await User.create({ org_id: null, name: "Grace" }, db);
        await Profile.create({ user_id: u1.id, bio: "Pioneer" }, db);

        const loaded = await User.load([u1, u2], ["profile"], db);
        assert.equal((loaded[0]!["profile"] as ProfileRow | null)?.bio, "Pioneer");
        assert.equal(loaded[1]!["profile"], null);
      });
    });

    it("loads hasOneThrough relation across intermediate table", async () => {
      await withDb(async (db) => {
        const { Org, User, Profile } = await setupModels(db);
        const acme = await Org.create({ name: "Acme" }, db);
        const emptyOrg = await Org.create({ name: "Empty" }, db);
        const u = await User.create({ org_id: acme.id, name: "Lead" }, db);
        await Profile.create({ user_id: u.id, bio: "Acme Lead Bio" }, db);

        const loaded = await Org.load([acme, emptyOrg], ["leadProfile"], db);
        assert.equal((loaded[0]!["leadProfile"] as ProfileRow | null)?.bio, "Acme Lead Bio");
        assert.equal(loaded[1]!["leadProfile"], null);
      });
    });

    it("loads morphOne relation filtered by morphTypeValue", async () => {
      await withDb(async (db) => {
        const { User, Image } = await setupModels(db);
        const u = await User.create({ org_id: null, name: "Ada" }, db);
        await Image.create({ imageable_type: "org", imageable_id: u.id, url: "/org.png" }, db);
        await Image.create({ imageable_type: "user", imageable_id: u.id, url: "/ada.png" }, db);

        const loaded = await User.load([u], ["avatar"], db);
        assert.equal((loaded[0]!["avatar"] as ImageRow | null)?.url, "/ada.png");
      });
    });

    it("supports partial and full detach on belongsToMany relations", async () => {
      await withDb(async (db) => {
        const { User, Badge } = await setupModels(db);
        const u = await User.create({ org_id: null, name: "Ada" }, db);
        const b1 = await Badge.create({ slug: "gold" }, db);
        const b2 = await Badge.create({ slug: "silver" }, db);
        const b3 = await Badge.create({ slug: "bronze" }, db);

        await User.attach("badges", u.id, [b1.id, b2.id, b3.id], undefined, db);
        const partialDeleted = await User.detach("badges", u.id, [b2.id], db);
        assert.equal(partialDeleted, 1);

        let loaded = await User.load([u], ["badges"], db);
        assert.deepEqual(
          (loaded[0]!["badges"] as BadgeRow[]).map((b) => b.slug).sort(),
          ["bronze", "gold"],
        );

        const fullDeleted = await User.detach("badges", u.id, undefined, db);
        assert.equal(fullDeleted, 2);
        loaded = await User.load([u], ["badges"], db);
        assert.deepEqual(loaded[0]!["badges"], []);
      });
    });

    it("supports Model.upsert inserting and updating on conflict", async () => {
      await withDb(async (db) => {
        const schema = new Schema(db);
        await schema.create("settings", (t) => {
          t.id();
          t.string("key").unique();
          t.string("val");
        });
        interface SettingRow extends SqlRow {
          readonly id: number;
          readonly key: string;
          readonly val: string;
        }
        const Setting = defineModel<SettingRow>({ table: "settings" });
        await Setting.upsert({ key: "theme", val: "light" }, ["key"], ["val"], db);
        await Setting.upsert({ key: "theme", val: "dark" }, ["key"], ["val"], db);

        const rows = await Setting.all(db);
        assert.equal(rows.length, 1);
        assert.equal(rows[0]!.val, "dark");
      });
    });

    it("Model.forceDelete permanently removes soft-deletable rows", async () => {
      await withDb(async (db) => {
        const { User } = await setupModels(db);
        const u = await User.create({ org_id: null, name: "Ephemeral" }, db);
        assert.equal(await User.forceDelete(u, db), true);
        assert.equal(await User.withTrashed(db).where("id", u.id).first(), undefined);
      });
    });

    it("Model.withTrashed includes soft-deleted rows while onlyTrashed isolates them", async () => {
      await withDb(async (db) => {
        const { User } = await setupModels(db);
        const active = await User.create({ org_id: null, name: "Active" }, db);
        const removed = await User.create({ org_id: null, name: "Removed" }, db);
        await User.delete(removed.id, db);

        assert.deepEqual(
          (await User.all(db)).map((u) => u.name),
          ["Active"],
        );
        assert.deepEqual(
          (await User.withTrashed(db).orderBy("id", "asc").get()).map((u) => u.name),
          ["Active", "Removed"],
        );
        assert.deepEqual(
          (await User.onlyTrashed(db).get()).map((u) => u.name),
          ["Removed"],
        );
        assert.ok(active);
      });
    });

    it("fires updating, updated, deleting, and deleted lifecycle hooks in order", async () => {
      await withDb(async (db) => {
        const schema = new Schema(db);
        await schema.create("notes", (t) => {
          t.id();
          t.string("title");
        });
        const events: string[] = [];
        interface NoteRow extends SqlRow {
          readonly id: number;
          readonly title: string;
        }
        const Note = defineModel<NoteRow>({
          table: "notes",
          hooks: {
            updating(record, patch) {
              events.push(`updating:${record.title}`);
              patch["title"] = `${String(patch["title"])}!`;
            },
            updated(record) {
              events.push(`updated:${record.title}`);
            },
            deleting(target) {
              events.push(`deleting:${typeof target === "object" ? String((target as NoteRow).id) : String(target)}`);
            },
            deleted(id) {
              events.push(`deleted:${String(id)}`);
            },
          },
        });

        const n = await Note.create({ title: "Draft" }, db);
        const updated = await Note.update(n, { title: "Final" }, db);
        assert.equal(updated.title, "Final!");
        await Note.delete(updated, db);

        assert.deepEqual(events, [
          "updating:Draft",
          "updated:Final!",
          `deleting:${n.id}`,
          `deleted:${n.id}`,
        ]);
      });
    });

    it("excludes soft-deleted related rows during eager loading", async () => {
      await withDb(async (db) => {
        const { User, Profile } = await setupModels(db);
        const u = await User.create({ org_id: null, name: "Ada" }, db);
        const p = await Profile.create({ user_id: u.id, bio: "Deleted Bio" }, db);
        await Profile.delete(p.id, db);

        const loaded = await User.load([u], ["profile"], db);
        assert.equal(loaded[0]!["profile"], null);
      });
    });

    it("handles empty input list in Model.load([]) with zero SQL queries", async () => {
      await withDb(async (db) => {
        const { User } = await setupModels(db);
        let queries = 0;
        db.onQuery(() => {
          queries++;
        });
        const loaded = await User.load([], ["org", "profile", "badges"], db);
        assert.deepEqual(loaded, []);
        assert.equal(queries, 0);
      });
    });

    it("throws OptimisticLockException when updateWithRetry exhausts maxAttempts", async () => {
      await withDb(async (db) => {
        const { User } = await setupModels(db);
        const u = await User.create({ org_id: null, name: "Contended" }, db);

        let attempts = 0;
        await assert.rejects(
          () =>
            User.updateWithRetry(
              u.id,
              async (current) => {
                attempts++;
                // Simulate concurrent writer bumping version before our update lands
                await db
                  .table("users")
                  .where("id", current.id)
                  .update({ version: current.version + 1 });
                return { name: `Attempt ${attempts}` };
              },
              3,
              db,
            ),
          (err: unknown) =>
            err instanceof OptimisticLockException && err.status === 409 && err.table === "users",
        );
        assert.equal(attempts, 3);
      });
    });

    it("OptimisticLock.checkIfMatch enforces requireHeader=428, '*', weak W/ ETags, multi-ETag, and 412 mismatch", () => {
      const noHeader = TarvaRequest.of("PATCH", "/users/1");
      assert.doesNotThrow(() => OptimisticLock.checkIfMatch(noHeader, 2, false));
      assert.throws(
        () => OptimisticLock.checkIfMatch(noHeader, 2, true),
        (err: unknown) => err instanceof HttpException && err.status === 428,
      );

      const wildcard = TarvaRequest.of("PATCH", "/users/1", { headers: { "If-Match": "*" } });
      assert.doesNotThrow(() => OptimisticLock.checkIfMatch(wildcard, 2, true));

      const weak = TarvaRequest.of("PATCH", "/users/1", { headers: { "If-Match": 'W/"v2"' } });
      assert.doesNotThrow(() => OptimisticLock.checkIfMatch(weak, 2, true));

      const multi = TarvaRequest.of("PATCH", "/users/1", {
        headers: { "If-Match": '"v1", W/"v2", "v3"' },
      });
      assert.doesNotThrow(() => OptimisticLock.checkIfMatch(multi, 2, true));

      const stale = TarvaRequest.of("PATCH", "/users/1", { headers: { "If-Match": '"v1"' } });
      assert.throws(
        () => OptimisticLock.checkIfMatch(stale, 2, true),
        (err: unknown) => err instanceof HttpException && err.status === 412,
      );
    });

    it("defineQueries rejects missing or extra parameters and throws 404 on firstOrFail miss", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const queries = defineQueries({
          bySku: sqlQuery.firstOrFail<{ sku: string }, { sku: string; name: string }>(
            "SELECT sku, name FROM products WHERE sku = :sku",
            (r) => ({ sku: String(r["sku"]), name: String(r["name"]) }),
          ),
        });

        const found = await queries.bySku({ sku: "HW-1" }, db);
        assert.equal(found.name, "Keyboard");

        await assert.rejects(
          () => queries.bySku({} as unknown as { sku: string }, db),
          /Missing required SQL parameter ":sku"/,
        );
        await assert.rejects(
          () => queries.bySku({ sku: "HW-1", extra: "bad" } as unknown as { sku: string }, db),
          /Unexpected SQL parameter ":extra"/,
        );
        await assert.rejects(
          () => queries.bySku({ sku: "NO-SUCH-SKU" }, db),
          (err: unknown) => err instanceof HttpException && err.status === 404,
        );
      });
    });

    it("cursorPaginate rejects invalid base64 or malformed JSON cursor with HTTP 400", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        await assert.rejects(
          () => db.table("products").cursorPaginate(2, "!!!not-valid-json-cursor!!!"),
          (err: unknown) => err instanceof HttpException && err.status === 400,
        );
      });
    });

    it("cursorPaginate supports descending direction without gaps or duplicates", async () => {
      await withDb(async (db) => {
        await seedProductsSchema(db);
        const page1 = await db.table("products").cursorPaginate(2, null, "id", "desc");
        assert.equal(page1.data.length, 2);
        assert.equal(page1.hasMore, true);
        assert.ok(page1.nextCursor);

        const page2 = await db.table("products").cursorPaginate(2, page1.nextCursor, "id", "desc");
        assert.equal(page2.data.length, 2);
        assert.equal(page2.hasMore, false);
        assert.equal(page2.nextCursor, null);

        const allIds = [...page1.data, ...page2.data].map((r) => Number(r["id"]));
        assert.deepEqual(allIds, [4, 3, 2, 1]);
      });
    });
  });
});
