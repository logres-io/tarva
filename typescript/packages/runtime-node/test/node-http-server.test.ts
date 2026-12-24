import assert from "node:assert/strict";
import http from "node:http";
import { describe, it } from "node:test";
import { TarvaResponse } from "@tarvajs/core";
import { createNodeHttpServer } from "@tarvajs/runtime-node";

describe("@tarvajs/runtime-node node:http adapter", () => {
  it("reads every body framing correctly over one keep-alive connection", async () => {
    const server = await createNodeHttpServer(
      async (req) => TarvaResponse.text(`${req.method}:${Buffer.from(req.body).toString("utf8")}`),
      { host: "127.0.0.1", port: 0 },
    );
    const agent = new http.Agent({ keepAlive: true, maxSockets: 1 });
    const localPorts = new Set<number | undefined>();

    const send = (
      method: string,
      headers: Record<string, string | number>,
      chunks: readonly string[] = [],
    ): Promise<string> =>
      new Promise((resolve, reject) => {
        const req = http.request(
          { host: "127.0.0.1", port: server.port, method, headers, agent },
          (res) => {
            localPorts.add(res.socket.localPort);
            let text = "";
            res.setEncoding("utf8");
            res.on("data", (chunk: string) => (text += chunk));
            res.on("end", () => resolve(text));
            res.on("error", reject);
          },
        );
        req.on("error", reject);
        for (const chunk of chunks) req.write(chunk);
        req.end();
      });

    try {
      assert.equal(await send("GET", {}), "GET:");
      assert.equal(await send("POST", { "Content-Length": 5 }, ["he", "llo"]), "POST:hello");
      assert.equal(
        await send("POST", { "Transfer-Encoding": "chunked" }, ["chun", "ked"]),
        "POST:chunked",
      );
      assert.equal(await send("POST", { "Content-Length": 0 }), "POST:");
      assert.equal(await send("GET", { "Content-Length": 4 }, ["body"]), "GET:body");
      assert.equal(await send("DELETE", {}), "DELETE:");
      assert.equal(localPorts.size, 1, "every request should reuse the same connection");
    } finally {
      agent.destroy();
      await server.close();
    }
  });
});
