import {
  TarvaRequest,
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
} from "@tarva/core";

const UTF8_ENCODER = new TextEncoder();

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

export class BunServerAdapter implements ServerAdapter {
  readonly engine = "Bun.serve";

  async listen(dispatcher: RequestDispatcher, options: ServeOptions = {}): Promise<RunningServer> {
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
    return this.listenSingle(dispatcher, host, port, reusePort, workerInfo.isWorker ? workerInfo.workerId : undefined, workerInfo.isWorker ? workerInfo.workerCount : 1);
  }

  private async listenSingle(
    dispatcher: RequestDispatcher,
    host: string,
    port: number,
    reusePort: boolean,
    workerId: number | undefined,
    workerCount: number,
  ): Promise<RunningServer> {
    const serveOpts = {
      hostname: host,
      port,
      ...(reusePort ? { reusePort: true } : {}),
      fetch: async (webReq: Request, srv: { requestIP(r: Request): { address: string } | null }) => {
        const url = new URL(webReq.url);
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

    const server = Bun.serve(serveOpts as Parameters<typeof Bun.serve>[0]);
    const boundPort = server.port ?? port;

    let closed = false;
    const stopServer = async () => {
      if (closed) return;
      closed = true;
      if (workerId !== undefined) {
        process.off("SIGTERM", onWorkerSignal);
        process.off("SIGINT", onWorkerSignal);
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
