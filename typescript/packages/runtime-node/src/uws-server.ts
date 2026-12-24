import cluster from "node:cluster";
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
} from "@tarvajs/core";
import { notifyNodeWorkerReady, startNodeClusterPrimary } from "./cluster-coordinator.js";

interface UwsRequest {
  getMethod(): string;
  getUrl(): string;
  getQuery(): string;
  forEach(cb: (key: string, value: string) => void): void;
}

interface UwsResponse {
  writeStatus(status: string): UwsResponse;
  writeHeader(key: string, value: string): UwsResponse;
  write(chunk: string | Uint8Array): boolean;
  end(body?: string | Uint8Array): UwsResponse;
  cork(cb: () => void): UwsResponse;
  onData(cb: (chunk: ArrayBuffer, isLast: boolean) => void): void;
  onAborted(cb: () => void): void;
  getRemoteAddressAsText(): ArrayBuffer;
}

interface UwsApp {
  any(pattern: string, handler: (res: UwsResponse, req: UwsRequest) => void): UwsApp;
  listen(host: string, port: number, cb: (token: unknown) => void): UwsApp;
  listen(host: string, port: number, options: number, cb: (token: unknown) => void): UwsApp;
}

interface UwsModule {
  App(): UwsApp;
  us_listen_socket_close(token: unknown): void;
  us_socket_local_port(token: unknown): number;
  LIBUS_LISTEN_EXCLUSIVE_PORT?: number;
}

const UTF8_DECODER = new TextDecoder();

export async function tryLoadUws(): Promise<UwsModule | undefined> {
  try {
    const modName = "uWebSockets.js";
    const mod = (await import(modName)) as { default?: UwsModule } & Partial<UwsModule>;
    const uws = (mod.default ?? mod) as UwsModule;
    if (typeof uws.App === "function") return uws;
    return undefined;
  } catch {
    return undefined;
  }
}

export class UwsServerAdapter implements ServerAdapter {
  readonly engine = "uWebSockets.js";

  constructor(private readonly uws: UwsModule) {}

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

    const reusePort = options.reusePort ?? isWorker;
    const listenOptions = reusePort ? 0 : (this.uws.LIBUS_LISTEN_EXCLUSIVE_PORT ?? 1);

    return new Promise((resolve, reject) => {
      const app = this.uws.App();
      app.any("/*", (uwsRes, uwsReq) => {
        let aborted = false;
        uwsRes.onAborted(() => {
          aborted = true;
        });

        // uWebSockets invalidates req synchronously after the callback returns — copy immediately.
        const method = uwsReq.getMethod().toUpperCase() as HttpMethod;
        const url = uwsReq.getUrl();
        const query = uwsReq.getQuery();
        const target = query ? `${url}?${query}` : url;
        const headers: Record<string, string> = {};
        uwsReq.forEach((k, v) => {
          headers[k] = v;
        });
        const remoteAddress = UTF8_DECODER.decode(new Uint8Array(uwsRes.getRemoteAddressAsText()));

        const chunks: Uint8Array[] = [];
        let totalBytes = 0;

        const finishRequest = async (): Promise<void> => {
          if (aborted) return;
          let body: Uint8Array;
          if (chunks.length === 0) {
            body = new Uint8Array(0);
          } else if (chunks.length === 1) {
            body = chunks[0]!;
          } else {
            body = new Uint8Array(totalBytes);
            let off = 0;
            for (const c of chunks) {
              body.set(c, off);
              off += c.byteLength;
            }
          }

          const req = new TarvaRequest({ method, target, headers, body, remoteAddress });
          const res = await dispatcher(req);
          if (aborted) return;

          if (res.body.kind === "empty") {
            uwsRes.cork(() => {
              uwsRes.writeStatus(`${res.status}`);
              for (const h of res.headers) uwsRes.writeHeader(h.name, h.value);
              uwsRes.end();
            });
          } else if (res.body.kind === "bytes") {
            const payload = res.body.bytes;
            uwsRes.cork(() => {
              uwsRes.writeStatus(`${res.status}`);
              for (const h of res.headers) uwsRes.writeHeader(h.name, h.value);
              uwsRes.end(payload);
            });
          } else {
            uwsRes.cork(() => {
              uwsRes.writeStatus(`${res.status}`);
              for (const h of res.headers) uwsRes.writeHeader(h.name, h.value);
            });
            let ended = false;
            const writer: StreamWriter = {
              write(chunk) {
                if (aborted || ended) return;
                uwsRes.cork(() => {
                  uwsRes.write(chunk);
                });
              },
              close() {
                if (aborted || ended) return;
                ended = true;
                uwsRes.cork(() => {
                  uwsRes.end();
                });
              },
            };
            await res.body.callback(writer);
            writer.close();
          }
        };

        if (method === "GET" || method === "HEAD" || method === "OPTIONS") {
          void finishRequest();
        } else {
          uwsRes.onData((ab, isLast) => {
            if (ab.byteLength > 0) {
              const copy = new Uint8Array(ab.byteLength);
              copy.set(new Uint8Array(ab));
              chunks.push(copy);
              totalBytes += copy.byteLength;
            }
            if (isLast) {
              void finishRequest();
            }
          });
        }
      });

      const onListen = (listenToken: unknown) => {
        if (!listenToken) {
          reject(new Error(`uWebSockets.js failed to bind ${host}:${port}`));
          return;
        }
        const boundPort = this.uws.us_socket_local_port(listenToken);
        const workerId = isWorker ? (workerInfo.workerId || cluster.worker?.id || 1) : undefined;

        let closed = false;
        const closeServer = async () => {
          if (closed) return;
          closed = true;
          if (workerId !== undefined) {
            process.off("SIGTERM", onWorkerSignal);
            process.off("SIGINT", onWorkerSignal);
          }
          this.uws.us_listen_socket_close(listenToken);
        };

        const onWorkerSignal = (sig: NodeJS.Signals) => {
          if (process.listenerCount(sig) <= 1) {
            void closeServer().finally(() => process.exit(0));
          }
        };

        if (workerId !== undefined) {
          process.on("SIGTERM", onWorkerSignal);
          process.on("SIGINT", onWorkerSignal);
          notifyNodeWorkerReady(workerId, boundPort, this.engine);
        }

        resolve({
          engine: this.engine,
          host,
          port: boundPort,
          url: `http://${host}:${boundPort}`,
          workers: isWorker ? workerInfo.workerCount : 1,
          ...(workerId !== undefined ? { workerId } : {}),
          close: closeServer,
        });
      };

      // LIBUS_LISTEN_DEFAULT (0) enables SO_REUSEPORT for multi-core workers;
      // single-worker mode keeps default exclusive/non-shared binding cleanly.
      if (reusePort) {
        app.listen(host, port, 0, onListen);
      } else {
        app.listen(host, port, listenOptions, onListen);
      }
    });
  }
}
