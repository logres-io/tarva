---
title: Seeding & Factories
lead: Generate realistic, deterministic test records and seed databases cleanly with composable model factories.
---

## Model Factories

Compose immutable factory states with `.state(...)` and `.count(n)`:

:::tabs
```java Java 27
Factory<Author> authorFactory = Factory.of(Author.class, seq -> Values.of(
    Author_.NAME, "Author " + seq,
    Author_.EMAIL, "author" + seq + "@seroni.dev"
));

List<Author> authors = authorFactory.count(5).createMany();
```
```ts TypeScript
const AuthorFactory = defineFactory(Authors, (seq) => ({
  name: `Author ${seq}`,
  email: `author${seq}@seroni.dev`,
}));

const authors = await AuthorFactory.count(5).createMany();
```
:::

Run registered seeders in Java via `seroni db:seed` or `seroni migrate --seed`.
