import {
  TarvaRequest,
  TarvaResponse,
  WORKER_COUNT_ENV,
  WORKER_ID_ENV,
  WORKER_ROLE_ENV,
  allocateEphemeralPort,
  getHttpWorkerInfo,
  resolveSpawnCommand,
  resolveWorkerCount,
  type HttpMethod,
  type RequestDispatcher,
  type RunningServer,
  type ServeOptions,
  type ServerAdapter,
  type StreamWriter,
} from "@tarvajs/core";
import {
  ReverbHub,
  extractReverbAppKey,
  type ReverbServerOptions,
  type ReverbSocketTransport,
} from "./reverb-hub.js";

const UTF8_ENCODER = new TextEncoder();
const UTF8_DECODER = new TextDecoder();

export interface BunServerOptions extends ServeOptions {
  /** Enables the Pusher Protocol v7 / Laravel Reverb WebSocket handler at `/app/{appKey}`. */
  readonly reverb?: ReverbServerOptions;
}

export interface BunRunningServer extends RunningServer {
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

interface WorkerReadyMessage {
  type?: string;
  workerId?: number;
  port?: number;
  engine?: string;
}

interface BunSubprocess {
  readonly pid: number;
  readonly exited: Promise<number>;
  kill(signal?: string | number): void;
}

interface BunWsData {
  readonly appKey: string;
  socketId?: string;
}

interface BunWsInstance {
  readonly data: BunWsData;
  readonly readyState?: number;
  send(data: string | Uint8Array): number;
  close(code?: number, reason?: string): void;
}

interface BunServeHandle {
  requestIP(r: Request): { address: string } | null;
  upgrade(req: Request, options?: { data?: BunWsData }): boolean;
}

function wrapBunWsTransport(ws: BunWsInstance): ReverbSocketTransport {
  return {
    get isOpen(): boolean {
      return ws.readyState === undefined || ws.readyState === 1;
    },
    sendText(text: string): void {
      ws.send(text);
    },
    close(code?: number, reason?: string): void {
      ws.close(code, reason);
    },
  };
}

export class BunServerAdapter implements ServerAdapter {
  readonly engine = "Bun.serve";

  constructor(private readonly defaultOptions?: { readonly reverb?: ReverbServerOptions }) {}

  async listen(
    dispatcher: RequestDispatcher,
    options: BunServerOptions = {},
  ): Promise<BunRunningServer> {
    const host = options.host ?? "127.0.0.1";
    const port = options.port ?? 8000;
    const workerInfo = getHttpWorkerInfo();
    const workers = resolveWorkerCount(
      options.workers ?? (process.env["HTTP_WORKERS"] || undefined),
    );

    if (!workerInfo.isWorker && workers > 1) {
      return this.listenClusterPrimary(host, port, workers, options);
    }

    const reusePort = options.reusePort ?? workerInfo.isWorker;
    const reverbOpts = options.reverb ?? this.defaultOptions?.reverb;
    return this.listenSingle(
      dispatcher,
      host,
      port,
      reusePort,
      workerInfo.isWorker ? workerInfo.workerId : undefined,
      workerInfo.isWorker ? workerInfo.workerCount : 1,
      reverbOpts,
    );
  }

  private async listenSingle(
    dispatcher: RequestDispatcher,
    host: string,
    port: number,
    reusePort: boolean,
    workerId: number | undefined,
    workerCount: number,
    reverbOpts?: ReverbServerOptions,
  ): Promise<BunRunningServer> {
    const reverbHub = reverbOpts ? (reverbOpts.hub ?? new ReverbHub(reverbOpts)) : undefined;
    const reverbPrefix = reverbOpts?.pathPrefix ?? "/app";
    const activeSockets = new Set<BunWsInstance>();

    const serveOpts: Record<string, unknown> = {
      hostname: host,
      port,
      ...(reusePort ? { reusePort: true } : {}),
      fetch: async (webReq: Request, srv: BunServeHandle) => {
        const url = new URL(webReq.url);

        if (reverbHub && webReq.headers.get("upgrade")?.toLowerCase() === "websocket") {
          const requestedAppKey = extractReverbAppKey(url.pathname, reverbPrefix);
          if (requestedAppKey === undefined) {
            return new Response("Not Found", { status: 404 });
          }
          if (srv.upgrade(webReq, { data: { appKey: requestedAppKey } })) {
            return undefined as unknown as Response;
          }
          return new Response("WebSocket upgrade failed", { status: 400 });
        }

        const target = url.search ? `${url.pathname}${url.search}` : url.pathname;
        const headers: Record<string, string> = {};
        webReq.headers.forEach((value, key) => {
          headers[key] = value;
        });
        const method = webReq.method.toUpperCase() as HttpMethod;
        const body =
          method === "GET" || method === "HEAD"
            ? new Uint8Array(0)
            : new Uint8Array(await webReq.arrayBuffer());
        const remoteAddress = srv.requestIP(webReq)?.address;

        const req = new TarvaRequest({ method, target, headers, body, remoteAddress });
        const res = await dispatcher(req);

        const outHeaders = new Headers();
        for (const h of res.headers) {
          outHeaders.append(h.name, h.value);
        }

        if (res.body.kind === "empty") {
          return new Response(null, { status: res.status, headers: outHeaders });
        }
        if (res.body.kind === "bytes") {
          return new Response(res.body.bytes, { status: res.status, headers: outHeaders });
        }

        if (res.body.kind === "file") {
          const { path, offset, size } = res.body;
          return new Response(Bun.file(path).slice(offset, offset + size), {
            status: res.status,
            headers: outHeaders,
          });
        }

        const callback = res.body.callback;
        const stream = new ReadableStream<Uint8Array>({
          async start(controller) {
            let closed = false;
            const writer: StreamWriter = {
              write(chunk) {
                if (closed) return;
                controller.enqueue(typeof chunk === "string" ? UTF8_ENCODER.encode(chunk) : chunk);
              },
              close() {
                if (!closed) {
                  closed = true;
                  controller.close();
                }
              },
            };
            try {
              await callback(writer);
            } finally {
              writer.close();
            }
          },
        });
        return new Response(stream, { status: res.status, headers: outHeaders });
      },
    };

    if (reverbHub) {
      serveOpts["websocket"] = {
        open(ws: BunWsInstance) {
          const transport = wrapBunWsTransport(ws);
          if (ws.data.appKey !== reverbHub.appKey) {
            reverbHub.rejectUnknownApp(transport);
            return;
          }
          activeSockets.add(ws);
          ws.data.socketId = reverbHub.connect(transport);
        },
        message(ws: BunWsInstance, message: string | Buffer | Uint8Array) {
          const sid = ws.data.socketId;
          if (!sid) return;
          const text = typeof message === "string" ? message : UTF8_DECODER.decode(message);
          reverbHub.handleMessage(sid, text);
        },
        close(ws: BunWsInstance) {
          activeSockets.delete(ws);
          const sid = ws.data.socketId;
          if (sid) {
            reverbHub.disconnect(sid);
            ws.data.socketId = undefined;
          }
        },
      };
    }

    const server = Bun.serve(serveOpts as unknown as Parameters<typeof Bun.serve>[0]);
    const boundPort = server.port ?? port;

    let closed = false;
    const stopServer = async () => {
      if (closed) return;
      closed = true;
      if (workerId !== undefined) {
        process.off("SIGTERM", onWorkerSignal);
        process.off("SIGINT", onWorkerSignal);
      }
      if (reverbHub) {
        for (const ws of [...activeSockets]) {
          activeSockets.delete(ws);
          const sid = ws.data.socketId;
          if (sid) {
            reverbHub.disconnect(sid);
            ws.data.socketId = undefined;
          }
          try {
            ws.close(1001, "Server shutting down");
          } catch {
            // ignore
          }
        }
      }
      server.stop(true);
    };

    const onWorkerSignal = (sig: NodeJS.Signals) => {
      // Only auto-exit if user code has not registered its own handler for this signal.
      if (process.listenerCount(sig) <= 1) {
        void stopServer().finally(() => process.exit(0));
      }
    };

    if (workerId !== undefined) {
      process.on("SIGTERM", onWorkerSignal);
      process.on("SIGINT", onWorkerSignal);
      if (typeof process.send === "function") {
        process.send({
          type: "tarva:worker:ready",
          workerId,
          port: boundPort,
          engine: this.engine,
        });
      }
    }

    return {
      engine: this.engine,
      host,
      port: boundPort,
      url: `http://${host}:${boundPort}`,
      workers: workerCount,
      ...(workerId !== undefined ? { workerId } : {}),
      ...(reverbHub ? { reverb: reverbHub } : {}),
      close: stopServer,
    };
  }

  private async listenClusterPrimary(
    host: string,
    port: number,
    workers: number,
    options: ServeOptions,
  ): Promise<RunningServer> {
    const targetPort = port === 0 ? await allocateEphemeralPort(host) : port;
    const shutdownTimeoutMs = Math.max(200, options.shutdownTimeoutMs ?? 5000);
    const cmd = [...resolveSpawnCommand()];
    const procs: BunSubprocess[] = [];
    const exitedPids = new Set<number>();

    let readyCount = 0;
    let settledReady = false;
    let resolveReady!: () => void;
    let rejectReady!: (err: Error) => void;
    const readyPromise = new Promise<void>((resolve, reject) => {
      resolveReady = resolve;
      rejectReady = reject;
    });

    const killAll = async (): Promise<void> => {
      for (const proc of procs) {
        if (!exitedPids.has(proc.pid)) {
          try {
            proc.kill("SIGTERM");
          } catch {
            // ignore
          }
        }
      }
      let forceTimer: ReturnType<typeof setTimeout> | undefined;
      const timeoutPromise = new Promise<void>((resolve) => {
        forceTimer = setTimeout(() => {
          for (const proc of procs) {
            if (!exitedPids.has(proc.pid)) {
              try {
                proc.kill("SIGKILL");
              } catch {
                // ignore
              }
            }
          }
          resolve();
        }, shutdownTimeoutMs);
        forceTimer.unref?.();
      });
      try {
        await Promise.race([Promise.allSettled(procs.map((p) => p.exited)), timeoutPromise]);
      } finally {
        if (forceTimer) clearTimeout(forceTimer);
      }
    };

    const spawnFn = (
      Bun as unknown as {
        spawn(
          command: string[],
          opts: {
            env: Record<string, string | undefined>;
            stdout: "inherit";
            stderr: "inherit";
            ipc: (msg: WorkerReadyMessage) => void;
          },
        ): BunSubprocess;
      }
    ).spawn;

    for (let id = 1; id <= workers; id++) {
      const workerEnv: Record<string, string | undefined> = {
        ...process.env,
        [WORKER_ID_ENV]: String(id),
        [WORKER_COUNT_ENV]: String(workers),
        [WORKER_ROLE_ENV]: "http",
        HTTP_HOST: host,
        HTTP_PORT: String(targetPort),
        HTTP_WORKERS: String(workers),
      };

      const proc = spawnFn(cmd, {
        env: workerEnv,
        stdout: "inherit",
        stderr: "inherit",
        ipc(msg) {
          if (msg && msg.type === "tarva:worker:ready") {
            readyCount++;
            if (readyCount >= workers && !settledReady) {
              settledReady = true;
              resolveReady();
            }
          }
        },
      });
      procs.push(proc);

      void proc.exited.then((code) => {
        exitedPids.add(proc.pid);
        if (!settledReady) {
          settledReady = true;
          rejectReady(
            new Error(`HTTP worker #${id} exited prematurely with code ${code} before ready`),
          );
        }
      });
    }

    try {
      await readyPromise;
    } catch (err) {
      await killAll();
      throw err;
    }

    let closingPromise: Promise<void> | undefined;
    const handleSignals = options.handleSignals !== false;

    const onSignal = (sig: NodeJS.Signals) => {
      const soleListener = process.listenerCount(sig) <= 1;
      void close().finally(() => {
        if (soleListener) process.exit(0);
      });
    };

    const close = async (): Promise<void> => {
      if (closingPromise) return closingPromise;
      closingPromise = (async () => {
        if (handleSignals) {
          process.off("SIGINT", onSignal);
          process.off("SIGTERM", onSignal);
        }
        await killAll();
      })();
      return closingPromise;
    };

    if (handleSignals) {
      process.on("SIGINT", onSignal);
      process.on("SIGTERM", onSignal);
    }

    return {
      engine: this.engine,
      host,
      port: targetPort,
      url: `http://${host}:${targetPort}`,
      workers,
      close,
    };
  }
}

/** Convenience factory starting a `Bun.serve` HTTP server (with optional Reverb WebSocket support). */
export function createBunServer(
  dispatcher: RequestDispatcher,
  options: BunServerOptions = {},
): Promise<BunRunningServer> {
  return new BunServerAdapter().listen(dispatcher, options);
}

/**
 * Starts a standalone Pusher Protocol v7 / Laravel Reverb WebSocket server on `Bun.serve`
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

  const running = await createBunServer(dispatcher, {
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
