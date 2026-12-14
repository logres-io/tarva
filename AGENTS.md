# Working rules for Seroni

Monorepo containing **Seroni Java** (`java/`, Java 27 + Vert.x 5 + Gradle), **Seroni TypeScript**
(`typescript/`, dual-target Bun + Node.js/uWebSockets.js), the **Seroni CLI** (`cli/`, Go), and the
versioned **website & documentation** (`site/`, Bun build deployed to <https://seroni.logres.io>).

## Java style & `var` guidelines

Follow modern Java 27 idioms (records, sealed interfaces, pattern-matching `switch`, `ScopedValue`,
virtual threads, Markdown `///` Javadoc, and `@ValueBased` on every record in `seroni-*`).

For local variable type inference (`var`), follow OpenJDK's LVTI guidelines:

- **Framework internals (`java/seroni-*/src/main/java/`)**: prefer **explicit local types** so git
  diffs, interface contracts (`List<T>`, `QueueDriver`), and nullability remain clear without an IDE.
  Use `var` selectively for noisy nested generics (`for (var entry : map.entrySet())`) or obvious
  constructors.
- **Docs, examples, and starter templates (`site/content/docs/`, `cli/`)**:
  - **Use `var`** on constructors and self-named factories/builders where the RHS literally names
    the returned type:
    - `var enc = new Encrypter(...)`
    - `var passport = new PassportServer(...)`
    - `var app = Application.configure(env)...build()`
    - `var client = TestClient.of(app)`
    - `var kp = SigningKeyPair.generate(...)` / `var ring = SigningKeyRing.of(kp)`
  - **Keep explicit types** on API, query, and factory calls where the snippet teaches what the API
    returns (`T` vs `Optional<T>` vs `List<T>` vs `Page<T>` vs result wrappers):
    - `Order order = Models.create(Order.class, attrs)`
    - `Page<Post> page = Models.query(Post.class)...paginate(15)`
    - `List<Post> posts = Models.query(Post.class)...get()`
    - `Principal principal = Auth.require()`
    - `WorkflowResult<String> res = Workflows.run(...)`
    - `HttpResponse res = Http.withToken(...)...post(...)`

## Documentation & versioning

- Docs live in `site/content/docs/main/` and version snapshots (e.g. `site/content/docs/0.1/`).
  Keep shared pages synchronized across active versions unless documenting a version-specific change.
- Build and verify the site with `cd site && bun scripts/build.ts`.
- Never copy-paste Laravel prose; keep navigation familiar while authoring original Seroni docs.

## Build & test

- **Seroni Java**: `cd java && mise exec -- ./gradlew test --console=plain`
- **Seroni TypeScript**: `cd typescript && pnpm run typecheck && pnpm run test:bun && pnpm run test:node`
- **Seroni CLI**: `cd cli && go test ./...`
- **Site**: `cd site && bun scripts/build.ts`
