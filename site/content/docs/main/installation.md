---
title: Installation
lead: Install the unified Seroni CLI and create your first Java 27 or TypeScript application in under a minute.
---

## Prerequisites

| Stack | Requirements |
|---|---|
| **Seroni Java** | JDK 27 (auto-downloaded via `seroni jdk --install` or `mise install`), Gradle 9.2 wrapper included |
| **Seroni TypeScript (Bun)** | Bun 1.3+ (native `Bun.serve`, `bun:sqlite`, `Bun.SQL`, and Bun AOT `--compile`) |
| **Seroni TypeScript (Node)** | Node.js 22.5+ / 26+ (native `uWebSockets.js` + `node:sqlite`) and `pnpm` |
| **Unified CLI** | Single native Go binary (`seroni`) — handles both Java and TypeScript projects automatically |

## Installing the Seroni CLI

Build the native `seroni` binary from the monorepo and place it on your `PATH`:

```sh
cd cli
go build -o /usr/local/bin/seroni ./cmd/seroni
seroni doctor
```

`seroni doctor` verifies your JDK 27, Bun, Node.js, Gradle wrapper, and detected project type.

## Creating Your First Project

Use `seroni new` to scaffold either a **Java 27** application or a **TypeScript** application:

:::tabs
```java Java 27
// Zero-Node Datastar 1.0.5 + 118-component Seroni UI Kit:
seroni new billing-portal --datastar

// Or Inertia v3 + React / Vue 3 / Svelte 5 + Tailwind:
seroni new shop --frontend=react --auth
seroni new shop --vue --database=postgres
seroni new shop --svelte
```
```ts TypeScript
// Bun / Bun AOT starter (Bun.serve + bun:sqlite / Bun.SQL):
seroni new edge-api --ts --runtime=bun

// Or Node.js starter (uWebSockets.js + node:sqlite / postgres.js):
seroni new edge-api --ts --runtime=node --database=postgres
```
:::

## Running the Development Server

Start the watch-mode server from inside your project directory. `seroni dev` automatically detects Java (`build.gradle.kts`) vs TypeScript (`package.json`):

```sh
cd billing-portal
seroni dev
```

Your application boots on `http://127.0.0.1:8000` with the built-in operational dashboard at `/_seroni` and health check at `/up`.

:::tip Running Tests
Run `seroni test` in any Seroni project — it invokes JUnit 6 for Java projects and `bun test` or `node --test` for TypeScript projects automatically.
:::
