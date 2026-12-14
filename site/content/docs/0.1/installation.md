---
title: Installation
lead: Install the unified Seroni CLI and create your first Java 27 or TypeScript application in under a minute.
---

## Prerequisites

| Stack | Requirements |
|---|---|
| **Seroni Java** | JDK 27 (auto-downloaded via `seroni jdk --install` or `mise install`), Gradle 9.2 wrapper included |
| **Seroni TypeScript (Bun)** | Bun 1.3+ (native `Bun.serve`, `bun:sqlite`, `Bun.SQL`, and Bun AOT `--compile`) |
| **Seroni TypeScript (Node)** | Node.js 22.5+ / 24+ (native `uWebSockets.js` + `node:sqlite`) and `pnpm` |
| **Unified CLI** | Single native Go binary (`seroni`) — handles both Java and TypeScript projects automatically |

## Installing the Seroni CLI

Install the prebuilt native `seroni` binary with one command (verifies SHA-256 checksums automatically):

**macOS & Linux:**

```sh
curl -fsSL https://seroni.logres.io/install.sh | sh
```

**Windows (PowerShell):**

```powershell
irm https://seroni.logres.io/install.ps1 | iex
```

Verify your toolchain:

```sh
seroni version
seroni doctor
```

`seroni doctor` verifies your JDK 27, Bun, Node.js, Gradle wrapper, and detected project type.

### Direct Binary Downloads

All prebuilt binaries are published on [GitHub Releases](https://github.com/logres-io/seroni/releases/latest):

| Platform | Architecture | Download |
|---|---|---|
| **macOS** | Apple Silicon (`arm64`) | [seroni_darwin_arm64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_darwin_arm64.tar.gz) |
| **macOS** | Intel (`amd64`) | [seroni_darwin_amd64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_darwin_amd64.tar.gz) |
| **Linux** | x86_64 (`amd64`) | [seroni_linux_amd64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_linux_amd64.tar.gz) |
| **Linux** | ARM64 (`arm64`) | [seroni_linux_arm64.tar.gz](https://github.com/logres-io/seroni/releases/latest/download/seroni_linux_arm64.tar.gz) |
| **Windows** | x86_64 (`amd64`) | [seroni_windows_amd64.zip](https://github.com/logres-io/seroni/releases/latest/download/seroni_windows_amd64.zip) |
| **Checksums** | SHA-256 | [checksums.txt](https://github.com/logres-io/seroni/releases/latest/download/checksums.txt) |

### Building from Source

If you prefer to build directly from the repository with Go 1.24+:

```sh
git clone https://github.com/logres-io/seroni.git
cd seroni/cli
go build -o /usr/local/bin/seroni ./cmd/seroni
seroni doctor
```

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
