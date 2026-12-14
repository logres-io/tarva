---
title: Directory Structure
lead: Predictable, Laravel-Go-inspired project layout across both Java 27 and TypeScript applications.
---

## Java 27 Application Layout

```text
myapp/
├── build.gradle.kts          # Uses dev.seroni:seroni-bom
├── settings.gradle.kts
├── .env / .env.example
├── seroni                    # POSIX shim invoking the seroni CLI
├── src/main/java/app/
│   ├── Main.java             # Entry point (delegates to Console)
│   ├── bootstrap/App.java    # Application.configure(...) wiring
│   ├── database/migrations/  # Forward-only migrations
│   ├── handlers/             # Route handlers (Posts, Comments, Auth)
│   ├── http/requests/        # @Input FormRequests with mandatory authorize()
│   ├── middleware/           # Custom HTTP middleware
│   ├── models/               # Immutable @Model records
│   ├── routes/               # Web.java & Api.java
│   └── services/             # Application services bound via ServiceKey
├── src/main/resources/views/ # JTE templates (optional when using Inertia)
└── src/test/java/app/        # JUnit 6 + TestClient integration tests
```

## TypeScript Application Layout

```text
myapp/
├── package.json              # "seroni": { "runtime": "bun" | "node" }
├── tsconfig.json             # strict: true, NodeNext ESM
├── .env / .env.example
├── src/
│   ├── app.ts                # createApp(env) factory (reused by tests)
│   ├── main.ts               # async function main() (Bun AOT safe!)
│   ├── models/               # defineModel(...) + defineQueries(...)
│   ├── routes/               # Modular route registrars
│   └── jobs/                 # Background queue handlers
└── test/
    └── app.test.ts           # Runs identically on `bun test` and `node --test`
```

:::note Why `async function main()` in TypeScript?
Bun's `--compile --bytecode` AOT compiler optimizes CommonJS bytecode snapshots without top-level `await`. Wrapping startup in `async function main()` ensures zero-friction compilation across Node, Bun, and Bun AOT.
:::
