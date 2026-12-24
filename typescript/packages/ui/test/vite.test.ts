import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { Application, Env, TarvaResponse } from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";
import { Inertia, SafeHtml, Vite, ViteException, inertiaMiddleware } from "@tarvajs/ui";

function withTempDir<T>(fn: (dir: string) => T | Promise<T>): Promise<T> {
  const dir = mkdtempSync(path.join(tmpdir(), "tarva-vite-test-"));
  return Promise.resolve()
    .then(() => fn(dir))
    .finally(() => {
      rmSync(dir, { recursive: true, force: true });
    });
}

describe("@tarvajs/ui — Vite HMR, Production Manifest, Preloads, CSP Nonce, and Inertia Versioning", () => {
  it("detects public/hot HMR dev server, emits @vite/client + entry tags + reactRefresh with CSP nonce", async () => {
    await withTempDir((dir) => {
      writeFileSync(path.join(dir, "hot"), "http://localhost:5173///\n", "utf8");

      const vite = new Vite({ publicDir: dir }).withCspNonce("nonce-dev-123");
      assert.equal(vite.isRunningHot(), true);
      assert.equal(vite.hotUrl(), "http://localhost:5173");
      assert.equal(vite.version(), "");

      const tags = vite.tags("resources/css/app.css", "resources/js/app.tsx");
      assert.ok(tags instanceof SafeHtml);
      assert.equal(
        tags.value,
        [
          '<script type="module" src="http://localhost:5173/@vite/client" nonce="nonce-dev-123"></script>',
          '<link rel="stylesheet" href="http://localhost:5173/resources/css/app.css" nonce="nonce-dev-123">',
          '<script type="module" src="http://localhost:5173/resources/js/app.tsx" nonce="nonce-dev-123"></script>',
        ].join("\n"),
      );

      const refresh = vite.reactRefresh().value;
      assert.ok(refresh.includes('<script type="module" nonce="nonce-dev-123">'));
      assert.ok(refresh.includes("http://localhost:5173/@react-refresh"));
      assert.ok(refresh.includes("window.__vite_plugin_react_preamble_installed__ = true"));

      assert.equal(vite.asset("/resources/images/logo.png"), "http://localhost:5173/resources/images/logo.png");
    });
  });

  it("reads .vite/manifest.json in production, recursively collects CSS + modulepreload chunks, applies integrity & nonce, and computes SHA-256 version", async () => {
    await withTempDir((dir) => {
      const manifestDir = path.join(dir, "build", ".vite");
      mkdirSync(manifestDir, { recursive: true });

      const manifestObj = {
        "resources/js/app.tsx": {
          file: "assets/app-abc123.js",
          isEntry: true,
          css: ["assets/app-abc123.css"],
          imports: ["_vendor-def456.js", "_shared-ghi789.js"],
          integrity: "sha384-APP",
        },
        "_vendor-def456.js": {
          file: "assets/vendor-def456.js",
          css: ["assets/vendor-def456.css"],
          imports: ["_shared-ghi789.js"],
          integrity: "sha384-VENDOR",
        },
        "_shared-ghi789.js": {
          file: "assets/shared-ghi789.js",
          css: ["assets/shared-ghi789.css"],
          // Deliberate cycle back to _vendor to prove cycle safety
          imports: ["_vendor-def456.js"],
        },
        "assets/app-abc123.css": {
          file: "assets/app-abc123.css",
          integrity: "sha384-APPCSS",
        },
        "resources/images/logo.svg": {
          file: "assets/logo-999.svg",
        },
      };

      const rawManifest = JSON.stringify(manifestObj, null, 2);
      const manifestFile = path.join(manifestDir, "manifest.json");
      writeFileSync(manifestFile, rawManifest, "utf8");

      const expectedSha256 = createHash("sha256").update(Buffer.from(rawManifest, "utf8")).digest("hex");

      const vite = Vite.of(dir).withCspNonce("prod-nonce-xyz");
      assert.equal(vite.isRunningHot(), false);
      assert.equal(vite.manifestPath, manifestFile);
      assert.equal(vite.version(), expectedSha256);
      assert.equal(vite.manifestHash(), expectedSha256);
      assert.equal(vite.reactRefresh().value, "");
      assert.equal(vite.asset("resources/images/logo.svg"), "/build/assets/logo-999.svg");

      const html = vite.tags("resources/js/app.tsx").value;
      const lines = html.split("\n");

      // Imported chunk CSS must precede entry's own CSS so entry styles win the cascade
      assert.deepEqual(lines, [
        '<link rel="stylesheet" href="/build/assets/shared-ghi789.css" nonce="prod-nonce-xyz">',
        '<link rel="stylesheet" href="/build/assets/vendor-def456.css" nonce="prod-nonce-xyz">',
        '<link rel="stylesheet" href="/build/assets/app-abc123.css" integrity="sha384-APPCSS" nonce="prod-nonce-xyz">',
        '<link rel="modulepreload" href="/build/assets/vendor-def456.js" integrity="sha384-VENDOR" nonce="prod-nonce-xyz">',
        '<link rel="modulepreload" href="/build/assets/shared-ghi789.js" nonce="prod-nonce-xyz">',
        '<script type="module" src="/build/assets/app-abc123.js" integrity="sha384-APP" nonce="prod-nonce-xyz"></script>',
      ]);

      // Unknown entry throws ViteException
      assert.throws(() => vite.tags("resources/js/missing.tsx"), ViteException);
      assert.throws(() => vite.asset("resources/images/missing.png"), ViteException);
    });
  });

  it("falls back to legacy build/manifest.json, supports empty buildDirectory, request-scoped Vite.withCspNonce, and Inertia 409 version reloads", async () => {
    await withTempDir(async (dir) => {
      const legacyManifestPath = path.join(dir, "manifest.json");
      const v1Content = JSON.stringify({
        "src/main.ts": { file: "assets/main-v1.js", isEntry: true },
      });
      writeFileSync(legacyManifestPath, v1Content, "utf8");

      const vite = Vite.of(dir).withBuildDirectory("");
      assert.equal(vite.manifestPath, legacyManifestPath);
      const v1Hash = vite.version();
      assert.equal(v1Hash.length, 64);

      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withServices(Vite.KEY, () => vite)
        .withMiddleware((m) =>
          m.append(
            inertiaMiddleware({
              vite,
            }),
          ),
        )
        .withRouting((r) => {
          r.get("/nonce-tags", () => {
            Vite.withCspNonce("req-nonce-777");
            return TarvaResponse.html(Vite.current().tags("src/main.ts").value);
          });
          r.get("/dashboard", (req) => Inertia.render(req, "Dashboard", { ok: true }));
        })
        .build();

      const client = TestClient.of(app);

      // Request-scoped CSP nonce + empty buildDirectory URL (no double leading slash)
      const nonceRes = await client.get("/nonce-tags");
      nonceRes.assertOk();
      assert.equal(
        nonceRes.text(),
        '<script type="module" src="/assets/main-v1.js" nonce="req-nonce-777"></script>',
      );

      // Matching version succeeds
      const okVisit = await client
        .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": v1Hash })
        .get("/dashboard");
      okVisit.assertOk().assertJsonPath("version", v1Hash);

      // Rebuild manifest -> hash changes -> stale client gets 409 X-Inertia-Location reload
      const v2Content = JSON.stringify({
        "src/main.ts": { file: "assets/main-v2.js", isEntry: true },
      });
      writeFileSync(legacyManifestPath, v2Content, "utf8");
      const v2Hash = vite.version();
      assert.notEqual(v2Hash, v1Hash);

      const staleVisit = await client
        .withHeaders({ "X-Inertia": "true", "X-Inertia-Version": v1Hash })
        .get("/dashboard");
      staleVisit
        .assertStatus(409)
        .assertHeader("X-Inertia-Location", "/dashboard")
        .assertHeader("X-Inertia-Version", v2Hash);

      await app.close();
    });
  });
});
