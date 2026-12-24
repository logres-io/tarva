import type { ServerFactory } from "@tarvajs/core";
import { BunServerAdapter } from "./bun-server.js";

export {
  BunServerAdapter,
  createBunServer,
  createReverbServer,
  type BunRunningServer,
  type BunServerOptions,
  type CreateReverbServerOptions,
  type RunningReverbServer,
} from "./bun-server.js";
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
  openDatabase,
  openMysqlDriver,
  openPostgresDriver,
  openSqlDriver,
  openSqlite,
  openSqliteDriver,
  type OpenDatabaseOptions,
} from "./sql-bun.js";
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
    runtime: "bun",
    preferredEngine: "Bun.serve",
  };
}

export function defaultServer(): ServerFactory {
  return () => new BunServerAdapter();
}
