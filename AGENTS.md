# Working rules for Tarva

Monorepo containing **Tarva Java** (`java/`, Java 27 + Vert.x 5 + Gradle), **Tarva TypeScript**
(`typescript/`, dual-target Bun + Node.js/uWebSockets.js), the **Tarva CLI** (`cli/`, Go), an
experimental **Tarva Blood** (`blood/`, Blood 0.0.22), and the versioned
**website & documentation** (`site/`, Bun build deployed to <https://tarva.logres.io>).

## Java style & `var` guidelines

Follow modern Java 27 idioms (records, sealed interfaces, pattern-matching `switch`, `ScopedValue`,
virtual threads, Markdown `///` Javadoc, and `@ValueBased` on every record in `tarva-*`).

For local variable type inference (`var`), follow OpenJDK's LVTI guidelines:

- **Framework internals (`java/tarva-*/src/main/java/`)**: prefer **explicit local types** so git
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
    - `WorkflowInstance instance = Workflows.start("order-fulfillment", orderId)`
    - `ClientResponse res = Http.withToken(...)...post(...)`

## Error handling & Result conventions

Tarva follows **Laravel's exception-driven model** in both Java and TypeScript. Do **not** introduce
a generic `Result<T, E>` wrapper into Tarva's core HTTP, ORM, auth, validation, or controller APIs:

- **Control-flow failures throw** (`HttpException` / `abort(...)`, `ValidationException`,
  `AuthorizationException`, `ModelNotFoundException`, etc.) and bubble to the central
  `ExceptionHandler` so controllers stay flat and Laravel-like.
- **Return non-throwing values only where branching is normal**: `find()` (`Optional`/`null`) vs
  `findOrFail()` (throws), `Http` returning `Response` (`res.ok()`, `res.failed()`, opt-in
  `res.throw()`), `Gate.allows()` vs `Gate.authorize()`, `Validator.fails()` vs `request.validate()`.
- Keep Tarva's exception hierarchy small, typed, and `instanceof`-friendly so the exception handler
  (and callers that explicitly catch) can narrow reliably in TypeScript without typed throws.

## Documentation & versioning

- Docs live in `site/content/docs/main/` and version snapshots (e.g. `site/content/docs/0.1/`).
  Keep shared pages synchronized across active versions unless documenting a version-specific change.
- Build and verify the site with `cd site && bun scripts/build.ts`.
- Never copy-paste Laravel prose; keep navigation familiar while authoring original Tarva docs.

## Build & test

- **Tarva Java**: `cd java && mise exec -- ./gradlew test --console=plain`
- **Tarva TypeScript**: `cd typescript && pnpm run typecheck && pnpm run test:bun && pnpm run test:node`
- **Tarva CLI**: `cd cli && go test ./...`
- **Tarva Blood** (experimental): `cd blood && blood check && blood test`
- **Coding-agent skills**: after changing a public API, update the shipped guides:
  `java/tarva-console/.../EmbeddedDocs.java` (Java), `cli/internal/scaffold/skills/blood.md` (Blood) and `cli/internal/scaffold/skills/typescript.md` (TypeScript).
  The generators in `cli/internal/tsgen` write code against the TypeScript API, so check those too
- **Site**: `cd site && bun scripts/build.ts`
