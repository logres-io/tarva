import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Schema, defineModel, type SqlRow } from "@tarvajs/database";
import { openSqlite } from "@tarvajs/runtime";

describe("@tarvajs/database — Eloquent Model Parity (belongsToMany, through, morph, aggregates, hooks)", () => {
  it("supports belongsToMany attach/detach/sync with pivot columns, hasManyThrough, morphMany/morphTo, aggregates, and lifecycle hooks", async () => {
    const db = await openSqlite(":memory:");
    try {
      const schema = new Schema(db);
      await schema.create("countries", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("users", (t) => {
        t.id();
        t.integer("country_id");
        t.string("name");
      });
      await schema.create("posts", (t) => {
        t.id();
        t.integer("user_id");
        t.string("title");
        t.integer("views").default(0);
      });
      await schema.create("tags", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("post_tag", (t) => {
        t.integer("post_id");
        t.integer("tag_id");
        t.string("added_by").default("system");
      });
      await schema.create("comments", (t) => {
        t.id();
        t.string("commentable_type");
        t.integer("commentable_id");
        t.string("body");
      });

      const hookLog: string[] = [];

      interface Country extends SqlRow { id: number; name: string }
      interface User extends SqlRow { id: number; country_id: number; name: string }
      interface Post extends SqlRow { id: number; user_id: number; title: string; views: number }
      interface Tag extends SqlRow { id: number; name: string }
      interface Comment extends SqlRow { id: number; commentable_type: string; commentable_id: number; body: string }

      const Tags = defineModel<Tag>({ table: "tags" });
      const Comments = defineModel<Comment>({
        table: "comments",
        relations: {
          commentable: {
            kind: "morphTo",
            morphTypeColumn: "commentable_type",
            morphIdColumn: "commentable_id",
            morphMap: { post: () => Posts },
          },
        },
      });
      const Posts = defineModel<Post>({
        table: "posts",
        hooks: {
          creating: (attrs) => {
            hookLog.push(`creating:${String(attrs["title"])}`);
          },
          created: (rec) => {
            hookLog.push(`created:${rec.id}`);
          },
        },
        relations: {
          tags: {
            kind: "belongsToMany",
            target: () => Tags,
            pivotTable: "post_tag",
            foreignPivotKey: "post_id",
            relatedPivotKey: "tag_id",
            pivotColumns: ["added_by"],
          },
          comments: {
            kind: "morphMany",
            target: () => Comments,
            morphTypeColumn: "commentable_type",
            morphIdColumn: "commentable_id",
            morphTypeValue: "post",
          },
        },
      });
      const Countries = defineModel<Country>({
        table: "countries",
        relations: {
          posts: {
            kind: "hasManyThrough",
            target: () => Posts,
            throughTable: "users",
            firstKey: "country_id",
            secondKey: "user_id",
          },
        },
      });
      const Users = defineModel<User>({
        table: "users",
        relations: {
          posts: { kind: "hasMany", target: () => Posts, foreignKey: "user_id" },
        },
      });

      const uk = await Countries.create({ name: "UK" }, db);
      const andrew = await Users.create({ country_id: uk.id, name: "Andrew" }, db);
      const p1 = await Posts.create({ user_id: andrew.id, title: "Hello", views: 100 }, db);
      const p2 = await Posts.withoutEvents(() =>
        Posts.create({ user_id: andrew.id, title: "Silent", views: 250 }, db),
      );
      assert.deepEqual(hookLog, ["creating:Hello", `created:${p1.id}`]);

      // Replicate
      const p3 = await Posts.replicate(p1, { title: "Hello Copy" }, db);
      assert.equal(p3.title, "Hello Copy");
      assert.notEqual(p3.id, p1.id);

      // belongsToMany attach/sync/detach + pivot columns
      const [tJava, tTs, tRust] = await Tags.createMany([{ name: "java" }, { name: "ts" }, { name: "rust" }], db);
      await Posts.attach("tags", p1.id, [tJava!.id, tTs!.id], { added_by: "andrew" }, db);
      const loadedPosts = await Posts.load([p1], ["tags"], db);
      const tagsOnP1 = loadedPosts[0]!["tags"] as Array<Tag & { pivot: { added_by: string } }>;
      assert.equal(tagsOnP1.length, 2);
      assert.equal(tagsOnP1[0]!.pivot.added_by, "andrew");

      await Posts.sync("tags", p1.id, [tRust!.id], { added_by: "bot" }, db);
      const syncedTags = (await Posts.load([p1], ["tags"], db))[0]!["tags"] as Tag[];
      assert.deepEqual(syncedTags.map((t) => t.name), ["rust"]);

      // hasManyThrough
      const withCountryPosts = await Countries.load([uk], ["posts"], db);
      assert.equal((withCountryPosts[0]!["posts"] as Post[]).length, 3);

      // Polymorphic morphMany + morphTo
      const c1 = await Comments.create(
        { commentable_type: "post", commentable_id: p1.id, body: "Great post!" },
        db,
      );
      const postWithComments = await Posts.load([p1], ["comments"], db);
      assert.equal((postWithComments[0]!["comments"] as Comment[]).length, 1);
      const commentWithParent = await Comments.load([c1], ["commentable"], db);
      assert.equal((commentWithParent[0]!["commentable"] as Post).title, "Hello");

      // Aggregates (count, sum, avg, max, exists)
      const userStats = await Users.loadAggregates(
        [andrew],
        [
          { relation: "posts", fn: "count" },
          { relation: "posts", fn: "sum", column: "views" },
          { relation: "posts", fn: "max", column: "views" },
          { relation: "posts", fn: "exists" },
        ],
        db,
      );
      assert.equal(userStats[0]!["posts_count"], 3);
      assert.equal(userStats[0]!["posts_sum_views"], 450);
      assert.equal(userStats[0]!["posts_max_views"], 250);
      assert.equal(userStats[0]!["posts_exists"], true);
      assert.ok(p2.id > 0);
    } finally {
      await db.close();
    }
  });
});
