import cluster from "node:cluster";
import http from "node:http";
import type { AddressInfo } from "node:net";
import {
  TarvaRequest,
  getHttpWorkerInfo,
  resolveWorkerCount,
  type HttpMethod,
  type RequestDispatcher,
  type RunningServer,
  type ServeOptions,
  type ServerAdapter,
  type StreamWriter,
} from "@tarva/core";
import { notifyNodeWorkerReady, startNodeClusterPrimary } from "./cluster-coordinator.js";

export class NodeHttpServerAdapter implements ServerAdapter {
  readonly engine = "node:http";

  async listen(dispatcher: RequestDispatcher, options: ServeOptions = {}): Promise<RunningServer> {
    const host = options.host ?? "127.0.0.1";
    const port = options.port ?? 8000;
    const workerInfo = getHttpWorkerInfo();
    const isWorker = workerInfo.isWorker || cluster.isWorker;
    const workers = resolveWorkerCount(
      options.workers ?? (process.env["HTTP_WORKERS"] || undefined),
    );

    if (!isWorker && workers > 1) {
      return startNodeClusterPrimary(this.engine, host, port, workers, options);
    }

    return new Promise((resolve, reject) => {
      const server = http.createServer(async (nodeReq, nodeRes) => {
        try {
          const chunks: Buffer[] = [];
          for await (const chunk of nodeReq) {
            chunks.push(typeof chunk === "string" ? Buffer.from(chunk) : (chunk as Buffer));
          }
          const body = chunks.length > 0 ? new Uint8Array(Buffer.concat(chunks)) : new Uint8Array(0);
          const headers: Record<string, string | readonly string[]> = {};
          for (const [k, v] of Object.entries(nodeReq.headers)) {
            if (v !== undefined) headers[k] = v;
          }
          const method = (nodeReq.method?.toUpperCase() ?? "GET") as HttpMethod;
          const req = new TarvaRequest({
            method,
            target: nodeReq.url ?? "/",
            headers,
            body,
            remoteAddress: nodeReq.socket.remoteAddress,
          });

          const res = await dispatcher(req);
          const setCookies: string[] = [];
          for (const h of res.headers) {
            if (h.name.toLowerCase() === "set-cookie") {
              setCookies.push(h.value);
            } else {
              nodeRes.setHeader(h.name, h.value);
            }
          }
          if (setCookies.length > 0) {
            nodeRes.setHeader("Set-Cookie", setCookies);
          }

          if (res.body.kind === "empty") {
            nodeRes.statusCode = res.status;
            nodeRes.end();
          } else if (res.body.kind === "bytes") {
            if (!nodeRes.hasHeader("content-length")) {
              nodeRes.setHeader("Content-Length", res.body.bytes.byteLength);
            }
            nodeRes.statusCode = res.status;
            nodeRes.end(res.body.bytes);
          } else {
            nodeRes.statusCode = res.status;
            nodeRes.flushHeaders();
            const writer: StreamWriter = {
              write(chunk) {
                if (!nodeRes.writableEnded) {
                  nodeRes.write(chunk);
                }
              },
              close() {
                if (!nodeRes.writableEnded) {
                  nodeRes.end();
                }
              },
            };
            await res.body.callback(writer);
            writer.close();
          }
        } catch {
          if (!nodeRes.headersSent) {
            nodeRes.statusCode = 500;
            nodeRes.end("Internal Server Error");
          } else if (!nodeRes.writableEnded) {
            nodeRes.end();
          }
        }
      });

      server.on("error", reject);
      const onListening = () => {
        const addr = server.address() as AddressInfo;
        const workerId = isWorker ? (workerInfo.workerId || cluster.worker?.id || 1) : undefined;

        let closingPromise: Promise<void> | undefined;
        const closeServer = () => {
          if (closingPromise) return closingPromise;
          closingPromise = new Promise<void>((resClose, rejClose) => {
            if (workerId !== undefined) {
              process.off("SIGTERM", onWorkerSignal);
              process.off("SIGINT", onWorkerSignal);
            }
            server.close((err) => (err ? rejClose(err) : resClose()));
          });
          return closingPromise;
        };

        const onWorkerSignal = (sig: NodeJS.Signals) => {
          if (process.listenerCount(sig) <= 1) {
            void closeServer().finally(() => process.exit(0));
          }
        };

        if (workerId !== undefined) {
          process.on("SIGTERM", onWorkerSignal);
          process.on("SIGINT", onWorkerSignal);
          notifyNodeWorkerReady(workerId, addr.port, this.engine);
        }

        resolve({
          engine: this.engine,
          host,
          port: addr.port,
          url: `http://${host}:${addr.port}`,
          workers: isWorker ? workerInfo.workerCount : 1,
          ...(workerId !== undefined ? { workerId } : {}),
          close: closeServer,
        });
      };

      if (!cluster.isWorker && options.reusePort) {
        server.listen({ host, port, reusePort: true }, onListening);
      } else {
        server.listen(port, host, onListening);
      }
    });
  }
}
