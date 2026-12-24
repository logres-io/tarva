---
title: Migrations & Schema Builder
lead: Forward-only transactional schema migrations with a cross-dialect Blueprint builder, column types, indexes, foreign keys, schema dumps, and CLI commands.
---

## Forward-Only Migrations

:::warning Forward-Only — No `down()` Methods
Tarva migrations deliberately do **not** implement `down()`. Rollbacks in production rarely undo data transformations safely and often destroy live data. Instead, every schema change is a forward step—if you need to revert a change in production, add a new forward migration. During local development and tests, reset cleanly with `migrate:fresh` or `RefreshDatabase`.
:::

- **Java 27:** Migrations are registered explicitly as `List<Migration>` using `Migration.of(name, body)` (no classpath scanning), sorted lexicographically by name, and recorded in the `migrations` table (`id`, `migration`, `batch`). Each migration runs inside a transaction together with its tracking row unless `.withoutTransaction()` is called.
- **TypeScript:** Migrations implement `Migration` (`{ id, up(schema, db) }`), run transactionally via `new Migrator(db, migrations)`, and are recorded in `tarva_migrations` (`id`, `batch`, `applied_at`).

:::tabs
```java Java 27
import dev.tarva.database.migrations.Migration;
import dev.tarva.database.schema.Schema;
import java.util.List;

public final class Migrations {
    public static final List<Migration> ALL = List.of(
        Migration.of("2026_12_01_000001_create_users_table", () ->
            Schema.create("users", t -> {
                t.id();
                t.string("name");
                t.string("email").unique();
                t.rememberToken();
                t.timestamps();
            })),

        Migration.of("2026_12_01_000002_create_posts_table", () ->
            Schema.create("posts", t -> {
                t.id();
                t.foreignId("user_id").constrained().cascadeOnDelete();
                t.string("title");
                t.string("slug").unique();
                t.text("body").nullable();
                t.integer("views").defaultValue(0);
                t.version(); // BIGINT NOT NULL DEFAULT 1 for optimistic locking
                t.timestamps();
                t.softDeletes();
                t.index("user_id", "created_at");
            }))
    );
}
```
```ts TypeScript
import { Migrator, type Migration } from "@tarvajs/database";

export const createUsers: Migration = {
  id: "2026_12_01_000001_create_users_table",
  async up(schema) {
    await schema.create("users", (t) => {
      t.id();
      t.string("name");
      t.string("email").unique();
      t.timestamps();
    });
  },
};

export const createPosts: Migration = {
  id: "2026_12_01_000002_create_posts_table",
  async up(schema) {
    await schema.create("posts", (t) => {
      t.id();
      t.bigInteger("user_id").references("users", "id", "CASCADE").index();
      t.string("title");
      t.string("slug").unique();
      t.text("body").nullable();
      t.integer("views").default(0);
      t.version(); // BIGINT NOT NULL DEFAULT 1 for optimistic locking
      t.timestamps();
      t.softDeletes();
      t.index(["user_id", "created_at"]);
    });
  },
};

export const ALL_MIGRATIONS: readonly Migration[] = [createUsers, createPosts];
```
:::

## Schema Operations & Table Alteration

Create, alter, drop, and inspect tables through `Schema` (bound to `DB.connection()`, or `Schema.on(db)` in Java; `new Schema(db)` in TypeScript).

:::tabs
```java Java 27
import dev.tarva.database.schema.Schema;

// Alter an existing table:
Schema.alter("posts", t -> {
    t.string("subtitle").length(180).nullable();
    t.string("title").length(300).change();     // modify existing column
    t.renameColumn("body", "content");
    t.dropColumn("legacy_flag");
    t.dropIndex("posts_user_id_created_at_index");
    t.dropUnique("posts_slug_unique");
    t.dropForeign("posts_user_id_foreign");     // not supported on SQLite
    t.index("published_at");
});

// Rename, drop, views, inspection, and foreign-key toggling:
Schema.rename("draft_posts", "archived_posts");
Schema.drop("temp_imports");
Schema.dropIfExists("temp_imports");
Schema.dropAllTables();

boolean exists = Schema.hasTable("posts");
boolean hasCol = Schema.hasColumn("posts", "subtitle");
boolean hasAll = Schema.hasColumns("posts", "title", "content");
List<String> tables = Schema.tables();
List<ColumnInfo> cols = Schema.columns("posts");

Schema.createView("published_posts", "SELECT id, title FROM posts WHERE published_at IS NOT NULL");
Schema.dropViewIfExists("published_posts");

Schema.withoutForeignKeyConstraints(() -> {
    Schema.dropIfExists("users");
});
```
```ts TypeScript
import { Schema } from "@tarvajs/database";

const schema = new Schema(db);

// Alter an existing table (add, modify with SQLite table rebuilds, drop columns, add indexes):
await schema.table("posts", (t) => {
  t.string("subtitle", 180).nullable();
  t.string("title", 300).change();
  t.dropColumn("legacy_flag");
  t.index("published_at");
});

// Dump current DDL and drop/inspect tables:
const ddl = await schema.dumpSql();
await schema.dropIfExists("temp_imports");
const exists = await schema.hasTable("posts");
```
:::

## Blueprint Column Types

Columns are **`NOT NULL` by default** in both languages; call `.nullable()` whenever `NULL` is allowed.

| Category | Java `Blueprint` | TypeScript `Blueprint` |
| --- | --- | --- |
| Auto-increment PK | `id()`, `increments(name)`, `bigIncrements(name)` | `id(name = "id")` |
| Integers | `tinyInteger`, `smallInteger`, `integer`, `bigInteger`, `foreignId`, `version(name?)` | `integer`, `bigInteger`, `version(name = "version")` |
| Decimals & Floats | `floatColumn`, `doubleColumn`, `decimal(name, total, places)` | `decimal(name, precision = 10, scale = 2)` |
| Strings & Text | `string` (255, `.length(n)`), `charColumn`, `text`, `mediumText`, `longText` | `string(name, length = 255)`, `text(name)` |
| Boolean | `bool(name)` | `boolean(name)` |
| Identifiers | `uuid(name)`, `ulid(name)` | `uuid(name = "id")`, `ulid(name = "id")` |
| Temporal | `date`, `time`, `dateTime`, `timestamp`, `timestamps()`, `softDeletes()` | `timestamp`, `timestamps()`, `softDeletes(name = "deleted_at")` |
| Structured & Binary | `json`, `jsonb`, `binary`, `enumeration(name, values...)` | `json(name)` |
| Polymorphic & AI (Java) | `morphs(name)`, `nullableMorphs(name)`, `vector(name, dimensions)` | *(define columns explicitly)* |
| Auth Helper (Java) | `rememberToken()` (`varchar(100)` nullable) | *(define string column)* |

## Column Modifiers, Indexes, Foreign Keys & Constraints

### Column Modifiers

- **Java (`ColumnDefinition`):** `.nullable()`, `.defaultValue(value)` (accepts literals or `DB.raw("current_timestamp")`), `.useCurrent()`, `.unsigned()` (MySQL/MariaDB), `.length(int)`, `.comment(text)`, `.primary()`, `.unique()`, `.index()`, `.change()`, `.storedAs(expr)`, `.virtualAs(expr)`, `.constrained()` / `.constrained(table)` / `.references(table, column)`.
- **TypeScript (`ColumnBuilder`):** `.nullable()`, `.default(value)`, `.primary()`, `.unique()`, `.index()`, `.change()` (with automatic SQLite table rebuilds), `.references(table, column = "id", onDelete?: "CASCADE" | "SET NULL" | "RESTRICT")`.

### Indexes, Foreign Keys & Check Constraints

:::tabs
```java Java 27
Schema.create("order_items", t -> {
    t.id();
    t.foreignId("order_id").constrained().cascadeOnDelete();
    t.foreignId("product_id").constrained("products").restrictOnDelete();
    t.integer("quantity");
    t.decimal("unit_price", 10, 2);
    t.decimal("line_total", 12, 2).storedAs("quantity * unit_price");

    // Composite indexes, custom names, full-text, composite foreign keys, and CHECK constraints:
    t.unique("order_id", "product_id").name("uq_order_product");
    t.index("product_id", "quantity");
    t.check("chk_qty_positive", "quantity > 0");
    t.morphs("source"); // adds source_type, source_id + composite index
});

Schema.create("articles", t -> {
    t.id();
    t.string("title");
    t.text("body");
    t.vector("embedding", 1536).nullable();
    t.fullText("title", "body"); // GIN to_tsvector on Postgres, FULLTEXT on MySQL
});
```
```ts TypeScript
await schema.create("order_items", (t) => {
  t.id();
  t.bigInteger("order_id").references("orders", "id", "CASCADE");
  t.bigInteger("product_id").references("products", "id", "RESTRICT");
  t.integer("quantity");
  t.decimal("unit_price", 10, 2);

  // Composite unique & regular indexes with optional custom name:
  t.unique(["order_id", "product_id"], "uq_order_product");
  t.index(["product_id", "quantity"]);
});
```
:::

In Java, `ForeignKeyDefinition` supports `.name(str)`, `.cascadeOnDelete()`, `.restrictOnDelete()`, `.nullOnDelete()`, `.noActionOnDelete()`, and the matching `*OnUpdate()` methods.

## Running Migrations: Programmatically & via CLI

### Programmatic Execution

:::tabs
```java Java 27
import dev.tarva.database.migrations.MigrationStatus;
import dev.tarva.database.migrations.Migrator;
import java.util.List;

Migrator migrator = new Migrator(db, Migrations.ALL);

List<String> applied = migrator.migrate();          // runs pending migrations in name order
List<MigrationStatus> statuses = migrator.status(); // RAN, PENDING, PENDING_OUT_OF_ORDER, RAN_NOT_REGISTERED
List<String> fresh = migrator.fresh();              // drops all tables and re-runs every migration
```
```ts TypeScript
import { Migrator } from "@tarvajs/database";

const migrator = new Migrator(db, ALL_MIGRATIONS);

const ran     = await migrator.migrate(); // returns applied migration IDs
const applied = await migrator.applied(); // already-recorded IDs
const pending = await migrator.pending(); // Migration[] not yet applied
```
:::

### CLI Commands

Both Java (`tarva-console` via `DatabaseCommands.register(...)`) and TypeScript (`@tarvajs/console` via `ConsoleApplication`) include built-in migration commands:

:::tabs
```java Java 27
DatabaseCommands.register(console, () -> Migrations.ALL, () -> AppSeeders.all());
```
```ts TypeScript
import { ConsoleApplication } from "@tarvajs/console";

const consoleApp = new ConsoleApplication({ db, migrations: ALL_MIGRATIONS, seeders });
await consoleApp.run(process.argv.slice(2));
```
:::

| Command | Description |
| --- | --- |
| `tarva make:migration create_invoices_table` | Scaffolds a timestamped migration class and registers it in `Migrations.java` (Java; supports `--create=table`, `--table=table`, `--force`) |
| `tarva migrate [--database=name] [--seed] [--force]` | Runs all pending migrations in name order as one batch |
| `tarva migrate:fresh [--database=name] [--seed] [--force]` | Drops all tables and runs every migration from scratch |
| `tarva migrate:status [--database=name] [--json]` | Prints each migration, its batch, and its state (`ran`, `pending`, `pending, out of order`, `ran, not registered`) |
| `tarva schema:dump [--database=name] [--path=file.sql]` | Dumps current DDL to `database/schema/<dialect>-schema.sql` (Java CLI; programmatic `schema.dumpSql()` in both Java & TS) |

:::note Production Safety Guard
When `APP_ENV` is `production` or unset, `migrate` and `migrate:fresh` (as well as `db:seed`) refuse to run without `--force` and exit with status `1`—there is never an interactive stdin prompt that could hang CI/CD pipelines.
:::

## SQLite vs PostgreSQL vs MySQL Notes

- **Transactional DDL:** PostgreSQL and SQLite run DDL statements inside transactions cleanly, so a failing migration rolls back completely (including its tracking row). MySQL and MariaDB implicitly commit DDL statements as they execute; use `.withoutTransaction()` in Java for statements that cannot run inside a transaction (such as PostgreSQL `CREATE INDEX CONCURRENTLY`).
- **SQLite limitations:** SQLite does not support `dropForeign(...)`, column comments (dropped silently), or exact arbitrary-precision `DECIMAL` (stored as `NUMERIC` / floating-point). `id()` compiles to `INTEGER PRIMARY KEY AUTOINCREMENT` on SQLite, `BIGSERIAL PRIMARY KEY` on PostgreSQL, and `BIGINT AUTO_INCREMENT PRIMARY KEY` on MySQL.
- **JSON & Timestamps:** `json(...)` / `jsonb(...)` maps to `JSONB` (PostgreSQL), `JSON` (MySQL), and `TEXT` (SQLite). Timestamps store UTC without time-zone ambiguity (`TIMESTAMP` / `TIMESTAMPTZ` on PostgreSQL, `DATETIME(6)` on MySQL, `TEXT` on SQLite).
