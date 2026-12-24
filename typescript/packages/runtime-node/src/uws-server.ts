import cluster from "node:cluster";
import { open } from "node:fs/promises";
import {
  TarvaRequest,
  getHttpWorkerInfo,
  resolveWorkerCount,
  type FileResponseBody,
  type HttpMethod,
  type RequestDispatcher,
  type RunningServer,
  type ServeOptions,
  type ServerAdapter,
  type StreamWriter,
  type TarvaResponse,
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
  endWithoutBody(reportedContentLength?: number): UwsResponse;
  tryEnd(chunk: Uint8Array, totalSize: number): [ok: boolean, done: boolean];
  onWritable(handler: (offset: number) => boolean): UwsResponse;
  getWriteOffset(): number;
  close(): UwsResponse;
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

/** How much of a file is read, and held in memory, at a time. */
const FILE_CHUNK_BYTES = 256 * 1024;

/** Writes the status and headers. uWebSockets.js adds `Content-Length` itself, so ours is left out. */
function writeHead(uwsRes: UwsResponse, res: TarvaResponse, client: ClientState): void {
  client.started = true;
  uwsRes.writeStatus(`${res.status}`);
  for (const h of res.headers) {
    if (h.name.toLowerCase() !== "content-length") uwsRes.writeHeader(h.name, h.value);
  }
}

/** The state of a request whose client may leave at any time, after which its response is unusable. */
interface ClientState {
  aborted: boolean;
  /** Whether the status has been sent, after which an error can only end the connection. */
  started: boolean;
  /** Called when the client leaves. */
  onAbort?: () => void;
}

/** Sends part of a file, reading the next chunk once the client has taken the last one. */
async function sendFile(
  uwsRes: UwsResponse,
  res: TarvaResponse,
  body: FileResponseBody,
  client: ClientState,
): Promise<void> {
  // Opened before the headers are sent, so a missing file can still answer 500.
  const file = await open(body.path);
  try {
    let resume: ((offset: number) => boolean) | undefined;
    if (client.aborted) return;
    uwsRes.onWritable((offset) => (resume ? resume(offset) : true));
    uwsRes.cork(() => writeHead(uwsRes, res, client));

    let sent = 0;
    while (sent < body.size) {
      // A new buffer each time: uWebSockets.js may still be reading the last one.
      const buffer = new Uint8Array(Math.min(FILE_CHUNK_BYTES, body.size - sent));
      const { bytesRead } = await file.read(buffer, 0, buffer.byteLength, body.offset + sent);
      if (client.aborted) return;
      if (bytesRead === 0) {
        // The file shrank while it was being sent: break the connection, or the client would wait.
        uwsRes.close();
        return;
      }
      const chunk = buffer.subarray(0, bytesRead);
      const start = uwsRes.getWriteOffset();
      const push = (from: number): boolean => {
        let ok = false;
        uwsRes.cork(() => {
          const [accepted, done] = uwsRes.tryEnd(chunk.subarray(from), body.size);
          ok = accepted || done;
        });
        return ok;
      };
      if (!push(0)) {
        await new Promise<void>((resolve) => {
          client.onAbort = resolve;
          resume = (offset) => {
            const ok = push(offset - start);
            if (ok) {
              resume = undefined;
              resolve();
            }
            return ok;
          };
        });
        client.onAbort = undefined;
        if (client.aborted) return;
      }
      sent += bytesRead;
    }
  } finally {
    await file.close();
  }
}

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
        const client: ClientState = { aborted: false, started: false };
        uwsRes.onAborted(() => {
          client.aborted = true;
          client.onAbort?.();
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

        // Without this, an error would be an unhandled rejection, which stops the process.
        const fail = (): void => {
          if (client.aborted) return;
          if (client.started) uwsRes.close();
          else uwsRes.cork(() => uwsRes.writeStatus("500").end("Internal Server Error"));
        };

        const finishRequest = async (): Promise<void> => {
          if (client.aborted) return;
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
          if (client.aborted) return;

          if (res.body.kind === "empty") {
            uwsRes.cork(() => {
              writeHead(uwsRes, res, client);
              // The answer to a HEAD request gives the length of the body it leaves out.
              const length = res.header("content-length");
              if (length === undefined) uwsRes.end();
              else uwsRes.endWithoutBody(Number(length));
            });
          } else if (res.body.kind === "bytes") {
            const payload = res.body.bytes;
            uwsRes.cork(() => {
              writeHead(uwsRes, res, client);
              uwsRes.end(payload);
            });
          } else if (res.body.kind === "file") {
            await sendFile(uwsRes, res, res.body, client);
          } else {
            uwsRes.cork(() => writeHead(uwsRes, res, client));
            let ended = false;
            const writer: StreamWriter = {
              write(chunk) {
                if (client.aborted || ended) return;
                uwsRes.cork(() => {
                  uwsRes.write(chunk);
                });
              },
              close() {
                if (client.aborted || ended) return;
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
          finishRequest().catch(fail);
        } else {
          uwsRes.onData((ab, isLast) => {
            if (ab.byteLength > 0) {
              const copy = new Uint8Array(ab.byteLength);
              copy.set(new Uint8Array(ab));
              chunks.push(copy);
              totalBytes += copy.byteLength;
            }
            if (isLast) {
              finishRequest().catch(fail);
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
