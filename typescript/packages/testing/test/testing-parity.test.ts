import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Env,
  HttpException,
  TarvaResponse,
  UploadedFile,
} from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";

describe("@tarvajs/testing — withoutMiddleware, withoutExceptionHandling & postMultipart Parity", () => {
  it("bypasses all or specific named/grouped middleware with withoutMiddleware() and restores with withMiddleware()", async () => {
    const ran: string[] = [];

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => {
        m.alias("globalGate", (req, next) => {
          ran.push("globalGate");
          if (req.header("x-global") !== "ok") throw HttpException.forbidden("global blocked");
          return next(req);
        });
        m.alias("auth", (_req, _next) => {
          ran.push("auth");
          throw HttpException.unauthorized("auth blocked");
        });
        m.alias("audit", async (req, next) => {
          ran.push("audit");
          return (await next(req)).withHeader("X-Audited", "1");
        });
        m.group("protected", "auth", "audit");
        m.append("globalGate");
      })
      .withRouting((r) => {
        r.get("/secret", () => TarvaResponse.json({ secret: true })).middleware("protected");
      })
      .build();

    const client = TestClient.of(app);

    // Default: globalGate blocks with 403
    (await client.getJson("/secret")).assertForbidden();
    assert.deepEqual(ran, ["globalGate"]);
    ran.length = 0;

    // Bypass specific middleware ("globalGate", "auth"): "audit" still runs!
    const partialBypass = await client
      .withoutMiddleware("globalGate", "auth")
      .getJson("/secret");
    partialBypass.assertOk().assertHeader("X-Audited", "1").assertExactJson({ secret: true });
    assert.deepEqual(ran, ["audit"]);
    ran.length = 0;

    // Bypass entire group ("protected") + "globalGate": neither auth nor audit runs
    const groupBypass = await client
      .withoutMiddleware("globalGate", "protected")
      .getJson("/secret");
    groupBypass.assertOk().assertHeaderMissing("X-Audited");
    assert.deepEqual(ran, []);

    // Bypass ALL middleware (no arguments)
    const allBypass = await client.withoutMiddleware().getJson("/secret");
    allBypass.assertOk().assertHeaderMissing("X-Audited");
    assert.deepEqual(ran, []);

    // Restore with withMiddleware()
    (await client.withoutMiddleware().withMiddleware().getJson("/secret")).assertForbidden();
    assert.deepEqual(ran, ["globalGate"]);
  });

  it("re-throws unhandled exceptions directly with withoutExceptionHandling() and restores with withExceptionHandling()", async () => {
    class DomainExplosion extends Error {
      constructor(message: string) {
        super(message);
        this.name = "DomainExplosion";
      }
    }

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/boom", () => {
          throw new DomainExplosion("kaboom!");
        });
        r.get("/denied", () => {
          throw HttpException.forbidden("nope");
        });
      })
      .build();

    const client = TestClient.of(app);

    // Default renders 500 JSON
    (await client.getJson("/boom")).assertStatus(500);

    // withoutExceptionHandling re-throws exact exception instance
    await assert.rejects(
      () => client.withoutExceptionHandling().getJson("/boom"),
      (err: unknown) => err instanceof DomainExplosion && err.message === "kaboom!",
    );

    await assert.rejects(
      () => client.withoutExceptionHandling().getJson("/denied"),
      (err: unknown) => err instanceof HttpException && err.status === 403,
    );

    // withExceptionHandling restores 500 rendering
    (await client.withoutExceptionHandling().withExceptionHandling().getJson("/boom")).assertStatus(
      500,
    );
  });

  it("uploads fields and binary UploadedFiles cleanly via postMultipart(path, fields, files)", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.post("/uploads", (req) => {
          const avatar = req.file("avatar");
          const docs = req.files("docs");
          return TarvaResponse.json({
            name: req.form()["name"] ?? null,
            hasAvatar: req.hasFile("avatar"),
            avatarName: avatar?.originalName ?? null,
            avatarMime: avatar?.mimeType ?? null,
            avatarSize: avatar?.size ?? 0,
            avatarIsImage: avatar?.isImage() ?? false,
            docNames: docs.map((d) => d.originalName),
            docMimes: docs.map((d) => d.mimeType),
          });
        });
      })
      .build();

    const avatar = UploadedFile.fakeImage("ada.png", 48, 48);
    const pdf = UploadedFile.fake("cv.pdf", 512);
    const zip = UploadedFile.fake("bundle.zip", 256);

    const client = TestClient.of(app);
    const res = await client.postMultipart(
      "/uploads",
      { name: "Ada Lovelace" },
      { avatar, docs: [pdf, zip] },
    );

    res.assertOk().assertExactJson({
      name: "Ada Lovelace",
      hasAvatar: true,
      avatarName: "ada.png",
      avatarMime: "image/png",
      avatarSize: avatar.size,
      avatarIsImage: true,
      docNames: ["cv.pdf", "bundle.zip"],
      docMimes: ["application/pdf", "application/zip"],
    });

    // Also supports array of UploadedFile using each file's fieldName
    const singleFile = UploadedFile.fake("notes.txt", "hello world", "text/plain", "avatar");
    const resArr = await client.postMultipart("/uploads", { name: "Grace" }, [singleFile]);
    resArr.assertOk().assertJsonPath("avatarName", "notes.txt").assertJsonPath("avatarMime", "text/plain");
  });
});
