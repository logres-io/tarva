import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, symlink, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import {
  Application,
  Config,
  DailyFileLogSink,
  Env,
  FileLogSink,
  Logger,
  MutableClock,
  PublicFiles,
  StackLogSink,
  TarvaRequest,
  TarvaResponse,
  UploadedFile,
  encodeMultipartFormData,
  inertiaMount,
  publicFiles,
  sniffMimeType,
  type LogSink,
  type UploadStorageDisk,
} from "@tarvajs/core";

describe("@tarvajs/core — Routing, UploadedFile, PublicFiles & Log Sinks Parity", () => {
  describe("router.singleton & router.apiSingleton", () => {
    it("registers default singleton routes (show, edit, update), creatable, destroyable, only/except, middleware, and names", async () => {
      const trace: string[] = [];
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => {
          m.alias("tag", async (req, next) => {
            trace.push(`mw:${req.path}`);
            return next(req);
          });
        })
        .withRouting((r) => {
          r.singleton(
            "/profile",
            {
              show: () => TarvaResponse.text("show-profile"),
              edit: () => TarvaResponse.text("edit-profile"),
              update: () => TarvaResponse.text("update-profile"),
              create: () => TarvaResponse.text("create-profile"),
              store: () => TarvaResponse.text("store-profile", 201),
              destroy: () => TarvaResponse.noContent(),
            },
            { middleware: ["tag"], name: "account.profile" },
          );

          r.singleton(
            "/billing",
            {
              show: () => TarvaResponse.text("billing-show"),
              create: () => TarvaResponse.text("billing-create"),
              store: () => TarvaResponse.text("billing-store", 201),
              edit: () => TarvaResponse.text("billing-edit"),
              update: () => TarvaResponse.text("billing-update"),
              destroy: () => TarvaResponse.noContent(),
            },
            { creatable: true, destroyable: true },
          );

          r.apiSingleton(
            "teams.settings",
            {
              show: (req) => TarvaResponse.json({ team: req.param("team"), action: "show" }),
              create: () => TarvaResponse.text("should-not-exist"),
              edit: () => TarvaResponse.text("should-not-exist"),
              store: (req) => TarvaResponse.json({ team: req.param("team"), action: "store" }, 201),
              update: (req) => TarvaResponse.json({ team: req.param("team"), action: "update" }),
              destroy: () => TarvaResponse.noContent(),
            },
            { creatable: true, destroyable: true },
          );

          r.singleton(
            "/limited",
            {
              show: () => TarvaResponse.text("limited-show"),
              edit: () => TarvaResponse.text("limited-edit"),
              update: () => TarvaResponse.text("limited-update"),
            },
            { only: ["show"] },
          );
        })
        .build();

      // Default singleton has show, edit, update — NOT create/store/destroy
      assert.equal(app.routes().url("account.profile.show"), "/profile");
      assert.equal(app.routes().url("account.profile.edit"), "/profile/edit");
      assert.equal(app.routes().url("account.profile.update"), "/profile");
      assert.throws(() => app.routes().url("account.profile.store"));
      assert.throws(() => app.routes().url("account.profile.destroy"));

      const showRes = await app.handle(TarvaRequest.of("GET", "/profile"));
      assert.equal(showRes.status, 200);
      assert.equal(await showRes.bodyText(), "show-profile");
      assert.deepEqual(trace, ["mw:/profile"]);

      assert.equal((await app.handle(TarvaRequest.of("GET", "/profile/edit"))).status, 200);
      assert.equal((await app.handle(TarvaRequest.of("PATCH", "/profile"))).status, 200);
      assert.equal((await app.handle(TarvaRequest.of("POST", "/profile"))).status, 405);
      assert.equal((await app.handle(TarvaRequest.of("DELETE", "/profile"))).status, 405);

      // Creatable + destroyable singleton registers all 6 actions
      assert.equal((await app.handle(TarvaRequest.of("GET", "/billing/create"))).status, 200);
      assert.equal((await app.handle(TarvaRequest.of("POST", "/billing"))).status, 201);
      assert.equal((await app.handle(TarvaRequest.of("DELETE", "/billing"))).status, 204);

      // apiSingleton omits create and edit, supports nested dot notation
      assert.equal(app.routes().url("teams.settings.show", { team: "42" }), "/teams/42/settings");
      assert.equal(app.routes().url("teams.settings.store", { team: "42" }), "/teams/42/settings");
      assert.throws(() => app.routes().url("teams.settings.create", { team: "42" }));
      assert.throws(() => app.routes().url("teams.settings.edit", { team: "42" }));

      const apiShow = await app.handle(TarvaRequest.of("GET", "/teams/42/settings"));
      assert.deepEqual(JSON.parse(await apiShow.bodyText()), { team: "42", action: "show" });
      assert.equal((await app.handle(TarvaRequest.of("GET", "/teams/42/settings/edit"))).status, 404);

      // only: ["show"] restricts routes
      assert.equal((await app.handle(TarvaRequest.of("GET", "/limited"))).status, 200);
      assert.equal((await app.handle(TarvaRequest.of("GET", "/limited/edit"))).status, 404);
    });
  });

  describe("router.view & router.inertia", () => {
    it("writes the page where Inertia 3 clients look for it, and text cannot end the script", () => {
      const page = { component: "A", props: { bio: "</script><img src=x onerror=alert(1)> & \u2028" } };
      const html = inertiaMount(page);
      const found = /^<script data-page="app" type="application\/json">([^<]*)<\/script><div id="app"><\/div>$/.exec(html);
      assert.deepEqual(JSON.parse(found![1]!), page);
      assert.ok(!html.includes("&"));
    });

    it("renders template strings with escaped interpolation, renderer functions, and Inertia HTML/JSON responses", async () => {
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withRouting((r) => {
          r.view("/welcome", "<h1>Hello {{ user.name }}</h1>", {
            user: { name: "<Ada>" },
          }).name("welcome");
          r.view("/dynamic", (data, req) => `<p>${String(data["prefix"])}:${req.query("q") ?? ""}</p>`, {
            prefix: "Search",
          });
          r.inertia("/about", "About/Index", { title: "About Tarva", versionNum: () => 3 });
          r.inertia("/user/{id}", "Users/Show", (req) => ({ id: req.param("id") }));
        })
        .build();

      const viewRes = await app.handle(TarvaRequest.of("GET", "/welcome"));
      assert.equal(viewRes.status, 200);
      assert.equal(viewRes.header("content-type"), "text/html; charset=utf-8");
      assert.equal(await viewRes.bodyText(), "<h1>Hello &lt;Ada&gt;</h1>");

      const dynRes = await app.handle(TarvaRequest.of("GET", "/dynamic?q=hello"));
      assert.equal(await dynRes.bodyText(), "<p>Search:hello</p>");

      // Initial HTML Inertia request
      const htmlInertia = await app.handle(TarvaRequest.of("GET", "/about"));
      assert.equal(htmlInertia.status, 200);
      assert.equal(htmlInertia.header("vary"), "X-Inertia");
      const htmlText = await htmlInertia.bodyText();
      assert.match(htmlText, /<script data-page="app" type="application\/json">/);
      assert.match(htmlText, /About\/Index/);

      // X-Inertia JSON request
      const jsonInertia = await app.handle(
        TarvaRequest.of("GET", "/about", { headers: { "X-Inertia": "true" } }),
      );
      assert.equal(jsonInertia.status, 200);
      assert.equal(jsonInertia.header("x-inertia"), "true");
      assert.equal(jsonInertia.header("vary"), "X-Inertia");
      assert.deepEqual(JSON.parse(await jsonInertia.bodyText()), {
        component: "About/Index",
        props: { title: "About Tarva", versionNum: 3 },
        url: "/about",
        version: "1",
      });

      const paramInertia = await app.handle(
        TarvaRequest.of("GET", "/user/99?tab=posts", { headers: { "X-Inertia": "true" } }),
      );
      const page = JSON.parse(await paramInertia.bodyText()) as {
        component: string;
        props: Record<string, unknown>;
        url: string;
      };
      assert.equal(page.component, "Users/Show");
      assert.deepEqual(page.props, { id: "99" });
      assert.equal(page.url, "/user/99?tab=posts");
    });
  });

  describe("UploadedFile & TarvaRequest multipart helpers", () => {
    it("sniffs magic bytes for PNG/JPEG/GIF/WebP/PDF/ZIP/text, generates fake images, stores files, and parses multipart requests", async () => {
      // Magic-byte sniffing
      const png = UploadedFile.fakeImage("avatar.png", 64, 32);
      assert.equal(png.mimeType, "image/png");
      assert.equal(png.isImage(), true);
      assert.equal(png.extension(), "png");
      assert.equal(png.filename, "avatar.png");
      assert.equal(png.originalName, "avatar.png");
      assert.ok(png.size > 24);
      // Verify PNG IHDR encodes exact 64x32 dimensions
      const view = new DataView(png.bytes.buffer, png.bytes.byteOffset, png.bytes.byteLength);
      assert.equal(view.getUint32(16, false), 64);
      assert.equal(view.getUint32(20, false), 32);

      const jpeg = UploadedFile.fake("photo.jpg", new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00]));
      assert.equal(jpeg.mimeType, "image/jpeg");
      assert.equal(jpeg.isImage(), true);

      const gif = UploadedFile.fake("anim.gif", "GIF89a\x01\x00\x01\x00");
      assert.equal(gif.mimeType, "image/gif");

      const webpBytes = new Uint8Array(12);
      webpBytes.set(new TextEncoder().encode("RIFF"), 0);
      webpBytes.set(new TextEncoder().encode("WEBP"), 8);
      assert.equal(sniffMimeType(webpBytes), "image/webp");

      const pdf = UploadedFile.fake("doc.pdf", 128);
      assert.equal(pdf.mimeType, "application/pdf");
      assert.equal(pdf.size, 128);
      assert.equal(pdf.isImage(), false);

      const zip = UploadedFile.fake("archive.zip", 64);
      assert.equal(zip.mimeType, "application/zip");

      // Spoofed MIME: plain text claiming to be image/png MUST be sniffed as text/plain
      const spoofed = UploadedFile.fake("evil.png", "not actually a png", "image/png");
      assert.equal(spoofed.mimeType, "text/plain");
      assert.equal(spoofed.isImage(), false);

      // hashName & store / storeAs
      const hashed = png.hashName();
      assert.match(hashed, /^[0-9a-f]{40}\.png$/);

      const stored = new Map<string, Uint8Array>();
      const mockDisk: UploadStorageDisk = {
        put(filePath, data) {
          stored.set(filePath, typeof data === "string" ? new TextEncoder().encode(data) : data);
        },
      };
      const randomPath = await png.store(mockDisk, "avatars");
      assert.match(randomPath, /^avatars\/[0-9a-f]{40}\.png$/);
      assert.deepEqual(stored.get(randomPath), png.bytes);

      const explicitPath = await pdf.storeAs(mockDisk, "/docs/", "invoice.pdf");
      assert.equal(explicitPath, "docs/invoice.pdf");
      assert.equal(stored.get("docs/invoice.pdf")?.byteLength, 128);

      // Multipart parsing on TarvaRequest
      const encoded = encodeMultipartFormData(
        { title: "Report", tags: ["q1", "finance"] },
        { avatar: png, attachments: [pdf, zip] },
      );
      const req = TarvaRequest.of("POST", "/upload", {
        headers: { "Content-Type": encoded.contentType },
        body: encoded.body,
      });

      assert.equal(req.isMultipart(), true);
      assert.deepEqual(req.form(), { title: "Report", tags: "q1" });
      assert.deepEqual(req.multipartFields()["tags"], ["q1", "finance"]);
      assert.equal(req.hasFile("avatar"), true);
      assert.equal(req.hasFile("missing"), false);

      const gotAvatar = req.file("avatar");
      assert.ok(gotAvatar);
      assert.equal(gotAvatar.originalName, "avatar.png");
      assert.equal(gotAvatar.mimeType, "image/png");
      assert.deepEqual(gotAvatar.bytes, png.bytes);

      const gotAttachments = req.files("attachments");
      assert.equal(gotAttachments.length, 2);
      assert.equal(gotAttachments[0]!.mimeType, "application/pdf");
      assert.equal(gotAttachments[1]!.mimeType, "application/zip");
      assert.deepEqual(Object.keys(req.allFiles()).sort(), ["attachments", "avatar"]);
      assert.deepEqual(Object.keys(req.files()).sort(), ["attachments", "avatar"]);
    });
  });

  describe("PublicFiles static file middleware", () => {
    it("serves files with MIME detection, ETag/304, ByteRanges 206/416, immutable /build/assets, and blocks traversal/dotfiles/symlinks", async () => {
      const tmpRoot = await mkdtemp(path.join(os.tmpdir(), "tarva-public-"));
      const outsideDir = await mkdtemp(path.join(os.tmpdir(), "tarva-outside-"));
      try {
        await mkdir(path.join(tmpRoot, "build", "assets"), { recursive: true });
        await mkdir(path.join(tmpRoot, "build", ".vite"), { recursive: true });
        await writeFile(path.join(tmpRoot, "robots.txt"), "User-agent: *\nDisallow:\n", "utf8");
        await writeFile(path.join(tmpRoot, ".env"), "SECRET=topsecret", "utf8");
        await writeFile(path.join(tmpRoot, "build", ".vite", "manifest.json"), '{"a":1}', "utf8");
        await writeFile(
          path.join(tmpRoot, "build", "assets", "app-4f2a.js"),
          "console.log('tarva');",
          "utf8",
        );
        await writeFile(path.join(tmpRoot, "data.bin"), "0123456789", "utf8");
        await writeFile(path.join(tmpRoot, "index.html"), "<h1>Home</h1>", "utf8");
        await writeFile(path.join(outsideDir, "secret.txt"), "outside-secret", "utf8");
        await symlink(path.join(outsideDir, "secret.txt"), path.join(tmpRoot, "escape.txt"));

        const app = Application.configure(Env.of({ APP_ENV: "testing" }))
          .withMiddleware((m) => m.append(publicFiles({ root: tmpRoot })))
          .withRouting((r) => {
            r.get("/api/ping", () => TarvaResponse.json({ pong: true }));
          })
          .build();

        // Standard file + MIME + ETag + nosniff
        const robots = await app.handle(TarvaRequest.of("GET", "/robots.txt"));
        assert.equal(robots.status, 200);
        assert.equal(robots.header("content-type"), "text/plain; charset=utf-8");
        assert.equal(robots.header("x-content-type-options"), "nosniff");
        const etag = robots.header("etag");
        assert.ok(etag && etag.startsWith('W/"'));
        assert.equal(robots.header("cache-control"), undefined);

        // Conditional 304 Not Modified (weak & bare match)
        const notMod = await app.handle(
          TarvaRequest.of("GET", "/robots.txt", { headers: { "If-None-Match": etag } }),
        );
        assert.equal(notMod.status, 304);
        assert.equal(await notMod.bodyText(), "");

        // Immutable Cache-Control for /build/assets/
        const asset = await app.handle(TarvaRequest.of("GET", "/build/assets/app-4f2a.js"));
        assert.equal(asset.status, 200);
        assert.equal(asset.header("content-type"), "text/javascript; charset=utf-8");
        assert.equal(asset.header("cache-control"), "public, max-age=31536000, immutable");

        // RFC 9110 ByteRanges: 206 and 416
        const partial = await app.handle(
          TarvaRequest.of("GET", "/data.bin", { headers: { Range: "bytes=2-5" } }),
        );
        assert.equal(partial.status, 206);
        assert.equal(partial.header("content-range"), "bytes 2-5/10");
        assert.equal(await partial.bodyText(), "2345");

        const badRange = await app.handle(
          TarvaRequest.of("GET", "/data.bin", { headers: { Range: "bytes=50-60" } }),
        );
        assert.equal(badRange.status, 416);
        assert.equal(badRange.header("content-range"), "bytes */10");

        // Directory index.html
        const indexRes = await app.handle(TarvaRequest.of("GET", "/"));
        assert.equal(indexRes.status, 200);
        assert.equal(await indexRes.bodyText(), "<h1>Home</h1>");

        // Dotfile, traversal, and symlink escape protection (falls through to 404)
        for (const blockedPath of [
          "/.env",
          "/build/.vite/manifest.json",
          "/../secret.txt",
          "/%2e%2e/secret.txt",
          "/build/..%2f..%2fetc/passwd",
          "/escape.txt",
        ]) {
          const res = await app.handle(TarvaRequest.of("GET", blockedPath));
          assert.equal(res.status, 404, `expected 404 for ${blockedPath}`);
        }

        // Dynamic routes still work
        const api = await app.handle(TarvaRequest.of("GET", "/api/ping"));
        assert.equal(api.status, 200);
        assert.deepEqual(JSON.parse(await api.bodyText()), { pong: true });

        // Direct PublicFiles.serve() API
        const pf = new PublicFiles(tmpRoot);
        const direct = await pf.serve(TarvaRequest.of("GET", "/robots.txt"));
        assert.ok(direct);
        assert.equal(direct.status, 200);
      } finally {
        await rm(tmpRoot, { recursive: true, force: true });
        await rm(outsideDir, { recursive: true, force: true });
      }
    });
  });

  describe("Logging channels (FileLogSink, DailyFileLogSink, StackLogSink)", () => {
    it("writes single files, rotates daily files with retention pruning, and composes stack channels from config", async () => {
      const tmpDir = await mkdtemp(path.join(os.tmpdir(), "tarva-logs-"));
      try {
        const singlePath = path.join(tmpDir, "nested", "app.log");
        const singleLogger = Logger.fromConfig(
          new Config(Env.of({ LOG_CHANNEL: "single", LOG_PATH: singlePath, LOG_FORMAT: "json" })),
        );
        singleLogger.info("booted", { port: 8000 });
        const singleContent = await readFile(singlePath, "utf8");
        const parsed = JSON.parse(singleContent.trim()) as { message: string; port: number };
        assert.equal(parsed.message, "booted");
        assert.equal(parsed.port, 8000);

        // Daily rotation + pruning
        const clock = new MutableClock(new Date("2026-12-10T12:00:00.000Z"));
        const dailyBase = path.join(tmpDir, "daily", "tarva.log");
        const dailySink = new DailyFileLogSink(dailyBase, { days: 3, clock });
        dailySink.write("day10");
        clock.travel(24 * 3600 * 1000); // Dec 11
        dailySink.write("day11");
        clock.travel(24 * 3600 * 1000); // Dec 12
        dailySink.write("day12");
        clock.travel(24 * 3600 * 1000); // Dec 13 -> Dec 10 (diff=3 >= 3) should be pruned!
        dailySink.write("day13");

        await assert.rejects(() => readFile(path.join(tmpDir, "daily", "tarva-2026-12-10.log"), "utf8"));
        assert.equal(
          (await readFile(path.join(tmpDir, "daily", "tarva-2026-12-11.log"), "utf8")).trim(),
          "day11",
        );
        assert.equal(
          (await readFile(path.join(tmpDir, "daily", "tarva-2026-12-13.log"), "utf8")).trim(),
          "day13",
        );

        // StackLogSink direct & via LOG_CHANNEL=stack
        const capturedA: string[] = [];
        const capturedB: string[] = [];
        const sinkA: LogSink = { write: (l) => capturedA.push(l) };
        const sinkB: LogSink = { write: (l) => capturedB.push(l) };
        const stack = StackLogSink.of(sinkA, sinkB);
        stack.write("hello-stack");
        assert.deepEqual(capturedA, ["hello-stack"]);
        assert.deepEqual(capturedB, ["hello-stack"]);

        const stackPath = path.join(tmpDir, "stack", "combo.log");
        const stackLogger = Logger.fromConfig(
          new Config(
            Env.of({
              LOG_CHANNEL: "stack",
              LOG_STACK: "file,daily,null",
              LOG_PATH: stackPath,
              LOG_DAYS: "7",
            }),
          ),
          clock,
        );
        stackLogger.warn("disk low");
        assert.match(await readFile(stackPath, "utf8"), /disk low/);
        assert.match(
          await readFile(path.join(tmpDir, "stack", "combo-2026-12-13.log"), "utf8"),
          /disk low/,
        );

        // FileLogSink direct
        const directFile = new FileLogSink(path.join(tmpDir, "direct.log"));
        directFile.write("line-one");
        assert.equal((await readFile(path.join(tmpDir, "direct.log"), "utf8")).trim(), "line-one");
      } finally {
        await rm(tmpDir, { recursive: true, force: true });
      }
    });
  });
});
