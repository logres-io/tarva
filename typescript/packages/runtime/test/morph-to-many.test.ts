import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { type Database, Schema, type SqlRow, defineModel } from "@tarvajs/database";
import { openDatabase } from "@tarvajs/runtime";

// PostgreSQL and MySQL run when their URL is set.
const urls: Record<string, string | undefined> = {
  SQLite: "sqlite::memory:",
  PostgreSQL: process.env["TARVA_TEST_POSTGRES_URL"],
  MySQL: process.env["TARVA_TEST_MYSQL_URL"],
};

interface Named extends SqlRow {
  id: number;
  name: string;
}

const morph = (type: string) => ({
  pivotTable: "morph_taggables",
  morphTypeColumn: "taggable_type",
  morphTypeValue: type,
});
const tagsOf = (type: string) => ({
  kind: "morphToMany" as const,
  target: () => Tags,
  ...morph(type),
  foreignPivotKey: "taggable_id",
  relatedPivotKey: "tag_id",
  pivotColumns: ["added_by"],
});
const Posts = defineModel<Named>({ table: "morph_posts", relations: { tags: tagsOf("post") } });
const Videos = defineModel<Named>({ table: "morph_videos", relations: { tags: tagsOf("video") } });
const Tags: ReturnType<typeof defineModel<Named>> = defineModel<Named>({
  table: "morph_tags",
  softDeletes: true,
  relations: {
    posts: {
      kind: "morphedByMany",
      target: () => Posts,
      ...morph("post"),
      foreignPivotKey: "tag_id",
      relatedPivotKey: "taggable_id",
    },
  },
});

/** Post 1 and video 1 have the same id, so a query that forgets the type mixes them up. */
async function withTags(url: string, run: (db: Database) => Promise<void>): Promise<void> {
  const db = await openDatabase(url);
  const schema = new Schema(db);
  const drop = async () => {
    for (const name of ["posts", "videos", "tags", "taggables"]) await schema.dropIfExists(`morph_${name}`);
  };
  try {
    await drop();
    for (const table of ["morph_posts", "morph_videos"]) {
      await schema.create(table, (t) => {
        t.id();
        t.string("name");
      });
    }
    await schema.create("morph_tags", (t) => {
      t.id();
      t.string("name");
      t.timestamp("deleted_at").nullable();
    });
    await schema.create("morph_taggables", (t) => {
      t.integer("tag_id");
      t.string("taggable_type");
      t.integer("taggable_id");
      t.string("added_by").nullable();
    });
    for (const name of ["first", "second"]) await Posts.create({ name }, db);
    await Videos.create({ name: "clip" }, db);
    for (const name of ["java", "bun", "sql"]) await Tags.create({ name }, db);
    await Posts.attach("tags", 1, [1, 2], { added_by: "ada", taggable_type: "ignored" }, db);
    await Videos.attach("tags", 1, [2, 3], {}, db);
    await run(db);
  } finally {
    await drop();
    await db.close();
  }
}

const names = (record: Record<string, unknown>, relation: string) =>
  (record[relation] as Named[]).map((r) => r.name).sort();

for (const [name, url] of Object.entries(urls)) {
  describe(`@tarvajs/database — morphToMany on ${name}`, { skip: url ? false : "no URL set" }, () => {
    it("loads both sides of the relation, with pivot columns", async () => {
      await withTags(url!, async (db) => {
        const [first, second] = await Posts.load(await Posts.all(db), ["tags"], db);
        assert.deepEqual(names(first!, "tags"), ["bun", "java"]);
        assert.deepEqual(names(second!, "tags"), []);
        const tags = (first as Record<string, unknown>)["tags"] as Array<Record<string, unknown>>;
        assert.deepEqual(tags[0]!["pivot"], { added_by: "ada" });

        const [clip] = await Videos.load(await Videos.all(db), ["tags"], db);
        assert.deepEqual(names(clip!, "tags"), ["bun", "sql"]);

        const loaded = await Tags.load(await Tags.all(db), ["posts"], db);
        assert.deepEqual(loaded.map((t) => names(t, "posts")), [["first"], ["first"], []]);
      });
    });

    it("filters and counts within one type", async () => {
      await withTags(url!, async (db) => {
        const having = async (name: string) =>
          (await Posts.whereRelation("tags", "name", name, db).get()).map((p) => p.name);
        assert.deepEqual(await having("java"), ["first"]);
        assert.deepEqual(await having("sql"), [], "that tag is only on the video");
        assert.deepEqual((await Posts.doesntHave("tags", db).get()).map((p) => p.name), ["second"]);
        assert.deepEqual((await Posts.has("tags", ">=", 2, db).get()).map((p) => p.name), ["first"]);
        assert.deepEqual((await Tags.has("posts", ">=", 1, db).get()).map((t) => t.name), ["java", "bun"]);

        const counts = async () =>
          (await Posts.loadAggregates(await Posts.all(db), [{ relation: "tags", fn: "count" }], db)).map(
            (p) => p["tags_count"],
          );
        assert.deepEqual(await counts(), [2, 0]);
        await Tags.delete(1, db);
        assert.deepEqual(await counts(), [1, 0], "a soft-deleted tag does not count");
      });
    });

    it("detaches and syncs without touching another type", async () => {
      await withTags(url!, async (db) => {
        const pivots = async (type: string) =>
          (await db.table("morph_taggables").where("taggable_type", type).get())
            .map((p) => Number(p["tag_id"]))
            .sort();
        assert.equal(await Posts.detach("tags", 1, [], db), 0, "an empty list detaches nothing");
        assert.deepEqual(await pivots("post"), [1, 2]);
        assert.equal(await Posts.detach("tags", 1, [2], db), 1);
        assert.deepEqual(await pivots("post"), [1]);
        await Posts.sync("tags", 1, [2, 3], {}, db);
        assert.deepEqual(await pivots("post"), [2, 3]);
        await Tags.attach("posts", 1, [2], {}, db);
        assert.deepEqual(await pivots("post"), [1, 2, 3]);
        assert.equal(await Posts.detach("tags", 1, undefined, db), 2);
        assert.deepEqual(await pivots("video"), [2, 3]);
      });
    });
  });
}
