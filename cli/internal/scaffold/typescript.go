package scaffold

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// CreateTypeScript scaffolds a complete, runnable, testable Seroni TypeScript application
// targeting either Bun (Bun.serve / Bun AOT) or Node.js (uWebSockets.js with node:http fallback).
func CreateTypeScript(opts Options) (*Result, error) {
	name := strings.TrimSpace(opts.Name)
	if name == "" || !validAppNameRe.MatchString(name) {
		return nil, fmt.Errorf("invalid project name %q (use letters, digits, hyphens, or underscores)", name)
	}
	runtimeChoice := strings.ToLower(strings.TrimSpace(opts.Runtime))
	if runtimeChoice == "" {
		runtimeChoice = "bun"
	}
	if runtimeChoice != "bun" && runtimeChoice != "node" {
		return nil, fmt.Errorf("unsupported TypeScript runtime %q (expected bun or node)", runtimeChoice)
	}
	db := strings.ToLower(strings.TrimSpace(opts.Database))
	if db == "" {
		db = "sqlite"
	}
	if db != "sqlite" && db != "postgres" {
		return nil, fmt.Errorf("unsupported database %q (expected sqlite or postgres)", db)
	}

	targetDir := opts.TargetDir
	if targetDir == "" {
		targetDir = name
	}
	absTarget, err := filepath.Abs(targetDir)
	if err != nil {
		return nil, err
	}
	if entries, err := os.ReadDir(absTarget); err == nil && len(entries) > 0 && !opts.Force {
		return nil, fmt.Errorf("directory %s is not empty (pass --force to write anyway)", absTarget)
	}
	if err := os.MkdirAll(absTarget, 0o755); err != nil {
		return nil, err
	}

	appKey, err := GenerateAppKey()
	if err != nil {
		return nil, err
	}

	// Resolve package version specs (either local file: links when --seroni-dir is provided, or ^0.1.0).
	depSpec := func(pkg string) string {
		if opts.SeroniDir != "" {
			tsPkgDir := filepath.Join(opts.SeroniDir, "typescript", "packages", pkg)
			if st, err := os.Stat(tsPkgDir); err == nil && st.IsDir() {
				return "file:" + filepath.ToSlash(tsPkgDir)
			}
		}
		return "^0.1.0"
	}

	dbUrl := "sqlite:./storage/app.db"
	if db == "postgres" {
		dbUrl = fmt.Sprintf("postgres://postgres:postgres@127.0.0.1:5432/%s", strings.ReplaceAll(strings.ToLower(name), "-", "_"))
	}

	devCmd := "bun --watch src/main.ts"
	testCmd := "bun test"
	buildCmd := fmt.Sprintf("bun build src/main.ts --compile --bytecode --outfile dist/%s", name)
	if runtimeChoice == "node" {
		devCmd = "node --watch src/main.ts"
		testCmd = "node --test test/*.test.ts"
		buildCmd = "tsc"
	}

	overridesBlock := ""
	if opts.SeroniDir != "" {
		overridesBlock = fmt.Sprintf(`,
  "overrides": {
    "@seroni/async": %q,
    "@seroni/core": %q,
    "@seroni/database": %q,
    "@seroni/runtime": %q,
    "@seroni/runtime-bun": %q,
    "@seroni/runtime-node": %q,
    "@seroni/security": %q,
    "@seroni/testing": %q,
    "@seroni/ui": %q
  }`,
			depSpec("async"), depSpec("core"), depSpec("database"), depSpec("runtime"),
			depSpec("runtime-bun"), depSpec("runtime-node"), depSpec("security"), depSpec("testing"), depSpec("ui"))
	}

	pkgJSON := fmt.Sprintf(`{
  "name": %q,
  "version": "0.1.0",
  "private": true,
  "type": "module",
  "seroni": {
    "runtime": %q
  },
  "scripts": {
    "dev": %q,
    "test": %q,
    "typecheck": "tsc --noEmit",
    "build": %q
  },
  "dependencies": {
    "@seroni/async": %q,
    "@seroni/core": %q,
    "@seroni/database": %q,
    "@seroni/runtime": %q,
    "@seroni/security": %q,
    "@seroni/ui": %q
  },
  "devDependencies": {
    "@seroni/testing": %q,
    "@types/node": "^24.0.0",
    "typescript": "^5.8.3"
  }%s
}
`, name, runtimeChoice, devCmd, testCmd, buildCmd,
		depSpec("async"), depSpec("core"), depSpec("database"), depSpec("runtime"), depSpec("security"), depSpec("ui"), depSpec("testing"), overridesBlock)

	tsConfig := `{
  "compilerOptions": {
    "target": "ES2024",
    "module": "NodeNext",
    "moduleResolution": "NodeNext",
    "strict": true,
    "noUncheckedIndexedAccess": true,
    "skipLibCheck": true,
    "outDir": "dist",
    "rootDir": "src"
  },
  "include": ["src/**/*.ts"]
}
`

	envContent := fmt.Sprintf(`APP_NAME=%s
APP_ENV=local
APP_DEBUG=true
APP_KEY=%s
HTTP_HOST=127.0.0.1
HTTP_PORT=8000
DATABASE_URL=%s
`, name, appKey, dbUrl)

	appTS := fmt.Sprintf(`import { Application, Datastar, Env, SeroniResponse, healthCheck } from "@seroni/core";
import { Tracer } from "@seroni/async";
import { defaultServer, runtimeInfo } from "@seroni/runtime";
import { Kit, SeroniDashboard, UiAssets, html } from "@seroni/ui";

export function createApp(env: Env = Env.system()): Application {
  const tracer = new Tracer();
  const info = runtimeInfo();
  const dashboard = new SeroniDashboard({
    title: "%s Dashboard",
    runtimeName: info.runtime === "bun" ? "Bun" : "Node.js",
    healthProbes: { app: () => {} },
    tracer,
  });

  return Application.configure(env)
    .withServer(defaultServer())
    .withMiddleware((m) => {
      m.append(tracer.middleware());
    })
    .withRouting((r) => {
      UiAssets.mount(r);
      dashboard.mount(r);

      r.get("/up", healthCheck({ app: () => {} })).name("health");

      r.get("/", () =>
        Kit.page({
          title: "%s — Seroni TypeScript",
          body: Kit.appShell({
            brand: "%s",
            subtitle: ` + "`${info.runtime} (${info.preferredEngine})`" + `,
            nav: [
              { label: "Home", href: "/", active: true, icon: "home" },
              { label: "Dashboard", href: "/_seroni", icon: "activity" },
            ],
            content: Kit.card({
              title: "Welcome to Seroni TypeScript",
              subtitle: "Datastar 1.0.5 reactive hypermedia + dual-target Bun / Node.js engine",
              body: html` + "`" + `<div id="greeting">Ready on <strong>${info.preferredEngine}</strong>.</div>
                <div style="margin-top:1rem;">
                  ${Kit.button({ label: "Ping via Datastar SSE", datastarOnClick: "@get('/ping-sse')" })}
                </div>` + "`" + `,
            }),
          }),
        }),
      ).name("home");

      r.get("/ping-sse", (req) =>
        Datastar.stream(req, async (sse) => {
          await sse.patchElements('<div id="greeting">Live SSE reply from Seroni TypeScript!</div>');
        }),
      ).name("ping.sse");
    })
    .build();
}
`, name, name, name)

	// Avoid top-level await so `bun build --compile --bytecode` works out of the box!
	mainTS := `import { createApp } from "./app.js";

async function main(): Promise<void> {
  const app = createApp();
  const host = app.config.string("HTTP_HOST", "127.0.0.1");
  const port = app.config.int("HTTP_PORT", 8000);
  const running = await app.serve({ host, port });
  app.logger.info("Seroni TypeScript listening", {
    url: running.url,
    engine: running.engine,
  });

  const shutdown = async () => {
    await running.close();
    await app.close();
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

void main();
`

	testTS := `import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Env } from "@seroni/core";
import { TestClient } from "@seroni/testing";
import { createApp } from "../src/app.js";

describe("Seroni TypeScript starter app", () => {
  it("renders the home page, health check, dashboard, and Datastar SSE", async () => {
    const app = createApp(Env.of({ APP_ENV: "testing" }));
    const client = TestClient.of(app);

    (await client.get("/")).assertOk().assertSee("Welcome to Seroni TypeScript");
    (await client.getJson("/up")).assertOk().assertJsonPath("status", "ok");
    (await client.get("/_seroni")).assertOk().assertSee("System Overview");
    (await client.get("/ping-sse")).assertOk().assertSee("Live SSE reply from Seroni TypeScript!");

    await app.close();
  });
});
`

	gitignore := `node_modules/
dist/
storage/*.db
.env
`

	files := map[string]string{
		"package.json":  pkgJSON,
		"tsconfig.json": tsConfig,
		".env":          envContent,
		".env.example":  envContent,
		".gitignore":    gitignore,
		"src/app.ts":    appTS,
		"src/main.ts":   mainTS,
		"test/app.test.ts": testTS,
	}

	var written []string
	for rel, content := range files {
		full := filepath.Join(absTarget, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			return nil, err
		}
		if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
			return nil, err
		}
		written = append(written, rel)
	}

	return &Result{
		Dir:         absTarget,
		AppName:     name,
		BasePackage: runtimeChoice,
		AppKey:      appKey,
		Files:       written,
	}, nil
}
