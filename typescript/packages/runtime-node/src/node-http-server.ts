import cluster from "node:cluster";
import { open } from "node:fs/promises";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { pipeline } from "node:stream/promises";
import {
  TarvaRequest,
  TarvaResponse,
  getHttpWorkerInfo,
  resolveWorkerCount,
  type FileResponseBody,
  type HttpMethod,
  type RequestDispatcher,
  type RunningServer,
  type ServeOptions,
  type ServerAdapter,
  type StreamWriter,
} from "@tarvajs/core";
import { notifyNodeWorkerReady, startNodeClusterPrimary } from "./cluster-coordinator.js";
import {
  ReverbHub,
  extractReverbAppKey,
  type ReverbServerOptions,
} from "./reverb-hub.js";
import { upgradeNodeWebSocket, type Rfc6455Connection } from "./ws-rfc6455.js";

export interface NodeHttpServerOptions extends ServeOptions {
  /** Enables the Pusher Protocol v7 / Laravel Reverb WebSocket handler at `/app/{appKey}`. */
  readonly reverb?: ReverbServerOptions;
}

export interface NodeRunningServer extends RunningServer {
  /** Active `ReverbHub` attached to this server when `reverb` options were enabled. */
  readonly reverb?: ReverbHub;
}

export interface CreateReverbServerOptions extends ReverbServerOptions {
  readonly host?: string;
  readonly port?: number;
  /** Optional HTTP request dispatcher for non-WebSocket routes (defaults to `/up` health + 404). */
  readonly dispatcher?: RequestDispatcher;
}

export interface RunningReverbServer extends RunningServer {
  readonly reverb: ReverbHub;
  readonly wsUrl: string;
}

/** Sends part of a file at the client's pace. */
async function sendFile(
  nodeRes: http.ServerResponse,
  status: number,
  body: FileResponseBody,
): Promise<void> {
  // Opened before the headers are sent, so a missing file can still answer 500.
  const file = await open(body.path);
  try {
    nodeRes.statusCode = status;
    nodeRes.setHeader("Content-Length", body.size);
    const source = file.createReadStream({
      start: body.offset,
      end: body.offset + body.size - 1,
      autoClose: false,
    });
    await pipeline(source, nodeRes, { end: false });
    // The file shrank while it was being sent: break the connection, or the client would wait.
    if (source.bytesRead < body.size) nodeRes.destroy();
    else nodeRes.end();
  } catch {
    nodeRes.destroy();
  } finally {
    await file.close();
  }
}

export class NodeHttpServerAdapter implements ServerAdapter {
  readonly engine = "node:http";

  constructor(private readonly defaultOptions?: { readonly reverb?: ReverbServerOptions }) {}

  async listen(
    dispatcher: RequestDispatcher,
    options: NodeHttpServerOptions = {},
  ): Promise<NodeRunningServer> {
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

    const reverbOpts = options.reverb ?? this.defaultOptions?.reverb;
    const reverbHub = reverbOpts ? (reverbOpts.hub ?? new ReverbHub(reverbOpts)) : undefined;
    const reverbPrefix = reverbOpts?.pathPrefix ?? "/app";

    return new Promise((resolve, reject) => {
      const server = http.createServer(async (nodeReq, nodeRes) => {
        try {
          const chunks: Buffer[] = [];
          // A request with neither header has no body (RFC 9112 §6.3), so skip the async read.
          if (
            nodeReq.headers["content-length"] !== undefined ||
            nodeReq.headers["transfer-encoding"] !== undefined
          ) {
            for await (const chunk of nodeReq) {
              chunks.push(typeof chunk === "string" ? Buffer.from(chunk) : (chunk as Buffer));
            }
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
          } else if (res.body.kind === "file") {
            await sendFile(nodeRes, res.status, res.body);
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

      const activeConnections = new Map<Rfc6455Connection, string | undefined>();

      if (reverbHub) {
        server.on("upgrade", (req, socket, head) => {
          const requestedAppKey = extractReverbAppKey(req.url ?? "", reverbPrefix);
          if (requestedAppKey === undefined) {
            socket.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n");
            socket.destroy();
            return;
          }

          let socketId: string | undefined;
          const conn = upgradeNodeWebSocket(req, socket, head, {
            onText(text) {
              if (socketId !== undefined) {
                reverbHub.handleMessage(socketId, text);
              }
            },
            onClose() {
              activeConnections.delete(conn!);
              if (socketId !== undefined) {
                reverbHub.disconnect(socketId);
                socketId = undefined;
              }
            },
          });

          if (!conn) return;

          if (requestedAppKey !== reverbHub.appKey) {
            reverbHub.rejectUnknownApp(conn);
            return;
          }

          activeConnections.set(conn, undefined);
          socketId = reverbHub.connect(conn);
          activeConnections.set(conn, socketId);
        });
      }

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
            for (const [conn, sid] of [...activeConnections.entries()]) {
              activeConnections.delete(conn);
              if (sid !== undefined && reverbHub) {
                reverbHub.disconnect(sid);
              }
              conn.close(1001, "Server shutting down");
            }
            server.close((err) => (err ? rejClose(err) : resClose()));
            server.closeIdleConnections?.();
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
          ...(reverbHub ? { reverb: reverbHub } : {}),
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

/** Convenience factory starting a `node:http` server (with optional Reverb WebSocket support). */
export function createNodeHttpServer(
  dispatcher: RequestDispatcher,
  options: NodeHttpServerOptions = {},
): Promise<NodeRunningServer> {
  return new NodeHttpServerAdapter().listen(dispatcher, options);
}

/**
 * Starts a standalone Pusher Protocol v7 / Laravel Reverb WebSocket server on Node `http.Server`
 * mounted at `<pathPrefix>/{appKey}` (default: `/app/{appKey}`).
 */
export async function createReverbServer(
  options: CreateReverbServerOptions = {},
): Promise<RunningReverbServer> {
  const hub = options.hub ?? new ReverbHub(options);
  const pathPrefix = options.pathPrefix ?? "/app";
  const normalizedPrefix = pathPrefix.endsWith("/") ? pathPrefix.slice(0, -1) : pathPrefix;

  const dispatcher: RequestDispatcher =
    options.dispatcher ??
    (async (req) => {
      if (req.path === "/up" || req.path === "/health") {
        return TarvaResponse.json({
          status: "ok",
          protocol: 7,
          app_key: hub.appKey,
          ...hub.stats(),
        });
      }
      return TarvaResponse.json({ message: "Not Found" }, 404);
    });

  const running = await createNodeHttpServer(dispatcher, {
    host: options.host ?? "127.0.0.1",
    port: options.port ?? 0,
    reverb: {
      ...options,
      hub,
      pathPrefix: normalizedPrefix,
    },
  });

  return {
    ...running,
    reverb: hub,
    wsUrl: `ws://${running.host}:${running.port}${normalizedPrefix}/${hub.appKey}`,
  };
}
