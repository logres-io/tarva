---
title: Installation
lead: Install the unified Tarva CLI and create your first Java 27 or TypeScript application in under a minute.
---

## Prerequisites

| Stack | Requirements |
|---|---|
| **Tarva Java** | JDK 27 (auto-downloaded via `tarva jdk --install` or `mise install`), Gradle 9.2 wrapper included |
| **Tarva TypeScript (Bun)** | Bun 1.3+ (native `Bun.serve`, `bun:sqlite`, `Bun.SQL`, and Bun AOT `--compile`) |
| **Tarva TypeScript (Node)** | Node.js 22.5+ / 24+ (native `uWebSockets.js` + `node:sqlite`) and `pnpm` |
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

Every release tag publishes the Java modules and the `tarva-bom` platform to GitHub Packages as the tag's version (`v0.5.2` -> `0.5.2`). GitHub Packages asks for a token even for public packages: create a classic personal access token with the `read:packages` scope and put it in `~/.gradle/gradle.properties`:

```properties
GitHubPackagesUsername=<your GitHub username>
GitHubPackagesPassword=<token with read:packages>
```

Then add the repository and import the BOM, which pins every Tarva module to one version:

```kotlin
// build.gradle.kts
repositories {
    mavenCentral()
    maven("https://maven.pkg.github.com/logres-io/tarva") {
        name = "GitHubPackages"
        credentials(PasswordCredentials::class)
    }
}

dependencies {
    implementation(platform("dev.tarva:tarva-bom:0.5.2"))
    implementation("dev.tarva:tarva-core")
    implementation("dev.tarva:tarva-http-vertx")
    implementation("dev.tarva:tarva-console")
    annotationProcessor(platform("dev.tarva:tarva-bom:0.5.2"))
    annotationProcessor("dev.tarva:tarva-processor")
    testImplementation("dev.tarva:tarva-testing")
}
```

In CI, set `ORG_GRADLE_PROJECT_GitHubPackagesUsername` and `ORG_GRADLE_PROJECT_GitHubPackagesPassword` instead; in GitHub Actions the workflow's `GITHUB_TOKEN` with `packages: read` works when the repository has been granted access to the package.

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

Your application boots on `http://127.0.0.1:8000` with the built-in operational dashboard at `/_tarva` and health check at `/up`.

:::tip Running Tests
Run `tarva test` in any Tarva project — it invokes JUnit 6 for Java projects and `bun test` or `node --test` for TypeScript projects automatically.
:::
