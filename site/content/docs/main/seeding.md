---
title: Seeding & Factories
lead: Generate realistic, deterministic test records and populate databases cleanly with composable model factories, states, sequences, relations, and Laravel-style seeders.
---

## Model Factories

Factories let you build consistent, realistic records for automated tests and local seeders without duplicating column boilerplate. Every configuration method (`count`, `state`, `sequence`, `seed`, `forModel`, `has`) returns a new **immutable** factory view, so base factories stay safe to share across tests.

- **Java 27 (`Factory<T>` + `FakeData`):** Subclass `Factory<T>`, implement `modelType()` and `definition(FakeData fake)`, and customize with fluent methods. No reflection or external Faker dependency is required.
- **TypeScript (`defineFactory` / `ModelFactory<T>`):** Pass a `ModelRepository<T>` and a `(seq: number) => Partial<T>` definition function to `defineFactory(...)`.

:::tabs
```java Java 27
import dev.tarva.database.Values;
import dev.tarva.database.factory.Factory;
import dev.tarva.database.factory.FakeData;

public final class AuthorFactory extends Factory<Author> {
    @Override
    protected Class<Author> modelType() {
        return Author.class;
    }

    @Override
    protected Values definition(FakeData fake) {
        return Values.of(
            Author_.NAME, fake.name(),
            Author_.EMAIL, fake.uniqueEmail(),
            Author_.BIO, fake.sentence(10),
            Author_.ROLE, "writer");
    }

    // Named reusable state helper:
    public Factory<Author> admin() {
        return state(Values.of(Author_.ROLE, "admin"));
    }
}

// Create one or many persisted records:
Author author = new AuthorFactory().create();
Author named  = new AuthorFactory().create(Values.of(Author_.NAME, "Ada Lovelace"));
List<Author> authors = new AuthorFactory().count(5).createMany();

// Build Values without writing to the database:
Values attrs = new AuthorFactory().makeValues();
List<Values> batch = new AuthorFactory().count(10).makeValuesMany();
```
```ts TypeScript
import { defineFactory } from "@tarvajs/database";

export const AuthorFactory = defineFactory(Authors, (seq) => ({
  name: `Author ${seq}`,
  email: `author${seq}@tarva.test`,
  bio: `Bio for author ${seq}.`,
  role: "writer",
}));

// Create one or many persisted records:
const author = await AuthorFactory.create();
const named  = await AuthorFactory.create({ name: "Ada Lovelace" });
const authors = await AuthorFactory.count(5).createMany();

// Build plain attribute objects without touching the database:
const draft = AuthorFactory.make({ role: "editor" });
```
:::

## States, Sequences & Deterministic Seeds

Customize generated attributes cleanly using `.state(...)` and `.sequence(...)`. In Java, pass `.seed(long)` to lock `FakeData`'s PRNG for 100% reproducible datasets.

:::tabs
```java Java 27
// Fixed override state, transform state, and index-aware (0-based) state:
List<Author> editors = new AuthorFactory()
    .seed(42L)
    .state(Values.of(Author_.ROLE, "editor"))
    .state((values, idx) -> values.with(Author_.NAME, "Editor #" + (idx + 1)))
    .count(3)
    .createMany();

// Cycle through a sequence of states across created instances:
List<Post> mixed = new PostFactory()
    .forModel(author, Post_.USER_ID)
    .sequence(
        Values.of(Post_.STATUS, "draft"),
        Values.of(Post_.STATUS, "published"))
    .count(4)
    .createMany(); // draft, published, draft, published
```
```ts TypeScript
// Composable immutable states (object patches or sequence-aware functions):
const AdminFactory = AuthorFactory
  .state({ role: "admin" })
  .state((seq) => ({ name: `Admin #${seq}` }));

const admins = await AdminFactory.count(3).createMany();

// Cycle values cleanly using the sequence number:
const statuses = ["draft", "published"] as const;
const mixedPosts = await PostFactory
  .state((seq) => ({ user_id: author.id, status: statuses[(seq - 1) % statuses.length]! }))
  .count(4)
  .createMany();
```
:::

### Built-In `FakeData` Helpers (Java)

Java's `FakeData` uses an injected `Random` and the database's `InstantSource` clock with zero third-party dependencies:

- **People & handles:** `firstName()`, `lastName()`, `name()`, `username()`, `email()`, `uniqueEmail()`
- **Text & web:** `word()`, `words(count)`, `sentence(wordCount)`, `paragraph(sentences)`, `slug(wordCount)`, `url()`, `uuid()`
- **Numbers, choices & time:** `numberBetween(min, max)`, `booleanChance(probability)`, `oneOf(items...)` / `oneOf(List<T>)`, `pastInstant(Duration maxAgo)`, `futureInstant(Duration maxAhead)`

## Factory Relationships & Lifecycle Hooks (Java)

Java's `Factory<T>` includes first-class parent/child relationship wiring and hooks:

```java Java 27
// Attach to an existing saved parent model:
List<Post> posts = new PostFactory()
    .forModel(author, Post_.USER_ID)
    .count(3)
    .createMany();

// Create a parent on demand via another factory:
Post withNewAuthor = new PostFactory()
    .forFactory(new AuthorFactory().admin(), Post_.USER_ID)
    .create();

// Create child records automatically for each created parent:
Author prolific = new AuthorFactory()
    .has(new PostFactory().count(5), Post_.USER_ID)
    .create();

// Run callbacks after making Values or after persisting the model:
Author audited = new AuthorFactory()
    .afterMaking(values -> LOG.debug("building author {}", values.get(Author_.EMAIL)))
    .afterCreating(created -> Models.attach(created, "roles", writerRole.id()))
    .create();
```

## Database Seeders

Organize initial reference data and development fixtures into composable seeders.

- **Java 27:** Implement `Seeder` (`void run() throws Exception`) or build inline named seeders with `Seeder.of(name, body)`. Compose sub-seeders with `Seeder.call(...)` and register them explicitly in `DatabaseSeeders.of(defaultSeeder, extra...)`.
- **TypeScript:** Subclass `Seeder` or call `defineSeeder(name, (ctx) => ...)`. Inside `run(ctx)`, call `ctx.call(...)` for child seeders and `ctx.callOnce(...)` for idempotent shared seeders (such as roles or lookup tables) that should run at most once per seeding pass. Wrap an entire seeding pass in a transaction with `seeders.runInTransaction()`.

:::tabs
```java Java 27
import dev.tarva.database.seeding.DatabaseSeeders;
import dev.tarva.database.seeding.Seeder;

public final class RoleSeeder implements Seeder {
    @Override
    public void run() {
        Models.firstOrCreate(Role.class, Values.of(Role_.NAME, "admin"));
        Models.firstOrCreate(Role.class, Values.of(Role_.NAME, "writer"));
    }
}

public final class DatabaseSeeder implements Seeder {
    @Override
    public void run() throws Exception {
        Seeder.call(new RoleSeeder(), new AuthorSeeder());
    }
}

public final class AppSeeders {
    public static DatabaseSeeders all() {
        return DatabaseSeeders.of(
            new DatabaseSeeder(),   // default seeder for `db:seed` and `--seed`
            new RoleSeeder(),       // runnable individually via `--class=RoleSeeder`
            new AuthorSeeder());
    }
}
```
```ts TypeScript
import { DatabaseSeeders, Seeder, defineSeeder, type SeederContext } from "@tarvajs/database";

export class RoleSeeder extends Seeder {
  async run(ctx: SeederContext) {
    await ctx.db.table("roles").upsert({ name: "admin" }, ["name"]);
    await ctx.db.table("roles").upsert({ name: "writer" }, ["name"]);
  }
}

export const AuthorSeeder = defineSeeder("AuthorSeeder", async (ctx) => {
  // Ensures RoleSeeder runs at most once even if called by multiple seeders:
  await ctx.callOnce(RoleSeeder);
  await AuthorFactory.count(5).createMany({}, ctx.db);
});

export class DatabaseSeeder extends Seeder {
  async run(ctx: SeederContext) {
    await ctx.call([RoleSeeder, AuthorSeeder]);
  }
}

const seeders = new DatabaseSeeders(DatabaseSeeder);

// Run normally or atomically inside a single transaction:
await seeders.run();
await seeders.runInTransaction();

// Or invoke one-off seeders directly against a Database:
await DatabaseSeeders.call(db, RoleSeeder, AuthorSeeder);
```
:::

## Running Seeders from CLI & Tests

### CLI Commands (Java)

Register your seeders alongside migrations via `DatabaseCommands.register(console, () -> Migrations.ALL, AppSeeders::all)` (or `DatabaseCommands.registerSeeders(...)`):

```bash
# Scaffold new factories and seeders:
tarva make:factory PostFactory --model=Post
tarva make:seeder DatabaseSeeder

# Run the default seeder or a specific named seeder:
tarva db:seed
tarva db:seed --class=RoleSeeder
tarva db:seed --force                 # required when APP_ENV=production or unset

# Run migrations and seed in a single command:
tarva migrate --seed
tarva migrate:fresh --seed
```

### Seeding in Tests

Combine `RefreshDatabase` with your seeders and factories so reference data is seeded once while every test runs inside an isolated, automatically rolled-back transaction:

:::tabs
```java Java 27
private static final RefreshDatabase REFRESH = RefreshDatabase.of(Migrations.ALL);

@Test
void lists_seeded_posts() throws Exception {
    REFRESH.run(db, () -> {
        new RoleSeeder().run();
        Author author = new AuthorFactory().has(new PostFactory().count(3), Post_.USER_ID).create();
        assertEquals(3, Models.related(author, "posts", Post.class).count());
    });
}
```
```ts TypeScript
import { RefreshDatabase } from "@tarvajs/testing";

const refresh = new RefreshDatabase({
  db,
  migrate: async () => {
    await migrator.migrate();
  },
  seed: async () => {
    await DatabaseSeeders.call(db, RoleSeeder);
  },
});

await refresh.run(async () => {
  const author = await AuthorFactory.create();
  await PostFactory.count(3).createMany({ user_id: author.id });
  expect(await Posts.query().where("user_id", author.id).count()).toBe(3);
});
```
:::
