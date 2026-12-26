import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readdir } from "node:fs/promises";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { describe, it } from "node:test";
import { S3Disk } from "@tarvajs/async";

const ACL = (grants: string) =>
  `<AccessControlPolicy><AccessControlList><Grant><Grantee><ID>me</ID></Grantee><Permission>FULL_CONTROL</Permission></Grant>${grants}</AccessControlList></AccessControlPolicy>`;
const EVERYONE = (permission: string) =>
  `<Grant><Grantee><URI>http://acs.amazonaws.com/groups/global/AllUsers</URI></Grantee><Permission>${permission}</Permission></Grant>`;

interface Upload {
  headers: http.IncomingHttpHeaders;
  bytes: number;
  sha256: string;
}

/** A small S3 over real HTTP, as `fetch` decides itself how to send a body. */
async function withS3(
  run: (disk: S3Disk, s3: { uploads: Upload[]; release: () => void; acl: string }) => Promise<void>,
): Promise<void> {
  let release = (): void => {};
  const released = new Promise<void>((resolve) => (release = resolve));
  const s3 = { uploads: [] as Upload[], release, acl: ACL("") };
  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url ?? "/", "http://s3");
    if (url.pathname.endsWith("/missing")) {
      res.writeHead(404).end("<Error/>");
    } else if (url.pathname.endsWith("/denied")) {
      req.resume();
      req.on("end", () => res.writeHead(403).end("AccessDenied"));
    } else if (url.searchParams.has("acl")) {
      if (req.method === "PUT") {
        s3.acl = ACL(req.headers["x-amz-acl"] === "public-read" ? EVERYONE("READ") : "");
      }
      res.end(req.method === "GET" ? s3.acl : "");
    } else if (req.method === "PUT") {
      const hash = createHash("sha256");
      let bytes = 0;
      for await (const chunk of req) {
        hash.update(chunk as Buffer);
        bytes += (chunk as Buffer).length;
      }
      s3.uploads.push({ headers: req.headers, bytes, sha256: hash.digest("hex") });
      res.end();
    } else {
      res.write("first");
      await released;
      res.end("second");
    }
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  try {
    const disk = new S3Disk({
      bucket: "files",
      region: "us-east-1",
      endpoint: `http://127.0.0.1:${(server.address() as AddressInfo).port}`,
      credentials: { accessKeyId: "id", secretAccessKey: "secret" },
    });
    await run(disk, s3);
  } finally {
    release();
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  }
}

async function* chunks(count: number, size: number): AsyncGenerator<Uint8Array> {
  for (let i = 0; i < count; i++) yield new Uint8Array(size).fill(i);
}

const temporaryUploads = async () =>
  (await readdir(tmpdir())).filter((name) => name.startsWith("tarva-s3-")).sort();

describe("@tarvajs/async — S3Disk streams and visibility", () => {
  it("uploads a stream with its length and hash, and leaves no file behind", async () => {
    const before = await temporaryUploads();
    await withS3(async (disk, s3) => {
      await disk.putStream("big.bin", chunks(48, 65_536), "video/mp4");
      await disk.putStream("web.bin", new Blob(["hello"]).stream());
      await disk.putStream("empty.bin", chunks(0, 0));
      const [big, web, empty] = s3.uploads;
      assert.equal(big!.bytes, 48 * 65_536);
      assert.equal(big!.headers["content-length"], String(48 * 65_536));
      assert.equal(big!.headers["transfer-encoding"], undefined);
      assert.equal(big!.headers["content-type"], "video/mp4");
      assert.equal(web!.headers["content-type"], "application/octet-stream");
      assert.equal(web!.bytes, 5);
      assert.equal(empty!.headers["content-length"], "0");
      for (const upload of s3.uploads) {
        assert.equal(upload.sha256, upload.headers["x-amz-content-sha256"]);
      }
      await assert.rejects(disk.putStream("denied", chunks(1, 10)), /403.*AccessDenied/);
      async function* broken(): AsyncGenerator<Uint8Array> {
        yield new Uint8Array(10);
        throw new Error("the client went away");
      }
      await assert.rejects(disk.putStream("broken.bin", broken()), /the client went away/);
      assert.equal(s3.uploads.length, 3, "nothing is sent for a broken stream");
    });
    assert.deepEqual(await temporaryUploads(), before);
  });

  it("hands on the first bytes before the last ones have arrived", async () => {
    await withS3(async (disk, s3) => {
      const reader = (await disk.readStream("slow.txt"))!.getReader();
      const text = new TextDecoder();
      assert.equal(text.decode((await reader.read()).value), "first");
      s3.release();
      assert.equal(text.decode((await reader.read()).value), "second");
      assert.equal((await reader.read()).done, true);
      assert.equal(await disk.readStream("missing"), undefined);
      await assert.rejects(disk.readStream("denied"), /403/);
    });
  });

  it("reads and sets the visibility through the access control list", async () => {
    await withS3(async (disk, s3) => {
      assert.equal(await disk.visibility("a.png"), "private");
      await disk.setVisibility("a.png", "public");
      assert.equal(await disk.visibility("a.png"), "public");
      await disk.setVisibility("a.png", "private");
      assert.equal(await disk.visibility("a.png"), "private");
      s3.acl = ACL(EVERYONE("READ_ACP"));
      assert.equal(await disk.visibility("a.png"), "private", "may read the list, not the file");
      await assert.rejects(disk.visibility("missing"), /not found/);
      await assert.rejects(disk.setVisibility("missing", "public"), /not found/);
      await assert.rejects(disk.visibility("denied"), /403/);
    });
  });
});
