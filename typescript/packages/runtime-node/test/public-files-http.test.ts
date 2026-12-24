import assert from "node:assert/strict";
import { mkdtemp, rm, truncate, writeFile } from "node:fs/promises";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { after, before, describe, it } from "node:test";
import {
  Application,
  Env,
  PublicFiles,
  TarvaRequest,
  publicFiles,
  serveFileWithRange,
  type ServerAdapter,
} from "@tarvajs/core";
import { NodeHttpServerAdapter, UwsServerAdapter, tryLoadUws } from "@tarvajs/runtime-node";

const MIB = 1024 * 1024;
const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";

interface RawResponse {
  readonly status: number;
  /** Every header line, so that a header sent twice shows. */
  readonly headers: readonly string[];
  readonly body: Buffer;
}

/** Sends a request on a socket of its own and reads until the server closes it. */
function raw(
  port: number,
  target: string,
  headers: Record<string, string> = {},
  options: { method?: string; pauseMs?: number } = {},
): Promise<RawResponse> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    const socket = net.connect(port, "127.0.0.1", () => {
      const lines = Object.entries({ Host: "localhost", Connection: "close", ...headers });
      socket.write(
        `${options.method ?? "GET"} ${target} HTTP/1.1\r\n${lines.map(([k, v]) => `${k}: ${v}\r\n`).join("")}\r\n`,
      );
    });
    let paused = options.pauseMs === undefined;
    let expected = Number.POSITIVE_INFINITY;
    let total = 0;
    const finish = () => {
      const all = Buffer.concat(chunks);
      const split = all.indexOf("\r\n\r\n");
      if (split < 0) return reject(new Error("no response"));
      const [first, ...rest] = all.subarray(0, split).toString("latin1").split("\r\n");
      resolve({ status: Number(first!.split(" ")[1]), headers: rest, body: all.subarray(split + 4) });
    };
    socket.on("data", (chunk: Buffer) => {
      chunks.push(chunk);
      total += chunk.byteLength;
      if (!paused) {
        paused = true;
        socket.pause();
        setTimeout(() => socket.resume(), options.pauseMs);
      }
      if (expected === Number.POSITIVE_INFINITY) {
        const head = Buffer.concat(chunks);
        const split = head.indexOf("\r\n\r\n");
        const length = /content-length: (\d+)/i.exec(head.toString("latin1", 0, Math.max(split, 0)));
        if (split >= 0 && length) {
          expected = split + 4 + (options.method === "HEAD" ? 0 : Number(length[1]));
        }
      }
      // uWebSockets.js keeps the connection open whatever the request asks for.
      if (total >= expected) socket.destroy();
    });
    socket.on("close", finish);
    socket.on("error", reject);
    socket.setTimeout(15_000, () => socket.destroy(new Error("the server stopped sending")));
  });
}

const values = (res: RawResponse, name: string): string[] =>
  res.headers
    .filter((line) => line.toLowerCase().startsWith(`${name}:`))
    .map((line) => line.slice(name.length + 1).trim());

const adapters: [name: string, adapter: ServerAdapter | undefined][] = [
  ["node:http", new NodeHttpServerAdapter()],
];
if (isBun) {
  const { BunServerAdapter } = (await import(
    new URL("../../runtime-bun/dist/index.js", import.meta.url).href
  )) as { BunServerAdapter: new () => ServerAdapter };
  adapters.push(["Bun", new BunServerAdapter()]);
} else {
  const uws = await tryLoadUws();
  adapters.push(["uWebSockets.js", uws ? new UwsServerAdapter(uws) : undefined]);
}

for (const [name, adapter] of adapters) {
  describe(`public files over ${name}`, { skip: adapter === undefined }, () => {
    const content = Buffer.alloc(9 * MIB + 7);
    for (let i = 0; i < content.length; i += 4) content.writeUInt32LE(i, Math.min(i, content.length - 4));
    let root = "";
    let port = 0;
    let close: () => Promise<void> = async () => {};

    before(async () => {
      root = await mkdtemp(path.join(os.tmpdir(), "tarva-files-"));
      await writeFile(path.join(root, "large.bin"), content);
      await writeFile(path.join(root, "small.txt"), "0123456789");
      await writeFile(path.join(root, "gone.bin"), content);
      const app = Application.configure(Env.of({ APP_ENV: "testing" }))
        .withMiddleware((m) => m.append(publicFiles(root)))
        .withRouting((r) => {
          r.get("/shrinks", async (req) => {
            const res = await serveFileWithRange(req, path.join(root, "gone.bin"), "text/plain");
            await truncate(path.join(root, "gone.bin"), 3 * MIB);
            return res;
          });
          r.get("/vanishes", async (req) => {
            const file = path.join(root, "vanishes.bin");
            await writeFile(file, "x");
            const res = await serveFileWithRange(req, file, "text/plain");
            await rm(file);
            return res;
          });
        })
        .build();
      const server = await adapter!.listen((req) => app.handle(req), { port: 0, workers: 1 });
      port = server.port;
      close = () => server.close();
    });
    after(async () => {
      await close();
      await rm(root, { recursive: true, force: true });
    });

    it("sends a large file whole, with one length", async () => {
      const res = await raw(port, "/large.bin");
      assert.equal(res.status, 200);
      assert.deepEqual(values(res, "content-length"), [String(content.length)]);
      assert.deepEqual(values(res, "transfer-encoding"), []);
      assert.deepEqual(values(res, "accept-ranges"), ["bytes"]);
      assert.ok(res.body.equals(content));
    });

    it("sends the parts asked for", async () => {
      const size = content.length;
      for (const [range, start, end] of [
        [`bytes=5-${4 * MIB}`, 5, 4 * MIB],
        [`bytes=${size - 9}-`, size - 9, size - 1],
        ["bytes=-3000000", size - 3_000_000, size - 1],
      ] as const) {
        const res = await raw(port, "/large.bin", { Range: range });
        assert.equal(res.status, 206, range);
        assert.deepEqual(values(res, "content-range"), [`bytes ${start}-${end}/${size}`]);
        assert.deepEqual(values(res, "content-length"), [String(end - start + 1)]);
        assert.ok(res.body.equals(content.subarray(start, end + 1)), range);
      }
      const small = await raw(port, "/small.txt", { Range: "bytes=2-5" });
      assert.deepEqual(values(small, "content-length"), ["4"]);
      assert.equal(small.body.toString(), "2345");
      assert.equal((await raw(port, "/large.bin", { Range: "bytes=99999999-" })).status, 416);
    });

    it("sends the whole file when it changed since the first part", async () => {
      const [modified] = values(await raw(port, "/large.bin", { Range: "bytes=0-1" }), "last-modified");
      assert.ok(modified);
      const same = await raw(port, "/large.bin", { Range: "bytes=0-9", "If-Range": modified });
      assert.equal(same.status, 206);
      for (const file of ["/large.bin", "/small.txt"]) {
        const changed = await raw(port, file, {
          Range: "bytes=0-9",
          "If-Range": "Mon, 01 Jan 2001 00:00:00 GMT",
        });
        assert.equal(changed.status, 200, file);
        assert.deepEqual(values(changed, "content-range"), []);
      }
    });

    it("waits for a slow client", async () => {
      const res = await raw(port, "/large.bin", {}, { pauseMs: 300 });
      assert.ok(res.body.equals(content));
    });

    it("answers HEAD with the length and no body", async () => {
      const res = await raw(port, "/large.bin", {}, { method: "HEAD" });
      assert.equal(res.status, 200);
      assert.deepEqual(values(res, "content-length"), [String(content.length)]);
      assert.equal(res.body.length, 0);
    });

    it("ends the connection when the file shrinks", async () => {
      const res = await raw(port, "/shrinks").catch(() => undefined);
      assert.ok(!res || res.status >= 500 || res.body.length < content.length);
    });

    it("answers an error when the file is gone, and keeps serving", async () => {
      const res = await raw(port, "/vanishes").catch(() => undefined);
      assert.ok(!res || res.status >= 400);
      assert.equal((await raw(port, "/small.txt")).status, 200);
    });

    it("keeps serving after clients leave early", async () => {
      await Promise.all(
        Array.from({ length: 8 }, () =>
          new Promise<void>((resolve) => {
            const socket = net.connect(port, "127.0.0.1", () => {
              socket.write("GET /large.bin HTTP/1.1\r\nHost: localhost\r\n\r\n");
            });
            socket.once("data", () => socket.destroy());
            socket.on("close", () => resolve());
          }),
        ),
      );
      assert.ok((await raw(port, "/large.bin")).body.equals(content));
    });
  });
}

describe("PublicFiles", () => {
  it("does not hold a large file in memory", async () => {
    const root = await mkdtemp(path.join(os.tmpdir(), "tarva-files-"));
    try {
      await writeFile(path.join(root, "large.txt"), "x".repeat(3 * MIB));
      const files = new PublicFiles(root);
      const res = await files.serve(TarvaRequest.of("GET", "/large.txt"));
      assert.equal(res?.body.kind, "file");
      assert.equal((await res!.bodyBytes()).byteLength, 3 * MIB);
    } finally {
      await rm(root, { recursive: true, force: true });
    }
  });
});
