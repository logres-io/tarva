import cluster, { type Worker as ClusterWorker } from "node:cluster";
import {
  WORKER_COUNT_ENV,
  WORKER_ID_ENV,
  WORKER_ROLE_ENV,
  allocateEphemeralPort,
  type RunningServer,
  type ServeOptions,
} from "@tarvajs/core";

export interface NodeWorkerReadyMessage {
  type?: string;
  workerId?: number;
  port?: number;
  engine?: string;
}

export function notifyNodeWorkerReady(workerId: number, port: number, engine: string): void {
  if (typeof process.send === "function") {
    process.send({
      type: "tarva:worker:ready",
      workerId,
      port,
      engine,
    });
  }
}

export async function startNodeClusterPrimary(
  defaultEngine: string,
  host: string,
  port: number,
  workers: number,
  options: ServeOptions,
): Promise<RunningServer> {
  const targetPort = port === 0 ? await allocateEphemeralPort(host) : port;
  const shutdownTimeoutMs = Math.max(200, options.shutdownTimeoutMs ?? 5000);
  const spawned: ClusterWorker[] = [];
  const exitedIds = new Set<number>();

  let readyCount = 0;
  let reportedEngine = defaultEngine;
  let settledReady = false;
  let resolveReady!: () => void;
  let rejectReady!: (err: Error) => void;
  const readyPromise = new Promise<void>((resolve, reject) => {
    resolveReady = resolve;
    rejectReady = reject;
  });

  const killAll = async (): Promise<void> => {
    const exitWaiters = spawned.map((w) => {
      if (exitedIds.has(w.id) || w.isDead()) return Promise.resolve();
      return new Promise<void>((resolve) => {
        w.once("exit", () => resolve());
        try {
          w.process.kill("SIGTERM");
        } catch {
          resolve();
        }
      });
    });

    let forceTimer: ReturnType<typeof setTimeout> | undefined;
    const timeoutPromise = new Promise<void>((resolve) => {
      forceTimer = setTimeout(() => {
        for (const w of spawned) {
          if (!exitedIds.has(w.id) && !w.isDead()) {
            try {
              w.process.kill("SIGKILL");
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
      await Promise.race([Promise.allSettled(exitWaiters), timeoutPromise]);
    } finally {
      if (forceTimer) clearTimeout(forceTimer);
    }
  };

  for (let id = 1; id <= workers; id++) {
    const worker = cluster.fork({
      ...process.env,
      [WORKER_ID_ENV]: String(id),
      [WORKER_COUNT_ENV]: String(workers),
      [WORKER_ROLE_ENV]: "http",
      HTTP_HOST: host,
      HTTP_PORT: String(targetPort),
      HTTP_WORKERS: String(workers),
    });
    spawned.push(worker);

    worker.on("message", (msg: NodeWorkerReadyMessage) => {
      if (msg && msg.type === "tarva:worker:ready") {
        if (typeof msg.engine === "string" && msg.engine.length > 0) {
          reportedEngine = msg.engine;
        }
        readyCount++;
        if (readyCount >= workers && !settledReady) {
          settledReady = true;
          resolveReady();
        }
      }
    });

    worker.once("exit", (code) => {
      exitedIds.add(worker.id);
      if (!settledReady) {
        settledReady = true;
        rejectReady(
          new Error(`HTTP worker #${id} exited prematurely with code ${code ?? -1} before ready`),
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
    engine: reportedEngine,
    host,
    port: targetPort,
    url: `http://${host}:${targetPort}`,
    workers,
    close,
  };
}
