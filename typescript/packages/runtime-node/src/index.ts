import cluster from "node:cluster";
import {
  getHttpWorkerInfo,
  resolveWorkerCount,
  type RequestDispatcher,
  type ServerAdapter,
  type ServerFactory,
} from "@tarvajs/core";
import { startNodeClusterPrimary } from "./cluster-coordinator.js";
import {
  NodeHttpServerAdapter,
  createNodeHttpServer,
  createReverbServer,
  type CreateReverbServerOptions,
  type NodeHttpServerOptions,
  type NodeRunningServer,
  type RunningReverbServer,
} from "./node-http-server.js";
import { tryLoadUws, UwsServerAdapter } from "./uws-server.js";

export {
  NodeHttpServerAdapter,
  createNodeHttpServer,
  createReverbServer,
  type CreateReverbServerOptions,
  type NodeHttpServerOptions,
  type NodeRunningServer,
  type RunningReverbServer,
} from "./node-http-server.js";
export {
  ReverbHub,
  extractReverbAppKey,
  type ReverbChannelInfo,
  type ReverbHubOptions,
  type ReverbPresenceMember,
  type ReverbServerOptions,
  type ReverbSocketTransport,
  type ReverbStats,
} from "./reverb-hub.js";
export {
  Rfc6455Connection,
  computeWebSocketAccept,
  encodeWebSocketFrame,
  upgradeNodeWebSocket,
  type Rfc6455Handlers,
} from "./ws-rfc6455.js";
export { UwsServerAdapter, tryLoadUws } from "./uws-server.js";
export {
  openDatabase,
  openMysqlDriver,
  openPostgresDriver,
  openSqlDriver,
  openSqlite,
  openSqliteDriver,
  type OpenDatabaseOptions,
} from "./sql-node.js";
export {
  CPU_POOL_KEY,
  Cpu,
  CpuPool,
  CpuPoolClosedError,
  CpuPoolQueueFullError,
  CpuPoolTimeoutError,
  WORKER_COUNT_ENV,
  WORKER_ID_ENV,
  WORKER_ROLE_ENV,
  createCpuPool,
  detectAvailableCores,
  getHttpWorkerInfo,
  isHttpWorker,
  isPrimaryProcess,
  isQueueWorker,
  parseCgroupCpuMax,
  resolveWorkerCount,
  runIsolatedWorker,
  shouldRunBackgroundWorkers,
  splitPoolSize,
  startQueueWorker,
  transferResult,
  type CpuDetectionOptions,
  type CpuPoolOptions,
  type CpuPoolStats,
  type CpuPoolTransferItem,
  type CpuRunOptions,
  type CpuTaskContext,
  type CpuTaskFn,
  type HttpWorkerInfo,
  type IsolatedThreadContext,
  type IsolatedWorkerHandle,
  type IsolatedWorkerOptions,
  type IsolationMode,
  type QueueWorkerHandle,
  type QueueWorkerRunContext,
  type StartQueueWorkerOptions,
  type TransferResult,
  type WorkerCountSpec,
  type WorkerRole,
} from "@tarvajs/core";

export interface RuntimeInfo {
  readonly runtime: "node" | "bun";
  readonly preferredEngine: string;
}

export function runtimeInfo(): RuntimeInfo {
  return {
    runtime: "node",
    preferredEngine: process.env["HTTP_ENGINE"] === "node" ? "node:http" : "uWebSockets.js",
  };
}

/**
 * Standard Node.js HTTP server adapter: uses `uWebSockets.js` by default, automatically falling
 * back to `node:http` with a warning if the platform lacks a prebuilt uWS binary (or when
 * `HTTP_ENGINE=node` is explicitly set, or when `reverb` WebSocket support is requested).
 * Supports multi-core workers (`workers > 1`) via `node:cluster` + `SO_REUSEPORT`.
 */
export class AutoNodeServerAdapter implements ServerAdapter {
  private resolvedEngine = "uWebSockets.js";

  get engine(): string {
    return this.resolvedEngine;
  }

  async listen(
    dispatcher: RequestDispatcher,
    options: NodeHttpServerOptions = {},
  ): Promise<NodeRunningServer> {
    const workerInfo = getHttpWorkerInfo();
    const isWorker = workerInfo.isWorker || cluster.isWorker;
    const workers = resolveWorkerCount(
      options.workers ?? (process.env["HTTP_WORKERS"] || undefined),
    );

    if (!isWorker && workers > 1) {
      const host = options.host ?? "127.0.0.1";
      const port = options.port ?? 8000;
      const defaultEngine =
        process.env["HTTP_ENGINE"]?.toLowerCase() === "node" || options.reverb
          ? "node:http"
          : "uWebSockets.js";
      const running = await startNodeClusterPrimary(defaultEngine, host, port, workers, options);
      this.resolvedEngine = running.engine;
      return running;
    }

    if (options.reverb) {
      this.resolvedEngine = "node:http";
      return new NodeHttpServerAdapter().listen(dispatcher, options);
    }

    if (process.env["HTTP_ENGINE"]?.toLowerCase() !== "node") {
      const uws = await tryLoadUws();
      if (uws) {
        this.resolvedEngine = "uWebSockets.js";
        return new UwsServerAdapter(uws).listen(dispatcher, options);
      }
      process.stderr.write(
        `${new Date().toISOString()} WARN  uWebSockets.js unavailable on this platform; falling back to node:http\n`,
      );
    }
    this.resolvedEngine = "node:http";
    return new NodeHttpServerAdapter().listen(dispatcher, options);
  }
}

export function defaultServer(): ServerFactory {
  return () => new AutoNodeServerAdapter();
}
