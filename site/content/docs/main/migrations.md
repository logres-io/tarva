---
title: Migrations
lead: Forward-only transactional schema migrations with dialect-aware column builders and built-in optimistic version columns.
---

## Forward-Only Philosophy

Seroni migrations intentionally do **not** implement `down()`. Rollbacks in production rarely undo data transformations safely — instead, every schema change is a transactional forward step recorded in `seroni_migrations`.

:::tabs
```java Java 27
public final class CreatePostsTable implements Migration {
    @Override public String id() { return "2026_12_01_000001_create_posts_table"; }
    @Override public void up(Schema schema) {
        schema.create("posts", t -> {
            t.id();
            t.bigInteger("user_id").references("users", "id").onDeleteCascade().index();
            t.string("title").unique();
            t.text("body");
            t.version(); // BIGINT NOT NULL DEFAULT 1 for optimistic locking
            t.timestamps();
            t.softDeletes();
        });
    }
}
```
```ts TypeScript
const createPosts: Migration = {
  id: "2026_12_01_000001_create_posts_table",
  async up(schema) {
    await schema.create("posts", (t) => {
      t.id();
      t.bigInteger("user_id").references("users", "id", "CASCADE").index();
      t.string("title").unique();
      t.text("body");
      t.version(); // BIGINT NOT NULL DEFAULT 1 for optimistic locking
      t.timestamps();
      t.softDeletes();
    });
  },
};
```
:::
