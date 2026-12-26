---
title: Installation
lead: Install the unified Tarva CLI and create your first Java 27 or TypeScript application in under a minute.
---

## Prerequisites

| Stack | Requirements |
|---|---|
| **Tarva Java** | JDK 27 (auto-downloaded via `tarva jdk --install` or `mise install`), Gradle 9.2 wrapper included |
| **Tarva TypeScript (Bun)** | Bun 1.3+ (native `Bun.serve`, `bun:sqlite`, `Bun.SQL`, and Bun AOT `--compile`) |
| **Tarva TypeScript (Node)** | Node.js 22.18+ / 24+ (native `uWebSockets.js` + `node:sqlite`) and `pnpm` |
| **Unified CLI** | Single native Go binary (`tarva`) — handles both Java and TypeScript projects automatically |

## Installing the Tarva CLI

Install the prebuilt native `tarva` binary with one command (verifies SHA-256 checksums automatically):

**macOS & Linux:**

```sh
curl -fsSL https://tarva.logres.io/install.sh | sh
```

**Windows (PowerShell):**

```powershell
irm https://tarva.logres.io/install.ps1 | iex
```

Verify your toolchain:

```sh
tarva version
tarva doctor
```

`tarva doctor` verifies your JDK 27, Bun, Node.js, Gradle wrapper, and detected project type.

### Direct Binary Downloads

All prebuilt binaries are published on [GitHub Releases](https://github.com/logres-io/tarva/releases/latest):

| Platform | Architecture | Download |
|---|---|---|
| **macOS** | Apple Silicon (`arm64`) | [tarva_darwin_arm64.tar.gz](https://github.com/logres-io/tarva/releases/latest/download/tarva_darwin_arm64.tar.gz) |
| **macOS** | Intel (`amd64`) | [tarva_darwin_amd64.tar.gz](https://github.com/logres-io/tarva/releases/latest/download/tarva_darwin_amd64.tar.gz) |
| **Linux** | x86_64 (`amd64`) | [tarva_linux_amd64.tar.gz](https://github.com/logres-io/tarva/releases/latest/download/tarva_linux_amd64.tar.gz) |
| **Linux** | ARM64 (`arm64`) | [tarva_linux_arm64.tar.gz](https://github.com/logres-io/tarva/releases/latest/download/tarva_linux_arm64.tar.gz) |
| **Windows** | x86_64 (`amd64`) | [tarva_windows_amd64.zip](https://github.com/logres-io/tarva/releases/latest/download/tarva_windows_amd64.zip) |
| **Checksums** | SHA-256 | [checksums.txt](https://github.com/logres-io/tarva/releases/latest/download/checksums.txt) |

### Building from Source

If you prefer to build directly from the repository with Go 1.24+:

```sh
git clone https://github.com/logres-io/tarva.git
cd tarva/cli
go build -o /usr/local/bin/tarva ./cmd/tarva
tarva doctor
```

## Adding Tarva Java to an Existing Gradle Project

Tarva Java is on Maven Central under the group `io.logres.tarva`, so no extra repository or credentials are needed. Import the BOM, which pins every Tarva module to one version, and leave the module versions out:

```kotlin
// build.gradle.kts
repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("io.logres.tarva:tarva-bom:0.10.0"))
    implementation("io.logres.tarva:tarva-core")
    implementation("io.logres.tarva:tarva-http-vertx")
    implementation("io.logres.tarva:tarva-console")
    annotationProcessor(platform("io.logres.tarva:tarva-bom:0.10.0"))
    annotationProcessor("io.logres.tarva:tarva-processor")
    testImplementation("io.logres.tarva:tarva-testing")
}
```

The Java packages stay `dev.tarva.*`; only the Maven group is `io.logres.tarva`. Every release tag publishes the same version to Maven Central (`v0.6.0` -> `0.6.0`) and, for existing setups, to GitHub Packages (`https://maven.pkg.github.com/logres-io/tarva`, which needs a token with `read:packages`). Releases before 0.6.0 were published to GitHub Packages only, under the old group `dev.tarva`.

To work against a local checkout instead, add `includeBuild("../tarva/java")` to `settings.gradle.kts`: Gradle builds Tarva from source in place of the published modules.

## Creating Your First Project

Use `tarva new` to scaffold either a **Java 27** application or a **TypeScript** application:

:::tabs
```java Java 27
// Zero-Node Datastar 1.0.5 + 118-component Tarva UI Kit:
tarva new billing-portal --datastar

// Or Inertia v3 + React / Vue 3 / Svelte 5 + Tailwind:
tarva new shop --frontend=react --auth
tarva new shop --vue --database=postgres
tarva new shop --svelte
```
```ts TypeScript
// Bun / Bun AOT starter (Bun.serve + bun:sqlite / Bun.SQL):
tarva new edge-api --ts --runtime=bun

// Or Node.js starter (uWebSockets.js + node:sqlite / postgres.js):
tarva new edge-api --ts --runtime=node --database=postgres
```
:::

## Running the Development Server

Start the watch-mode server from inside your project directory. `tarva dev` automatically detects Java (`build.gradle.kts`) vs TypeScript (`package.json`):

```sh
cd billing-portal
tarva dev
```

In a TypeScript project, run `bun install` or `pnpm install` first, then `tarva migrate` to create the tables.

Your application boots on `http://127.0.0.1:8000` with the built-in operational dashboard at `/_tarva` and health check at `/up`.

:::tip Running Tests
Run `tarva test` in any Tarva project — it invokes JUnit 6 for Java projects and `bun test` or `node --test` for TypeScript projects automatically.
:::
