import assert from "node:assert/strict";
import { chmod, mkdir, mkdtemp, readdir, rm, truncate } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { after, before, describe, it } from "node:test";
import { LocalDisk } from "@tarvajs/async";

describe("LocalDisk", () => {
  let dir: string;
  let disk: LocalDisk;
  before(async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), "tarva-disk-"));
    disk = new LocalDisk(dir, { baseUrl: "/storage", signingSecret: "secret" });
  });
  after(async () => {
    await rm(dir, { recursive: true, force: true });
  });

  it("verifies temporary URLs with a base URL that is only a path", () => {
    const url = disk.temporaryUrl("reports/été 1.pdf", 60);
    assert.ok(url.startsWith("/storage/reports/"));
    const checked = disk.verifyTemporaryUrl(url);
    assert.equal(checked.valid, true);
    assert.equal(checked.path, "reports/été 1.pdf");
    assert.equal(disk.verifyTemporaryUrl(`https://app.example.com${url}`).valid, true);
    assert.equal(disk.verifyTemporaryUrl(`${url}0`).valid, false);
  });

  it("reads a file at the reader's pace", async () => {
    const size = 32 * 1024 * 1024;
    await disk.put("large.bin", "");
    await truncate(path.join(dir, "large.bin"), size);
    const before = process.memoryUsage();
    const stream = (await disk.readStream("large.bin"))!;
    const reader = stream.getReader();
    let read = (await reader.read()).value!.byteLength;
    await new Promise((resolve) => setTimeout(resolve, 300));
    const now = process.memoryUsage();
    const held = now.arrayBuffers + now.external - before.arrayBuffers - before.external;
    assert.ok(held < size / 2, `held ${held} bytes for a reader that took ${read}`);
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      assert.equal(value[0], 0);
      read += value.byteLength;
    }
    assert.equal(read, size);
  });

  it("has no stream for a directory or a missing file, and can stop early", async () => {
    await mkdir(path.join(dir, "folder"), { recursive: true });
    assert.equal(await disk.readStream("folder"), undefined);
    assert.equal(await disk.readStream("missing.txt"), undefined);
    await disk.put("short.txt", "hello");
    await (await disk.readStream("short.txt"))!.cancel();
    assert.equal(await new Response(await disk.readStream("short.txt")).text(), "hello");
  });

  it("rejects when it cannot write a stream, and leaves nothing behind", async () => {
    const locked = path.join(dir, "locked");
    await mkdir(locked);
    await chmod(locked, 0o555);
    async function* parts(): AsyncGenerator<Uint8Array> {
      yield new Uint8Array(10);
    }
    try {
      if (process.getuid?.() !== 0) {
        await assert.rejects(disk.putStream("locked/a.bin", parts()));
      }
      async function* broken(): AsyncGenerator<Uint8Array> {
        yield new Uint8Array(10);
        throw new Error("upload stopped");
      }
      await assert.rejects(disk.putStream("partial/a.bin", broken()), /upload stopped/);
      assert.deepEqual(await readdir(path.join(dir, "partial")), []);
    } finally {
      await chmod(locked, 0o755);
    }
  });
});
